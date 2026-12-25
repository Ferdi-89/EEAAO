#!/usr/bin/env bash
# Package only the Linux binaries and reviewed deployment files.
set -euo pipefail
cd "$(dirname "$0")/.."
src=${1:-target/release}
mkdir -p target
stage=$(mktemp -d target/package.XXXXXXXX)
trap 'rm -rf -- "$stage"' EXIT
pkg="$stage/eeaao"
mkdir -p "$pkg/bin" "$pkg/systemd"
for name in gateway planner notify telemetry accounts ai; do
    # Check ELF class, byte order and e_machine even on a cross-compiling host.
    magic=$(od -An -v -tx1 -N20 "$src/eeaao-$name" | tr -d '[:space:]')
    [[ $magic == 7f454c460201????????????????????????3e00 ]] || { echo "Not a Linux x86_64 binary: $name" >&2; exit 1; }
    install -m755 "$src/eeaao-$name" "$pkg/bin/"
done
install -m755 deploy/{setup,backup}.sh "$pkg/"
install -m644 deploy/systemd/* "$pkg/systemd/"
install -m644 config/cloudflared.yml.example docs/DEPLOY_CLOUDFLARED.md "$pkg/"
(cd "$pkg" && sha256sum bin/* systemd/* setup.sh backup.sh cloudflared.yml.example DEPLOY_CLOUDFLARED.md > SHA256SUMS)
tar -C "$stage" -czf target/eeaao-linux-x86_64.tar.gz eeaao
(cd target && sha256sum eeaao-linux-x86_64.tar.gz > eeaao-linux-x86_64.tar.gz.sha256)
