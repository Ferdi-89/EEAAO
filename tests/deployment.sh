#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
for file in deploy/*.sh; do bash -n "$file"; done
bash deploy/setup.sh plan assistant.example.org
for host in 'https://bad.example' 'a..example' 'eeaao.domain-anda.com' 'a.example/path' 'no-dot' '-abc.example' 'example.org:1234'; do
    if bash deploy/setup.sh plan "$host" >/dev/null 2>&1; then
        echo "Unexpected accepted hostname" >&2
        exit 1
    fi
done
for name in gateway planner notify telemetry accounts ai; do
    grep -Fq "eeaao@$name.service" deploy/systemd/eeaao.target
done
grep -Fq '127.0.0.1:5555' config/cloudflared.yml.example
grep -Fq 'service: http_status:404' config/cloudflared.yml.example
[[ $(grep -c 'service: http://' config/cloudflared.yml.example) == 1 ]]
if command -v systemd-analyze >/dev/null; then
    # Validate unit dependencies on a build host where /opt/eeaao is not installed.
    stage=$(mktemp -d)
    trap 'rm -rf -- "$stage"' EXIT
    for unit in deploy/systemd/*; do
        sed 's|^ExecStart=.*|ExecStart=/usr/bin/true|' "$unit" >"$stage/${unit##*/}"
    done
    SYSTEMD_UNIT_PATH="$stage:" systemd-analyze verify --man=no "$stage"/*
fi
echo 'Deployment checks passed.'
