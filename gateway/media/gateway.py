import asyncio
import hashlib
import json
import logging
import os
import re
import secrets
import sqlite3
import tempfile
import time
from contextlib import asynccontextmanager, contextmanager, suppress
from datetime import datetime, timezone
from pathlib import Path

from starlette.applications import Starlette
from starlette.exceptions import HTTPException
from starlette.requests import ClientDisconnect
from starlette.responses import JSONResponse
from starlette.routing import Route

from storage import S3Storage

IMAGE_LIMIT = 20 * 1024 * 1024
TRANSFER_SECONDS = 120
OUTBOUND_SECONDS = 86400


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


def image_mime(head):
    if head.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if head.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if head.startswith((b"GIF87a", b"GIF89a")):
        return "image/gif"
    if head.startswith(b"RIFF") and head[8:12] == b"WEBP":
        return "image/webp"
    raise HTTPException(415, "Unsupported image format")


class Ledger:
    def __init__(self, path, backend_id="test"):
        self.path = path
        with self.transaction() as db:
            db.executescript("""
                CREATE TABLE IF NOT EXISTS settings(key TEXT PRIMARY KEY, value TEXT NOT NULL);
                CREATE TABLE IF NOT EXISTS devices(token TEXT PRIMARY KEY);
                CREATE TABLE IF NOT EXISTS uploads(id TEXT PRIMARY KEY, nonce TEXT UNIQUE,
                    digest TEXT, purpose TEXT NOT NULL, size INTEGER, asset_id TEXT, created_at INTEGER NOT NULL);
                CREATE TABLE IF NOT EXISTS assets(id TEXT PRIMARY KEY, digest TEXT NOT NULL,
                    purpose TEXT NOT NULL, size INTEGER NOT NULL, mime TEXT NOT NULL,
                    state TEXT NOT NULL, retain_until INTEGER NOT NULL, UNIQUE(digest,purpose));
                CREATE TABLE IF NOT EXISTS bindings(asset_id TEXT NOT NULL, reference TEXT NOT NULL,
                    PRIMARY KEY(asset_id,reference));
            """)
            db.execute("INSERT OR IGNORE INTO settings VALUES ('storageId', ?)", (secrets.token_hex(16),))
            db.execute("INSERT OR IGNORE INTO settings VALUES ('backendId', ?)", (backend_id,))
            if db.execute("SELECT value FROM settings WHERE key='backendId'").fetchone()[0] != backend_id:
                raise ValueError("Storage selection changed; use a separate data volume")
            self.storage_id = db.execute("SELECT value FROM settings WHERE key='storageId'").fetchone()[0]

    @contextmanager
    def transaction(self):
        db = sqlite3.connect(self.path)
        db.row_factory = sqlite3.Row
        try:
            with db:
                db.execute("BEGIN IMMEDIATE")
                yield db
        finally:
            db.close()


def authenticate(request):
    header = request.headers.get("authorization", "")
    if not header.startswith("Bearer "):
        raise HTTPException(401, "Pair this device first")
    auth = header[7:]
    with request.app.state.ledger.transaction() as db:
        if db.execute("SELECT 1 FROM devices WHERE token=?", (digest(auth),)).fetchone() is None:
            raise HTTPException(401, "Pair this device first")


async def json_fields(request):
    payload = bytearray()
    async for chunk in request.stream():
        payload.extend(chunk)
        if len(payload) > 8192:
            raise HTTPException(413, "Request metadata too large")
    try:
        fields = json.loads(payload)
    except ValueError:
        raise HTTPException(400, "Invalid JSON") from None
    if not isinstance(fields, dict):
        raise HTTPException(400, "Expected a JSON object")
    return fields


def public_asset(asset):
    return {"assetId": asset["id"], "sha256": asset["digest"], "size": asset["size"], "mime": asset["mime"]}


async def pair(request):
    fields = await json_fields(request)
    code = fields.get("code")
    expected = os.environ.get("MEDIA_PAIR_CODE", "")
    if not isinstance(code, str) or len(expected) < 20 or not secrets.compare_digest(
        code.encode(), expected.encode()
    ):
        raise HTTPException(403, "Invalid pairing code")
    token = secrets.token_urlsafe(32)
    with request.app.state.ledger.transaction() as db:
        try:
            db.execute("INSERT INTO settings VALUES (?, 'used')", ("pair:" + digest(expected),))
        except sqlite3.IntegrityError:
            raise HTTPException(403, "Pairing code already used") from None
        db.execute("INSERT INTO devices VALUES (?)", (digest(token),))
    return JSONResponse({"token": token, "storageId": request.app.state.ledger.storage_id},
                        headers={"Cache-Control": "no-store"})


async def capabilities(request):
    authenticate(request)
    return JSONResponse({"version": 1, "storageId": request.app.state.ledger.storage_id,
                         "maxImageBytes": IMAGE_LIMIT, "serverTime": int(time.time())})


async def reserve(request):
    authenticate(request)
    fields = await json_fields(request)
    purpose, sha, size = (fields.get(k) for k in ("purpose", "sha256", "size"))
    nonce = request.headers.get("idempotency-key", "")
    if purpose not in ("original", "outbound") or not re.fullmatch(r"[\w-]{16,128}", nonce):
        raise HTTPException(400, "Invalid purpose or idempotency key")
    if sha is not None and (not isinstance(sha, str) or not re.fullmatch(r"[a-f0-9]{64}", sha)):
        raise HTTPException(400, "Invalid SHA-256")
    if size is not None and (type(size) is not int or not 1 <= size <= IMAGE_LIMIT):
        raise HTTPException(400, "Invalid image size")
    with request.app.state.ledger.transaction() as db:
        upload = db.execute("SELECT * FROM uploads WHERE nonce=?", (nonce,)).fetchone()
        if upload is not None and (upload["purpose"], upload["digest"], upload["size"]) != (purpose, sha, size):
            raise HTTPException(409, "Idempotency key already has different metadata")
        asset = db.execute("""
            SELECT * FROM assets WHERE digest=? AND purpose=? AND state='ready'
        """, (sha, purpose)).fetchone()
        if upload is not None and upload["asset_id"] is not None:
            asset = db.execute(
                "SELECT * FROM assets WHERE id=? AND state='ready'", (upload["asset_id"],)
            ).fetchone()
        if asset is not None:
            if size is not None and asset["size"] != size:
                raise HTTPException(409, "Conflicting asset size")
            if purpose == "outbound":
                db.execute("UPDATE assets SET retain_until=? WHERE id=?",
                           (int(time.time()) + OUTBOUND_SECONDS, asset["id"]))
            if upload is None:
                db.execute("INSERT INTO uploads VALUES (?, ?, ?, ?, ?, ?, ?)",
                           (secrets.token_hex(16), nonce, sha, purpose, size, asset["id"], int(time.time())))
            return JSONResponse(public_asset(asset))
        if upload is not None:
            return JSONResponse({"uploadId": upload["id"]})
        upload_id = secrets.token_hex(16)
        db.execute("INSERT INTO uploads VALUES (?, ?, ?, ?, ?, NULL, ?)", (upload_id, nonce, sha, purpose, size, int(time.time())))
        return JSONResponse({"uploadId": upload_id}, status_code=201)


def commit_upload(app, upload, stream, sha, size, mime):
    ledger, storage = app.state.ledger, app.state.storage
    keep = int(time.time()) + OUTBOUND_SECONDS
    with ledger.transaction() as db:
        current = db.execute("SELECT * FROM uploads WHERE id=?", (upload["id"],)).fetchone()
        if current is None:
            raise HTTPException(404, "Upload reservation expired")
        if current["asset_id"] is not None:
            claimed = db.execute("SELECT * FROM assets WHERE id=?", (current["asset_id"],)).fetchone()
            if claimed is None or claimed["digest"] != sha or claimed["size"] != size:
                raise HTTPException(409, "Upload ID already represents different content")
        asset = db.execute("SELECT * FROM assets WHERE digest=? AND purpose=?",
                           (sha, upload["purpose"])).fetchone()
        if asset is None:
            db.execute("INSERT INTO assets VALUES (?, ?, ?, ?, ?, 'pending', ?)",
                       (secrets.token_hex(16), sha, upload["purpose"], size, mime, keep))
            asset = db.execute("SELECT * FROM assets WHERE digest=? AND purpose=?",
                               (sha, upload["purpose"])).fetchone()
        if asset["state"] == "deleting":
            raise HTTPException(409, "Object cleanup in progress")
        db.execute("UPDATE assets SET retain_until=max(retain_until,?) WHERE id=?", (keep, asset["id"]))
        db.execute("UPDATE uploads SET asset_id=? WHERE id=?", (asset["id"], upload["id"]))
    if asset["state"] == "pending":
        if not storage.verify(asset):
            storage.put(asset, stream)
        if not storage.verify(asset):
            raise HTTPException(502, "Object commit not confirmed")
    with ledger.transaction() as db:
        db.execute("UPDATE assets SET state='ready', retain_until=max(retain_until,?) WHERE id=?", (keep, asset["id"]))
    return public_asset(asset)


async def upload_image(request):
    authenticate(request)
    app = request.app
    with app.state.ledger.transaction() as db:
        upload = db.execute("SELECT * FROM uploads WHERE id=?", (request.path_params["id"],)).fetchone()
    if upload is None:
        raise HTTPException(404, "Upload not found")
    size = 0
    checksum = hashlib.sha256()
    try:
        async with asyncio.timeout(TRANSFER_SECONDS), app.state.uploads:
            with tempfile.TemporaryFile(dir=app.state.data_dir) as stream:
                async for chunk in request.stream():
                    size += len(chunk)
                    if size > IMAGE_LIMIT:
                        raise HTTPException(413, "Image too large")
                    checksum.update(chunk)
                    stream.write(chunk)
                sha = checksum.hexdigest()
                if upload["digest"] not in (None, sha) or upload["size"] not in (None, size):
                    raise HTTPException(422, "Upload differs from reservation")
                stream.seek(0)
                mime = image_mime(stream.read(12))
                stream.seek(0)
                # One process and a bounded lock stripe prevent competing final writes.
                lock = app.state.locks[int(sha[:2], 16) % len(app.state.locks)]
                async with lock:
                    worker = asyncio.create_task(asyncio.to_thread(commit_upload, app, upload, stream, sha, size, mime))
                    try:
                        asset = await asyncio.shield(worker)
                    except asyncio.CancelledError:
                        with suppress(Exception):
                            await worker
                        raise
    except (ClientDisconnect, TimeoutError):
        raise HTTPException(408, "Upload interrupted") from None
    return JSONResponse(asset)


async def lease(request):
    authenticate(request)
    fields = await json_fields(request)
    use = fields.get("use")
    if use not in ("preview", "outbound"):
        raise HTTPException(400, "Invalid use")
    now = int(time.time())
    requested_ttl = 3600 if use == "outbound" else 900
    ttl = min(requested_ttl, int(os.environ.get("MEDIA_LEASE_MAX_SECONDS", "3600")))
    with request.app.state.ledger.transaction() as db:
        asset = db.execute("SELECT * FROM assets WHERE id=? AND state='ready'",
                           (request.path_params["id"],)).fetchone()
        if asset is None:
            raise HTTPException(404, "Asset not found")
        if asset["purpose"] == "outbound":
            db.execute("UPDATE assets SET retain_until=max(retain_until,?) WHERE id=?",
                       (now + OUTBOUND_SECONDS, asset["id"]))
    url = await asyncio.to_thread(request.app.state.storage.presign, asset, ttl)
    return JSONResponse({**public_asset(asset), "url": url,
                         "expiresAt": datetime.fromtimestamp(now + ttl, timezone.utc).isoformat()},
                        headers={"Cache-Control": "no-store"})


async def bind(request):
    authenticate(request)
    fields = await json_fields(request)
    reference = fields.get("reference")
    if not isinstance(reference, str) or not 1 <= len(reference) <= 256:
        raise HTTPException(400, "Invalid reference")
    with request.app.state.ledger.transaction() as db:
        asset = db.execute("SELECT * FROM assets WHERE id=? AND state='ready' AND purpose='original'",
                           (request.path_params["id"],)).fetchone()
        if asset is None:
            raise HTTPException(404, "Original not found")
        db.execute("INSERT OR IGNORE INTO bindings VALUES (?, ?)", (asset["id"], reference))
    return JSONResponse({"bound": True})


def collect(app):
    with app.state.ledger.transaction() as db:
        now = int(time.time())
        db.execute("DELETE FROM uploads WHERE created_at<?", (now - OUTBOUND_SECONDS * 2,))
        assets = db.execute("""SELECT * FROM assets
            WHERE state='deleting' OR (retain_until<=? AND (purpose='outbound' OR state='pending'))
            LIMIT 100""", (now,)).fetchall()
        db.executemany("UPDATE assets SET state='deleting' WHERE id=?", [(asset["id"],) for asset in assets])
    for asset in assets:
        app.state.storage.delete(asset)
        with app.state.ledger.transaction() as db:
            db.execute("DELETE FROM uploads WHERE asset_id=?", (asset["id"],))
            db.execute("DELETE FROM assets WHERE id=?", (asset["id"],))


async def cleanup(app):
    while True:
        try:
            await asyncio.to_thread(collect, app)
        except Exception as failure:
            logging.error("Media cleanup failed (%s)", type(failure).__name__)
        await asyncio.sleep(60)


@asynccontextmanager
async def lifespan(app):
    directory = Path(os.environ.get("MEDIA_DATA_DIR", "data"))
    directory.mkdir(parents=True, exist_ok=True)
    app.state.data_dir = directory
    if int(os.environ.get("MEDIA_LEASE_MAX_SECONDS", "3600")) < 60:
        raise ValueError("MEDIA_LEASE_MAX_SECONDS must be at least 60")
    identity = json.dumps([os.environ.get(key, "") for key in (
        "MEDIA_BACKEND", "MEDIA_BUCKET", "MEDIA_REGION", "MEDIA_ENDPOINT", "MEDIA_PREFIX",
    )])
    app.state.ledger = Ledger(directory / "ledger.sqlite3", digest(identity))
    app.state.storage = S3Storage()
    app.state.locks = [asyncio.Lock() for _ in range(32)]
    app.state.uploads = asyncio.Semaphore(2)
    cleaner = asyncio.create_task(cleanup(app))
    try:
        yield
    finally:
        cleaner.cancel()
        with suppress(asyncio.CancelledError):
            await cleaner


async def health(request):
    return JSONResponse({"ready": True})


async def http_error(request, failure):
    return JSONResponse({"error": failure.detail}, status_code=failure.status_code)


async def storage_error(request, failure):
    logging.error("Media gateway request failed (%s)", type(failure).__name__)
    return JSONResponse({"error": "Media gateway operation failed"}, status_code=502)


app = Starlette(lifespan=lifespan, routes=[
    Route("/health", health),
    Route("/v1/pair", pair, methods=["POST"]),
    Route("/v1/capabilities", capabilities),
    Route("/v1/uploads", reserve, methods=["POST"]),
    Route("/v1/uploads/{id}", upload_image, methods=["PUT"]),
    Route("/v1/assets/{id}/read-lease", lease, methods=["POST"]),
    Route("/v1/assets/{id}/bindings", bind, methods=["POST"]),
], exception_handlers={HTTPException: http_error, Exception: storage_error})
