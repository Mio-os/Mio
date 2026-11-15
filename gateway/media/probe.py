import hashlib
import io
import secrets
import time
from urllib.error import HTTPError
from urllib.request import urlopen

from storage import S3Storage

PNG = bytes.fromhex(
    "89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c489"
    "0000000d4944415408d763f8cfc0f01f00050001ff89993d1d0000000049454e44ae426082"
)


def main():
    storage = S3Storage()
    asset = {"id": "probe-" + secrets.token_hex(16), "purpose": "outbound",
             "size": len(PNG), "mime": "image/png", "digest": hashlib.sha256(PNG).hexdigest()}
    try:
        storage.put(asset, io.BytesIO(PNG))
        if not storage.verify(asset):
            raise RuntimeError("Stored media verification failed")
        with urlopen(storage.presign(asset, 60), timeout=15) as response:
            if hashlib.sha256(response.read(len(PNG) + 1)).hexdigest() != asset["digest"]:
                raise RuntimeError("Signed download SHA-256 mismatch")
        expiring = storage.presign(asset, 2)
        time.sleep(4)
        try:
            with urlopen(expiring, timeout=15):
                raise RuntimeError("Backend accepted an expired signature")
        except HTTPError as error:
            if error.code != 403:
                raise RuntimeError(f"Unexpected expiry status {error.code}") from None
    finally:
        storage.delete(asset)
    if storage.verify(asset):
        raise RuntimeError("Probe cleanup failed")
    print("S3 put, metadata, signed GET, SHA-256, expiration and deletion passed")


if __name__ == "__main__":
    main()
