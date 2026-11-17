import hashlib
import os
import tempfile
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit

from starlette.testclient import TestClient

from gateway import app, collect
from storage import S3Storage

IMAGE = b"\x89PNG\r\n\x1a\n" + b"test image"
HASH = hashlib.sha256(IMAGE).hexdigest()


class MemoryBucket:
    def __init__(self):
        self.objects = {}
        self.writes = 0

    def verify(self, asset):
        return asset["id"] in self.objects

    def put(self, asset, body):
        self.objects[asset["id"]] = body.read()
        self.writes += 1

    def delete(self, asset):
        self.objects.pop(asset["id"], None)

    def presign(self, asset, ttl):
        return f"https://objects.example/{asset['id']}?ttl={ttl}"


class GatewayTest(unittest.TestCase):
    def setUp(self):
        self.bucket = MemoryBucket()
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        configured = patch.dict(os.environ, {"MEDIA_DATA_DIR": directory.name, "MEDIA_PAIR_CODE": "synthetic-test-pairing-code"})
        configured.start()
        self.addCleanup(configured.stop)
        storage = patch("gateway.S3Storage", return_value=self.bucket)
        storage.start()
        self.addCleanup(storage.stop)
        self.client = self.enterContext(TestClient(app))
        response = self.client.post("/v1/pair", json={"code": "synthetic-test-pairing-code"})
        self.assertEqual(response.status_code, 200)
        self.auth = {"Authorization": "Bearer " + response.json()["token"]}

    def reserve(self, nonce, purpose="original"):
        return self.client.post("/v1/uploads", headers={**self.auth, "Idempotency-Key": nonce},
                                json={"purpose": purpose, "size": len(IMAGE), "sha256": HASH})

    def upload(self, purpose):
        reserved = self.reserve("upload-" + purpose + "-initial", purpose)
        self.assertEqual(reserved.status_code, 201)
        path = "/v1/uploads/" + reserved.json()["uploadId"]
        uploaded = self.client.put(path, content=IMAGE, headers=self.auth)
        self.assertEqual(uploaded.status_code, 200)
        return uploaded.json()

    def test_pair_only_once_and_require_device_token(self):
        self.assertEqual(self.client.post("/v1/pair", json={"code": "synthetic-test-pairing-code"}).status_code, 403)
        self.assertEqual(self.client.get("/v1/capabilities").status_code, 401)
        self.assertEqual(self.client.get("/v1/capabilities", headers=self.auth).json()["version"], 1)

    def test_upload_deduplicates_and_signs_existing_original(self):
        original = self.upload("original")
        self.assertEqual(original["sha256"], HASH)
        self.assertEqual(self.reserve("dedup-second-upload").json(), original)
        self.assertEqual(self.bucket.writes, 1)
        asset = "/v1/assets/" + original["assetId"]
        self.assertEqual(self.client.post(asset + "/bindings", headers=self.auth,
                                         json={"reference": "image:part"}).status_code, 200)
        read = self.client.post(asset + "/read-lease", headers=self.auth, json={"use": "preview"})
        self.assertIn("ttl=900", read.json()["url"])
        self.assertEqual(self.bucket.objects[original["assetId"]], IMAGE)

    def test_hash_mismatch_cannot_publish(self):
        reservation = self.reserve("different-bytes-request").json()
        reply = self.client.put("/v1/uploads/" + reservation["uploadId"], headers=self.auth,
                                content=IMAGE[:-1] + b"!")
        self.assertEqual(reply.status_code, 422)
        self.assertEqual(self.bucket.writes, 0)

    def test_reissuing_a_link_does_not_write_and_missing_original_can_be_restored(self):
        original = self.upload("original")
        asset_id = original["assetId"]
        asset_path = "/v1/assets/" + asset_id
        self.client.post(asset_path + "/bindings", headers=self.auth, json={"reference": "image:part"})
        for _ in range(2):
            lease = self.client.post(asset_path + "/read-lease", headers=self.auth, json={"use": "preview"})
            self.assertEqual(lease.status_code, 200)
            self.assertIn("expiresAt", lease.json())
        self.assertEqual(self.bucket.writes, 1)

        self.bucket.objects.pop(asset_id)
        reserved = self.client.post("/v1/uploads", headers={**self.auth, "Idempotency-Key": "repair-existing-image"},
                                    json={"purpose": "original", "size": len(IMAGE)})
        self.assertEqual(reserved.status_code, 201)
        restored = self.client.put("/v1/uploads/" + reserved.json()["uploadId"], content=IMAGE, headers=self.auth)
        self.assertEqual(restored.json(), original)
        self.assertEqual(self.bucket.objects[asset_id], IMAGE)
        self.assertEqual(self.bucket.writes, 2)
        with app.state.ledger.transaction() as db:
            self.assertEqual(db.execute("SELECT reference FROM bindings WHERE asset_id=?", (asset_id,)).fetchone()[0],
                             "image:part")

    def test_expired_outbound_is_removed_without_touching_original(self):
        original = self.upload("original")
        outbound = self.upload("outbound")
        with app.state.ledger.transaction() as db:
            db.execute("UPDATE assets SET retain_until=0")
        collect(app)
        self.assertEqual(list(self.bucket.objects), [original["assetId"]])
        reply = self.client.post("/v1/assets/" + outbound["assetId"] + "/read-lease",
                                 headers=self.auth, json={"use": "outbound"})
        self.assertEqual(reply.status_code, 404)


class SigningTest(unittest.TestCase):
    def test_backend_presets_sign_expected_host_and_region(self):
        cases = [
            ("aws", "us-west-2", "", "s3.us-west-2.amazonaws.com", "us-west-2"),
            ("r2", "unused", "https://abc.r2.cloudflarestorage.com", "abc.r2.cloudflarestorage.com", "auto"),
            ("custom", "us-east-1", "https://storage.example", "storage.example", "us-east-1"),
        ]
        for backend, region, endpoint, host, credential_region in cases:
            with self.subTest(backend=backend), patch.dict(os.environ, {
                "MEDIA_BACKEND": backend, "MEDIA_BUCKET": "private-images", "MEDIA_REGION": region,
                "MEDIA_ENDPOINT": endpoint, "AWS_ACCESS_KEY_ID": "test-key",
                "AWS_SECRET_ACCESS_KEY": "test-secret", "AWS_EC2_METADATA_DISABLED": "true",
            }):
                storage = S3Storage()
                parsed = urlsplit(storage.presign({"id": "test-asset", "purpose": "original"}, 900))
                query = parse_qs(parsed.query)
                self.assertEqual(parsed.hostname, host)
                self.assertEqual(query["X-Amz-Algorithm"], ["AWS4-HMAC-SHA256"])
                self.assertIn("/" + credential_region + "/s3/aws4_request", query["X-Amz-Credential"][0])
                self.assertEqual(query["X-Amz-Expires"], ["900"])


if __name__ == "__main__":
    unittest.main()
