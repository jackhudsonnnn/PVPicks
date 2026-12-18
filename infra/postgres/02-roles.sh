#!/bin/sh
# The app's and the backup job's own roles (docs: Production, "Database roles"). Runs once, when the database volume is
# first created, as the superuser, whose password nothing else uses. Neither role is a superuser, so a SQL injection
# can't run programs on the database server or touch other databases.
#   p2picks         owns the p2picks database and its schema (Flyway migrates as it); no CREATEDB, no CREATEROLE.
#   p2picks_backup  reads every table (pg_read_all_data) and may create databases, for the nightly restore check.
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -v app_password="$PVPICKS_DB_PASSWORD" -v backup_password="$PVPICKS_BACKUP_DB_PASSWORD" <<'SQL'
CREATE ROLE p2picks LOGIN PASSWORD :'app_password';
CREATE ROLE p2picks_backup LOGIN CREATEDB PASSWORD :'backup_password' IN ROLE pg_read_all_data;
CREATE DATABASE p2picks OWNER p2picks;
REVOKE ALL ON DATABASE p2picks FROM PUBLIC;
GRANT CONNECT ON DATABASE p2picks TO p2picks, p2picks_backup;
SQL
