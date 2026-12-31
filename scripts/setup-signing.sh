#!/usr/bin/env bash
# Run locally as the repository owner; never commit the files this creates.
set -euo pipefail
umask 077
repo="${1:-}"
keydir="${2:-$HOME/.config/jackbox-client/signing}"
for cmd in gh keytool openssl base64; do command -v "$cmd" >/dev/null || { echo "Install $cmd first." >&2; exit 1; }; done
gh auth status --hostname github.com >/dev/null
if [[ -z "$repo" ]]; then repo="$(gh repo view --json nameWithOwner --jq .nameWithOwner)"; fi
# A fresh key is safe only when no stable signing key already exists.
existing="$(gh secret list --repo "$repo" --json name --jq '.[].name')"
if grep -Eq '^ANDROID_(KEYSTORE_B64|STORE_PASSWORD|KEY_ALIAS|KEY_PASSWORD)$' <<<"$existing"; then
  echo 'Signing secrets already exist. Stop: preserve the existing release key.' >&2
  exit 1
fi
mkdir -p "$keydir"
chmod 700 "$keydir"
if [[ -e "$keydir/release.p12" || -e "$keydir/password" ]]; then
  echo "Signing backup already exists. Do not generate a different key. See docs/releasing.md." >&2
  exit 1
fi
openssl rand -hex 32 > "$keydir/password"
keytool -genkeypair -storetype PKCS12 -keystore "$keydir/release.p12" \
  -storepass:file "$keydir/password" -keypass:file "$keydir/password" \
  -alias jackbox -keyalg RSA -keysize 3072 -validity 10000 \
  -dname 'CN=Jackbox Client Release' -noprompt
printf 'Store the encrypted key and password securely (separate backups).\n'
base64 < "$keydir/release.p12" | tr -d '\r\n' | gh secret set ANDROID_KEYSTORE_B64 --repo "$repo"
tr -d '\r\n' < "$keydir/password" | gh secret set ANDROID_STORE_PASSWORD --repo "$repo"
printf '%s' jackbox | gh secret set ANDROID_KEY_ALIAS --repo "$repo"
tr -d '\r\n' < "$keydir/password" | gh secret set ANDROID_KEY_PASSWORD --repo "$repo"
gh workflow run ci.yml --repo "$repo"
echo 'Signing configured. Check the CI and releases workflow.'
