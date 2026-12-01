# Releases and verification

All official Dsu Extended releases are built, tested, signed, and attested in GitHub Actions CI ([`.github/workflows/release.yml`](../.github/workflows/release.yml)). Open the [GitHub Releases page](https://github.com/kerneldroid/Dsu-Extended/releases) to download release files.

| File | What it verifies |
| --- | --- |
| `app-release.apk` | Android installer signed with the Dsu Extended release key. |
| `SHA256SUMS` | Expected SHA-256 digest of `app-release.apk`. |
| `dsu-extended-provenance.sigstore.json` | Sigstore build provenance bundle linking the APK digest to the GitHub Actions release workflow. |

## Verify a downloaded APK

Download `app-release.apk` and `SHA256SUMS` from the same release and verify the checksum:

```sh
sha256sum --check SHA256SUMS
```

To verify build provenance with the [GitHub CLI](https://cli.github.com/) (`gh auth login` required):

```sh
gh attestation verify ./app-release.apk \
  --repo kerneldroid/Dsu-Extended \
  --signer-workflow kerneldroid/Dsu-Extended/.github/workflows/release.yml
```

To verify offline using the downloaded provenance bundle, add `--bundle ./dsu-extended-provenance.sigstore.json`.

You can also inspect the Android signing certificate with `apksigner verify --print-certs app-release.apk` from Android SDK Build Tools. The expected SHA-256 certificate digest is:

```text
f20611c8371f47af456a81d3682e31955655fec43178bb5d5d6d40778e85878b
```
