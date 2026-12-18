"""Transfer Error Prone SARIF between runners without publishing download links."""

import base64
import gzip
import hashlib
import json
import os
import sys
from pathlib import Path


# Stay below 128 KiB per environment variable and 1 MB UTF-16 per matrix job.
CHUNK_SIZE = 120_000
MAX_CHUNKS = 4


def pack(index, version):
    report = Path(os.environ["RUNNER_TEMP"]) / f"{version}.sarif"
    data = base64.b64encode(gzip.compress(report.read_bytes(), mtime=0))
    key = f"report_{index}"
    with open(os.environ["GITHUB_OUTPUT"], "a") as outputs:
        if len(data) > CHUNK_SIZE * MAX_CHUNKS:
            # Only the reporting job should fail for oversized diagnostics.
            print(f"{key}=oversized", file=outputs)
            return
        count = (len(data) + CHUNK_SIZE - 1) // CHUNK_SIZE
        print(f"{key}={version}:{count}:{hashlib.sha256(data).hexdigest()}", file=outputs)
        for i in range(count):
            chunk = data[i * CHUNK_SIZE:(i + 1) * CHUNK_SIZE]
            print(f"{key}_{i}={chunk.decode('ascii')}", file=outputs)


def unpack(directory):
    directory.mkdir(parents=True, exist_ok=True)
    for index, version in enumerate(json.loads(os.environ["EXPECTED_VERSIONS"])):
        key = f"REPORT_{index}"
        manifest = os.environ.get(key, "")
        if manifest == "oversized":
            sys.exit(f"::error::Error Prone report for {version} exceeds {MAX_CHUNKS * CHUNK_SIZE} encoded bytes.")
        target, _, metadata = manifest.partition(":")
        count, _, digest = metadata.partition(":")
        if target != version or not count.isdigit() or not 1 <= int(count) <= MAX_CHUNKS:
            sys.exit(f"::error::Missing or invalid Error Prone output for {version}. Check the matrix output mapping.")
        # A partial rerun may produce fewer chunks. Only consume the declared ones.
        chunks = [os.environ.get(f"{key}_{i}", "") for i in range(int(count))]
        if not all(chunks):
            sys.exit(f"::error::Missing Error Prone chunk for {version}.")
        data = "".join(chunks).encode("ascii")
        if hashlib.sha256(data).hexdigest() != digest:
            sys.exit(f"::error::Incomplete or corrupt Error Prone report for {version}.")
        (directory / f"{version}.sarif").write_bytes(gzip.decompress(base64.b64decode(data, validate=True)))


if __name__ == "__main__":
    if sys.argv[1] == "pack":
        pack(sys.argv[2], sys.argv[3])
    elif sys.argv[1] == "unpack":
        unpack(Path(sys.argv[2]))
    else:
        sys.exit("Expected pack or unpack")
