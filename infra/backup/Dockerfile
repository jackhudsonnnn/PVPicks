# The nightly backup job (docs: Production, "Backups"): pg_dump, a restore check, and the upload to the Lightsail
# bucket (S3-compatible, through the AWS CLI). Same PostgreSQL major version as the database, so pg_dump matches it.
FROM postgres:16-alpine
RUN apk add --no-cache aws-cli tzdata
COPY backup.sh /usr/local/bin/backup.sh
RUN chmod 755 /usr/local/bin/backup.sh && mkdir -p /backups && chown postgres:postgres /backups
USER postgres
ENTRYPOINT ["/usr/local/bin/backup.sh"]
