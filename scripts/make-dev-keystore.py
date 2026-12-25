#!/usr/bin/env python3
"""Generate the development signing key for preview builds.

This key signs the "dev-latest" preview APKs. It lives in the repository on
purpose: a preview build has to be *updatable in place* on the device that
already has Leo installed, and that requires the same certificate every time.

It is NOT a release key. The real release key belongs in GitHub secrets
(LEO_KEYSTORE_BASE64 and friends) and must never be committed.

Usage:
    python3 scripts/make-dev-keystore.py            # writes keystore/dev.p12
    python3 scripts/make-dev-keystore.py --force    # overwrite an existing key

Requires the `cryptography` package.
"""
import datetime
import os
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID

try:
    # cryptography >= 43 moved the PKCS#12 helpers into their own module.
    from cryptography.hazmat.primitives.serialization import pkcs12
except ImportError:  # pragma: no cover - older cryptography releases
    pkcs12 = serialization

PASSWORD = b"leo-dev"
ALIAS = "leo-dev"
OUTPUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "keystore", "dev.p12")


def main() -> int:
    if os.path.exists(OUTPUT) and "--force" not in sys.argv:
        print(f"{OUTPUT} already exists. Keeping it: changing the key would break")
        print("in-place updates of an already installed Leo.")
        return 0

    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([
        x509.NameAttribute(NameOID.COMMON_NAME, "Leo Development"),
        x509.NameAttribute(NameOID.ORGANIZATION_NAME, "Leo (development key)"),
    ])
    now = datetime.datetime.now(datetime.timezone.utc)
    certificate = (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(days=1))
        .not_valid_after(now + datetime.timedelta(days=3650))
        .add_extension(x509.BasicConstraints(ca=True, path_length=None), critical=True)
        .sign(key, hashes.SHA256())
    )

    bundle = pkcs12.serialize_key_and_certificates(
        name=ALIAS.encode(),
        key=key,
        cert=certificate,
        cas=None,
        encryption_algorithm=serialization.BestAvailableEncryption(PASSWORD),
    )

    os.makedirs(os.path.dirname(OUTPUT), exist_ok=True)
    with open(OUTPUT, "wb") as handle:
        handle.write(bundle)

    print(f"wrote {OUTPUT}")
    print(f"alias: {ALIAS}")
    print("password: leo-dev")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
