#!/usr/bin/env bash
# Run from the extracted, verified x86_64 Linux release. No credentials on stdout.
set +x
set -euo pipefail
umask 077
cd "$(dirname "$0")"
names=(gateway planner notify telemetry accounts ai)
ports=(5555 8081 8082 8083 8084 8085)
root=/opt/eeaao
etc=/etc/eeaao
tunnel=/etc/eeaao-tunnel
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

validate_host() {
    local label
    [[ $host =~ ^[a-z0-9.-]+$ && $host == *.* && $host != *. && ${#host} -le 253 ]] || fail 'Use a lowercase DNS hostname without scheme or path.'
    [[ $host != eeaao.domain-anda.com && $host != *..* ]] || fail 'Replace placeholder or invalid hostname.'
    IFS=. read -ra labels <<< "$host"
    for label in "${labels[@]}"; do
        [[ $label =~ ^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$ ]] || fail 'Invalid DNS label.'
    done
}

preflight() {
    [[ $EUID == 0 && -f /etc/arch-release && $(uname -m) == x86_64 ]] || fail 'Expected root on Arch Linux x86_64.'
    [[ -d /run/systemd/system && -f /sys/fs/cgroup/cgroup.controllers ]] || fail 'systemd and cgroup v2 required.'
    for tool in systemctl curl jq openssl sqlite3 zstd sha256sum tar useradd ss flock; do
        command -v "$tool" >/dev/null || fail "Missing $tool"
    done
    exec 8>/run/eeaao-setup.lock
    flock -n 8 || fail 'Another installation is running.'
}

account() {
    if ! id "eeaao-$1" >/dev/null 2>&1; then
        useradd --system --user-group --no-create-home --shell /usr/bin/nologin "eeaao-$1"
    fi
    [[ $(id -gn "eeaao-$1") == "eeaao-$1" && $(id -u "eeaao-$1") != 0 ]] || fail 'Unexpected service account.'
}

init_env() {
    if [[ ! -e $etc/common.env ]]; then
        [[ -z $(ls -A "$etc") ]] || fail 'Existing configuration detected. Migrate manually without rotating keys.'
        for name in "${names[@]}"; do
            [[ ! -e /var/lib/eeaao-$name/$name.db && ! -e /var/lib/eeaao/$name.db ]] || fail 'Existing database without configuration. Restore original keys.'
        done
        # Commit common.env last. Interruptions cannot regenerate a live key.
        printf 'EEAAO_ADMIN_PASSWORD=%s\nEEAAO_JWT_SECRET=%s\nEEAAO_ALLOWED_ORIGINS=https://%s\n' \
            "$(openssl rand -hex 24)" "$(openssl rand -hex 32)" "$host" >"$etc/gateway.env"
        for name in accounts ai; do
            printf 'EEAAO_MASTER_KEY=%s\n' "$(openssl rand -hex 32)" >"$etc/$name.env"
        done
        printf 'EEAAO_NTFY_ENABLED=false\n' >"$etc/notify.env"
        touch "$etc/planner.env" "$etc/telemetry.env"
        printf 'EEAAO_INTERNAL_TOKEN=%s\nEEAAO_ALLOW_REGISTRATION=false\nEEAAO_AI_MODE=confirm_high_risk\n' \
            "$(openssl rand -hex 32)" >"$etc/common.env"
    fi
    for name in common "${names[@]}"; do
        [[ -f $etc/$name.env && ! -L $etc/$name.env ]] || fail "Missing $name.env. Restore configuration."
        [[ $(stat -c '%u:%a' "$etc/$name.env") == 0:600 ]] || fail "Expected root:600 for $name.env."
    done
    grep -Fxq "EEAAO_ALLOWED_ORIGINS=https://$host" "$etc/gateway.env" || fail 'Origin does not match existing gateway.'
}

verify() {
    local i name port pid rss total=0 data sockets
    for i in "${!names[@]}"; do
        name=${names[i]}
        port=${ports[i]}
        systemctl is-active --quiet "eeaao@$name.service" || return 1
        data=$(curl --noproxy '*' -fsS --max-time 3 "http://127.0.0.1:$port/healthz") || return 1
        jq -e --arg n "eeaao-$name" '.service==$n and .status=="ok"' <<<"$data" >/dev/null || return 1
        pid=$(systemctl show -p MainPID --value "eeaao@$name.service") || return 1
        sockets=$(ss -H -ltnp "sport = :$port") || return 1
        [[ $(awk '{print $4}' <<<"$sockets") == "127.0.0.1:$port" && $sockets == *"pid=$pid,"* ]] || return 1
        rss=$(awk '/^VmRSS:/ {print $2}' "/proc/$pid/status") || return 1
        [[ $rss =~ ^[0-9]+$ ]] || return 1
        total=$((total+rss))
        printf '%-12s 127.0.0.1:%s  %s KiB RSS\n' "$name" "$port" "$rss"
    done
    for path in /admin /pc /assets/identity.css /assets/orbit.svg; do
        curl --noproxy '*' -fsS --max-time 5 "http://127.0.0.1:5555$path" >/dev/null || return 1
    done
    data=$(curl --noproxy '*' -fsS --max-time 3 http://127.0.0.1:5555/api/v1/auth/registration-status) || return 1
    jq -e '.enabled==false or .invite_required==true' <<<"$data" >/dev/null || return 1
    printf 'Service RSS: %s KiB / 471040 KiB\n' "$total"
    (( total < 460*1024 ))
}

activate() {
    ln -s "$1" "$root/.next-$$"
    mv -Tf "$root/.next-$$" "$root/current"
}

install_app() {
    [[ -f SHA256SUMS ]] || fail 'Use the unpacked Linux artifact.'
    sha256sum --check --strict --quiet SHA256SUMS || fail 'Checksum mismatch.'
    local dest previous resume_tunnel=false
    dest="$root/releases/$(sha256sum SHA256SUMS | cut -c1-16)"
    previous=$(readlink "$root/current" || true)
    if [[ -z $previous ]]; then
        [[ -z $(ss -H -ltn 'sport = :5555 or ( sport >= :8081 and sport <= :8085 )') ]] || fail 'Ports 5555 or 8081–8085 already in use.'
    else
        [[ $previous == "$root/releases/"* && -x $previous/backup.sh ]] || fail 'Unknown previous installation.'
        if [[ $previous == "$dest" ]]; then
            verify && return 0
            fail 'Existing release is unhealthy. Inspect systemd units before retrying.'
        fi
        "$previous/backup.sh"
    fi
    install -d -m700 "$etc" /var/backups/eeaao
    init_env
    install -d -m755 "$root" "$root/releases" "$dest" "$dest/bin" "$dest/systemd"
    for name in "${names[@]}"; do
        account "$name"
        install -m755 "bin/eeaao-$name" "$dest/bin/"
    done
    install -m755 backup.sh "$dest/"
    install -m644 systemd/* "$dest/systemd/"
    if systemctl is-active --quiet eeaao-tunnel.service; then
        resume_tunnel=true
        systemctl stop eeaao-tunnel.service
    fi
    install -m644 "$dest"/systemd/* /etc/systemd/system/
    systemctl daemon-reload
    activate "$dest"
    systemctl enable eeaao.target
    if systemctl restart eeaao.target; then
        for _ in {1..15}; do
            if verify; then
                systemctl enable --now eeaao-backup.timer
                if [[ $resume_tunnel == true ]]; then
                    systemctl start eeaao-tunnel.service
                fi
                echo 'Local checks passed.'
                return 0
            fi
            sleep 1
        done
    fi
    systemctl stop eeaao.target
    if [[ -n $previous ]]; then
        activate "$previous"
        install -m644 "$previous"/systemd/* /etc/systemd/system/
        systemctl daemon-reload
        systemctl start eeaao.target
    else
        systemctl disable eeaao.target
        unlink "$root/current"
    fi
    fail 'New release failed validation. Check unit status and schema compatibility.'
}

prepare_tunnel() {
    local uuid=$1 cred=$2
    [[ $uuid =~ ^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$ ]] || fail 'Invalid tunnel UUID.'
    [[ -x /usr/bin/cloudflared && $cred == /* && -f $cred ]] || fail 'Install cloudflared and supply an absolute credentials path.'
    jq -e --arg id "$uuid" '.TunnelID==$id and (.TunnelSecret|type=="string")' "$cred" >/dev/null 2>&1 || fail 'Credentials do not match this tunnel.'
    grep -Fxq "EEAAO_ALLOWED_ORIGINS=https://$host" "$etc/gateway.env" || fail 'Gateway hostname mismatch.'
    verify || fail 'Local checks failed.'
    [[ ! -e $tunnel/config.yml ]] || fail 'A tunnel is already configured. Review it before replacing it.'
    account tunnel
    install -d -m750 -g eeaao-tunnel "$tunnel"
    install -m640 -g eeaao-tunnel "$cred" "$tunnel/$uuid.json"
    sed -E -e "s/YOUR-TUNNEL-UUID/$uuid/g" -e "s/^([[:space:]]*hostname:[[:space:]]*).*/\1$host/" cloudflared.yml.example >"$tunnel/candidate.yml"
    chgrp eeaao-tunnel "$tunnel/candidate.yml"
    chmod 640 "$tunnel/candidate.yml"
    runuser -u eeaao-tunnel -- cloudflared tunnel --config "$tunnel/candidate.yml" ingress validate
    mv "$tunnel/candidate.yml" "$tunnel/config.yml"
    echo 'Tunnel validated, not started. Check DNS and access policy before enabling eeaao-tunnel.service.'
}

host=${2:-}
case ${1:-} in
    plan)
        validate_host
        printf 'Arch Linux x86_64 | https://%s -> 127.0.0.1:5555\n' "$host"
        echo 'Six services, SQLite WAL, systemd slice 400M/460M, registration closed, daily backup.'
        echo 'No changes made.'
        ;;
    install) validate_host; preflight; install_app ;;
    verify) preflight; verify || fail 'Server verification failed.' ;;
    tunnel) validate_host; preflight; prepare_tunnel "${3:-}" "${4:-}" ;;
    *) fail 'Usage: setup.sh plan HOST | install HOST | verify | tunnel HOST UUID /path/to/credentials.json' ;;
esac
