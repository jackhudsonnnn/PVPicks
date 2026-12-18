-- Query statistics for slow-query checks (docs: Production). Runs once, when the database volume is first created; the
-- server loads the module through shared_preload_libraries (docker-compose.prod.yml). It lives in the postgres
-- database, so the app's dumps hold no extension only a superuser can restore; the view still covers every database.
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;
