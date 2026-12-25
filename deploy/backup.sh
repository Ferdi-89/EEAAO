#!/usr/bin/env bash
set -euo pipefail
umask 077
cd /var/backups/eeaao
exec 9>.lock
flock -n 9
stamp=$(date -u +%Y%m%dT%H%M%SZ)
stage=$(mktemp -d .snapshot.XXXXXXXX)
trap 'rm -f -- "$stage"/*.db "$stage"/snapshot.tmp && rmdir -- "$stage"' EXIT
for name in gateway planner notify telemetry accounts ai; do
    db="/var/lib/eeaao-$name/$name.db"
    [[ -f $db && ! -L $db ]] || { echo "Missing database for $name" >&2; exit 1; }
    sqlite3 -readonly -cmd '.timeout 5000' "$db" ".backup $stage/$name.db"
    [[ $(sqlite3 -readonly "$stage/$name.db" 'PRAGMA quick_check;') == ok ]]
done
tar -C "$stage" -cf - gateway.db planner.db notify.db telemetry.db accounts.db ai.db |
    zstd -q -T1 -2 -o "$stage/snapshot.tmp"
mv -- "$stage/snapshot.tmp" "eeaao-$stamp.tar.zst"
find . -maxdepth 1 -type f -name 'eeaao-????????T??????Z.tar.zst' -mtime +6 -delete
echo "Backup verified: $stamp"
