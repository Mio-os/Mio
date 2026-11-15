import os
from urllib.parse import urlsplit

import boto3
from botocore.client import Config
from botocore.exceptions import ClientError


class S3Storage:
    def __init__(self):
        backend = os.environ.get("MEDIA_BACKEND", "aws")
        if backend not in ("aws", "r2", "custom"):
            raise ValueError("MEDIA_BACKEND must be aws, r2 or custom")
        self.bucket = os.environ["MEDIA_BUCKET"]
        self.prefix = os.environ.get("MEDIA_PREFIX", "minechat-media").strip("/")
        if not self.prefix:
            raise ValueError("MEDIA_PREFIX must be non-empty")
        endpoint = os.environ.get("MEDIA_ENDPOINT") or None
        if backend != "aws" and (
            not endpoint or urlsplit(endpoint).scheme != "https" or not urlsplit(endpoint).hostname
        ):
            raise ValueError("R2 and custom backends require an HTTPS MEDIA_ENDPOINT")
        region = "auto" if backend == "r2" else os.environ["MEDIA_REGION"]
        if backend == "aws" and endpoint is None:
            domain = "amazonaws.com.cn" if region.startswith("cn-") else "amazonaws.com"
            endpoint = f"https://s3.{region}.{domain}"
        self.client = boto3.client(
            "s3",
            endpoint_url=endpoint,
            region_name=region,
            config=Config(
                signature_version="s3v4",
                connect_timeout=10, read_timeout=30, retries={"total_max_attempts": 2},
                request_checksum_calculation="when_required",
                response_checksum_validation="when_required",
                s3={"addressing_style": os.environ.get(
                    "MEDIA_ADDRESSING", "path" if backend != "aws" else "auto"
                )},
            ),
        )
        self.conditional = backend != "custom"

    def key(self, asset):
        return f"{self.prefix}/{asset['purpose']}/{asset['id']}"

    def verify(self, asset):
        try:
            metadata = self.client.head_object(Bucket=self.bucket, Key=self.key(asset))
        except ClientError as failure:
            if failure.response["Error"]["Code"] in ("404", "NoSuchKey", "NotFound"):
                return False
            raise
        if (metadata["ContentLength"] != asset["size"]
                or metadata["Metadata"].get("sha256") != asset["digest"]):
            raise ValueError("Stored object does not match ledger")
        return True

    def put(self, asset, stream):
        options = {"IfNoneMatch": "*"} if self.conditional else {}
        self.client.put_object(
            Bucket=self.bucket, Key=self.key(asset), Body=stream,
            ContentLength=asset["size"], ContentType=asset["mime"],
            Metadata={"sha256": asset["digest"]}, **options,
        )

    def delete(self, asset):
        self.client.delete_object(Bucket=self.bucket, Key=self.key(asset))

    def presign(self, asset, seconds):
        return self.client.generate_presigned_url(
            "get_object", Params={"Bucket": self.bucket, "Key": self.key(asset)},
            ExpiresIn=seconds,
        )
