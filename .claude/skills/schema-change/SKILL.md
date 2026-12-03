---
name: schema-change
description: Pre-MVP database schema change flow for P2Picks — edit V1__baseline.sql in place, keep the API spec in step, dump LAN data, wipe dev/LAN databases, re-run tests. Use whenever a table, column, constraint, index or enum-like CHECK changes.
---

# Changing the database schema (pre-MVP)

Until the MVP ships there is exactly one Flyway migration:
`backend/app/src/main/resources/db/migration/V1__baseline.sql`. **Edit it in
place. Never add V2+.** Old data is disposable, so don't write backfill or
compatibility code. Flyway rejects a changed V1 on an existing database, so
every V1 edit needs a wipe.

## 1. Change

- Edit `V1__baseline.sql`. Keep its existing style: explicit named
  `CONSTRAINT …_check` clauses, and indexes next to their table's section.
- Update the JPA/JDBC code that reads or writes the changed columns.
- If an API shape changed, update `backend/api/openapi.yaml` (and
  `realtime.schema.json` for event payloads), then the client types in the
  owning feature's `types.ts` / `api.ts`.
- Update docs that describe the data (`docs/site/domain.md`,
  `reference/domain-rules.md`).

## 2. Keep LAN data if it's worth it

Ask the owner before wiping LAN. If they want a copy, dump it first:

```sh
docker compose -f infra/compose/docker-compose.lan.yml --env-file infra/compose/.env.lan \
  exec -T postgres pg_dump -U p2picks p2picks > recordings/lan/$(date +%F)-lan-before-<reason>.sql
```

The existing dumps in `recordings/lan/` follow that naming.

## 3. Wipe and restart

- Dev: `docker compose down -v && docker compose up -d --build`. The demo
  world reseeds on startup. The Dev page's Reset is not enough, because it
  keeps the database.
- LAN (only with the owner's OK, never during a party):
  `docker compose -f infra/compose/docker-compose.lan.yml --env-file infra/compose/.env.lan down -v`

## 4. Verify

Run the full backend suite with the `backend-tests` skill. The integration tests
start a fresh Postgres from V1, so they catch SQL errors. Then run the client
checks if API types changed.
