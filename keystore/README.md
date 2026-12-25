# Keys

## `dev.p12` — the development key (committed, on purpose)

This PKCS#12 keystore signs the **preview builds** published at
<https://github.com/Man3ric/Leo/releases/tag/dev-latest>.

It is in the repository deliberately. A preview build has to be *updatable in
place*: if the device already has Leo installed and the new APK is signed with a
different certificate, Android refuses the update with "package conflicts with an
installed version". One stable key means every preview build simply updates.

| | |
|---|---|
| Format | PKCS#12 |
| Alias | `leo-dev` |
| Password | `leo-dev` |
| Key | RSA 2048, self-signed, valid until 2036 |

**What this key is not:** it is not a secret. Anyone can sign an APK that claims
to be Leo and update a device that installed a preview build. That is acceptable
for a preview key on a public repository — and it is exactly why the real
release key must never live here.

Regenerate it (only if you accept breaking in-place preview updates):

```bash
python3 scripts/make-dev-keystore.py --force
```

## The release key

The real release key is **not** in this repository. CI expects it as secrets:

| Secret | Value |
|---|---|
| `LEO_KEYSTORE_BASE64` | base64 of the `.jks` file |
| `LEO_KEYSTORE_PASSWORD` | keystore password |
| `LEO_KEY_ALIAS` | key alias |
| `LEO_KEY_PASSWORD` | key password |

The tagged release workflow writes a temporary `keystore.properties`, builds, and
deletes it. Keep the release key backed up somewhere safe: if it is lost, updates
to an installed release have to ship under a new package name.
