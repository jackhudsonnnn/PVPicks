#!/bin/sh
# Nightly database backups (docs: Production, "Backups"). Each run:
#   1. pg_dump in PostgreSQL's compressed custom format;
#   2. a restore check: the dump is restored into a scratch database and its accounts counted, so a dump that can't
#      be restored fails loudly tonight instead of on the day it's needed;
#   3. when a bucket is set: encryption to PVPICKS_BACKUP_AGE_RECIPIENT (an age public key; the private key stays
#      offline with the owner, so the bucket and its key alone reveal nothing), the upload, and pruning past
#      PVPICKS_BACKUP_KEEP_DAYS;
#   4. the last 3 dumps stay on the server too, for a quick restore.
# A run that succeeds touches /backups/last-ok; the container's health check goes unhealthy when that is over a day
# and a bit old. `backup.sh now` runs once and exits (for a manual backup before a risky change).
set -eu

: "${PGHOST:=postgres}" "${PGUSER:=p2picks_backup}" "${PGDATABASE:=p2picks}"
export PGHOST PGUSER PGDATABASE PGPASSWORD
hour="${PVPICKS_BACKUP_HOUR_UTC:-9}"
keep_days="${PVPICKS_BACKUP_KEEP_DAYS:-30}"
bucket="${PVPICKS_BACKUP_BUCKET:-}"
recipient="${PVPICKS_BACKUP_AGE_RECIPIENT:-}"
dir=/backups

log() { echo "$(date -u +%FT%TZ) backup: $*"; }

# Dumps hold every player's email: never upload one in the clear.
if [ -n "$bucket" ] && [ -z "$recipient" ]; then
    log "FAILED: PVPICKS_BACKUP_BUCKET is set without PVPICKS_BACKUP_AGE_RECIPIENT; refusing to upload unencrypted dumps"
    exit 1
fi

run() {
    stamp="$(date -u +%Y-%m-%dT%H%MZ)"
    file="$dir/p2picks-$stamp.dump"
    log "dumping to $file"
    pg_dump --format=custom --compress=6 --file="$file.part"
    mv "$file.part" "$file"

    check=p2picks_restore_check
    dropdb --if-exists "$check"
    createdb "$check"
    if ! pg_restore --no-owner --exit-on-error --dbname="$check" "$file"; then
        dropdb --if-exists "$check"
        log "FAILED: $file doesn't restore"
        return 1
    fi
    accounts="$(psql -d "$check" -tAc "SELECT count(*) FROM users")"
    dropdb "$check"
    log "restore check passed: $accounts accounts, $(du -h "$file" | cut -f1)"

    if [ -n "$bucket" ]; then
        age --encrypt --recipient "$recipient" --output "$file.age" "$file"
        aws s3 cp --only-show-errors "$file.age" "s3://$bucket/daily/$(basename "$file").age"
        rm -f "$file.age"
        cutoff="$(date -u -d "@$(( $(date -u +%s) - keep_days * 86400 ))" +%Y-%m-%d)"
        aws s3 ls "s3://$bucket/daily/" | awk '{print $4}' | while read -r name; do
            day="$(echo "$name" | sed -n 's/^p2picks-\([0-9-]\{10\}\)T.*/\1/p')"
            if [ -n "$day" ] && [ "$day" \< "$cutoff" ]; then
                aws s3 rm --only-show-errors "s3://$bucket/daily/$name"
                log "pruned $name"
            fi
        done
        log "uploaded to s3://$bucket/daily/"
    else
        log "no PVPICKS_BACKUP_BUCKET: this dump stays on the server only"
    fi

    ls -1t "$dir"/p2picks-*.dump | tail -n +4 | xargs -r rm -f
    touch "$dir/last-ok"
}

if [ "${1:-}" = "now" ]; then
    run
    exit
fi

touch "$dir/started"
# A fresh server backs up within the hour instead of waiting for the night.
if [ ! -e "$dir/last-ok" ] || [ -n "$(find "$dir/last-ok" -mmin +1500)" ]; then
    sleep 60
    run || log "will retry at the next scheduled run"
fi
while true; do
    now="$(date -u +%s)"
    next="$(date -u -d "$(date -u +%Y-%m-%d) $(printf %02d "$hour"):00:00" +%s)"
    [ "$next" -le "$now" ] && next=$(( next + 86400 ))
    log "next backup at $(date -u -d "@$next" +%FT%TZ)"
    sleep $(( next - now ))
    run || log "will retry at the next scheduled run"
done
