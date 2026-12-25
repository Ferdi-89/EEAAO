#!/usr/bin/env bash
set -euo pipefail

# Mengganti placeholder static HTTPS Cloudflare Tunnel URL di seluruh klien & template config.
# Penggunaan:
#   ./scripts/set_tunnel_url.sh https://eeaao.domainku.com

if [[ $# -ne 1 ]]; then
  echo "Usage: $0 https://your-static-tunnel.example.com" >&2
  exit 1
fi

RAW_URL="${1%/}"
if [[ ! "$RAW_URL" =~ ^https://[a-zA-Z0-9.-]+$ ]]; then
  echo "Error: URL harus diawali https:// dan berupa hostname valid tanpa path (mis. https://eeaao.domainku.com)." >&2
  exit 1
fi

HOST="${RAW_URL#https://}"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

TARGETS=(
  "$REPO_ROOT/clients/android-app/app/src/main/java/com/eeaao/app/core/data/AppDefaults.kt"
  "$REPO_ROOT/clients/android-service/app/src/main/java/com/eeaao/service/EeaaoConfig.kt"
  "$REPO_ROOT/clients/windows-app/EeaaoDesktop.cs"
  "$REPO_ROOT/config/cloudflared.yml.example"
  "$REPO_ROOT/config/eeaao.toml.example"
)

for file in "${TARGETS[@]}"; do
  if [[ -f "$file" ]]; then
    python3 - "$file" "$RAW_URL" "$HOST" <<'PY'
import re, sys
path, url, host = sys.argv[1], sys.argv[2], sys.argv[3]
with open(path, "r", encoding="utf-8") as f:
    text = f.read()
if path.endswith("cloudflared.yml.example"):
    text = re.sub(r"(hostname:\s*)[^\s]+", r"\1" + host, text)
elif path.endswith("eeaao.toml.example"):
    text = re.sub(r"https://eeaao\.domain-anda\.com", url, text)
else:
    text = re.sub(
        r'(const val DEFAULT_SERVER_URL\s*=\s*")https://[^"]+(")',
        r'\1' + url + r'\2',
        text,
    )
    text = re.sub(
        r'(public const string DefaultServerUrl\s*=\s*")https://[^"]+(")',
        r'\1' + url + r'\2',
        text,
    )
with open(path, "w", encoding="utf-8") as f:
    f.write(text)
PY
    echo "Updated: $file"
  fi
done

echo ""
echo "Selesai! Hostname statis diset ke: $RAW_URL"
echo "Langkah berikutnya:"
echo "  1. Set EEAAO_ALLOWED_ORIGINS=$RAW_URL di /etc/eeaao/secrets.env"
echo "  2. Rebuild clients/android-app, clients/android-service, dan clients/windows-app"
