#!/usr/bin/env bash
set -euo pipefail

# Creates infra/compose/.env.prod from .env.prod.example, with random database passwords (superuser, app, backup), a
# session-signing key and a retry-fingerprint key (docs: Production). An existing file is kept. Values are never
# printed. Fill in the site, Google and backup settings by hand afterwards.
root="$(cd "$(dirname "$0")/.." && pwd)"
settings="$root/infra/compose/.env.prod"
example="$root/infra/compose/.env.prod.example"

if [[ $# != 1 || "$1" != "--init" ]]; then
    echo "Usage: $0 --init" >&2
    exit 2
fi
if [[ -L "$settings" || ( -e "$settings" && ! -f "$settings" ) ]]; then
    echo "Refusing non-regular credential file: $settings" >&2
    exit 1
fi
if [[ -e "$settings" ]]; then
    echo "Kept the existing infra/compose/.env.prod."
    exit 0
fi

umask 077
tmp="$(mktemp "$root/infra/compose/.env.prod.XXXXXXXX")"
trap 'rm -f "$tmp"' EXIT
admin="$(openssl rand -hex 24)"
db="$(openssl rand -hex 24)"
backup="$(openssl rand -hex 24)"
session="$(openssl rand -base64 32)"
retry="$(openssl rand -base64 32)"
sed -e "s|^PVPICKS_DB_ADMIN_PASSWORD=.*|PVPICKS_DB_ADMIN_PASSWORD=$admin|" \
    -e "s|^PVPICKS_DB_PASSWORD=.*|PVPICKS_DB_PASSWORD=$db|" \
    -e "s|^PVPICKS_BACKUP_DB_PASSWORD=.*|PVPICKS_BACKUP_DB_PASSWORD=$backup|" \
    -e "s|^PVPICKS_SESSION_SECRET=.*|PVPICKS_SESSION_SECRET=$session|" \
    -e "s|^PVPICKS_IDEMPOTENCY_SECRET=.*|PVPICKS_IDEMPOTENCY_SECRET=$retry|" "$example" > "$tmp"
ln "$tmp" "$settings"
rm "$tmp"
trap - EXIT
echo "Created infra/compose/.env.prod (owner-only). Fill in the site, Google and backup settings."
