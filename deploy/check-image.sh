#!/bin/sh
# Run the release image in an isolated network with no published ports or host volumes.
set -eu
export MSYS_NO_PATHCONV=1
image=${1:?usage: sh deploy/check-image.sh IMAGE}
net="qb-$(date +%s)-$$"
db="$net-db"
api="$net-api"
docker network create "$net" >/dev/null
cleanup() {
  docker rm -fv "$api" "$db" >/dev/null 2>&1 || true
  docker network rm "$net" >/dev/null
}
trap cleanup EXIT
docker run -d --name "$db" --network "$net" --network-alias db \
  -e POSTGRES_PASSWORD=fixture -e POSTGRES_DB=questbook \
  postgres:16-alpine@sha256:32d89e53fae4fdd5b1dfc4d5b3bab30ddc63bc11828467ac89f80e4fcb9ae585 >/dev/null
for i in $(seq 1 60); do
  docker exec "$db" pg_isready -h 127.0.0.1 -U postgres -q && break
  sleep 1
done
sql() { docker exec -i "$db" psql -X -v ON_ERROR_STOP=1 -U postgres -d "$@"; }
sql questbook <<'SQL'
CREATE ROLE questbook_runtime LOGIN PASSWORD 'runtime';
CREATE ROLE questbook_migrator LOGIN PASSWORD 'migrator';
GRANT CREATE ON SCHEMA public TO questbook_migrator;
CREATE DATABASE recovered;
CREATE DATABASE broken;
SQL
sql broken -c 'CREATE TABLE incompatible(id integer)'
migrate() {
  docker run --rm --network "$net" -e SPRING_DATASOURCE_URL="jdbc:postgresql://db:5432/$1" \
    -e QUESTBOOK_DB_PASSWORD=migrator "$image" migrate
}
# A successful job on an incompatible, unmanaged schema would bypass the rollout gate.
if migrate broken > /dev/null 2>&1; then echo 'Unsafe migration succeeded' >&2; exit 1; fi
migrate questbook
migrate questbook
sql questbook <<'SQL'
SET ROLE questbook_runtime;
INSERT INTO accounts(id,issuer,subject) VALUES(gen_random_uuid(),'fixture','user');
SELECT revision FROM pages LIMIT 0;
INSERT INTO owned_pages(owner_id,page_id,revision,graph,entity_revisions)
SELECT id,id,1,jsonb_build_object('id',id,'name','fixture','quests','[]'::jsonb),'{}' FROM accounts;
UPDATE owned_pages SET revision = revision + 1;
BEGIN;
INSERT INTO page_comments(id,owner_id,page_id,author_id,body)
SELECT gen_random_uuid(),owner_id,page_id,owner_id,'Test comment' FROM owned_pages;
INSERT INTO comment_reads(account_id,comment_id) SELECT author_id,id FROM page_comments;
SELECT unread_comments(owner_id,page_id,owner_id) FROM owned_pages;
DELETE FROM page_comments;
INSERT INTO page_operations(owner_id,page_id,revision,operation_id,actor_id,request_digest,action,inverse)
SELECT owner_id,page_id,revision,gen_random_uuid(),owner_id,'test','EDIT','{}' FROM owned_pages;
UPDATE page_operations SET inverse=NULL WHERE revision=2;
SELECT * FROM page_operations LIMIT 0;
INSERT INTO quest_completions(owner_id,page_id,quest_id,actor_id)
SELECT owner_id,page_id,page_id,owner_id FROM owned_pages;
INSERT INTO page_activity(event_id,owner_id,page_id,revision,actor_id,action,quest_id,target_id,xp)
SELECT gen_random_uuid(),owner_id,page_id,revision,owner_id,'CLAIM',page_id,gen_random_uuid(),5 FROM owned_pages;
UPDATE accounts SET cloud_xp=cloud_xp+5;
SELECT * FROM page_activity LIMIT 0;
DELETE FROM quest_completions;
INSERT INTO page_links(owner_id,page_id,digest,role,expires_at)
SELECT owner_id,page_id,'fixture','VIEWER',now()+interval '1 day' FROM owned_pages;
INSERT INTO page_invites(id,owner_id,page_id,email,role)
SELECT gen_random_uuid(),owner_id,page_id,'test@example.org','EDITOR' FROM owned_pages;
DELETE FROM page_links;
DELETE FROM page_invites;
INSERT INTO accounts(id,issuer,subject) VALUES(gen_random_uuid(),'fixture','editor');
INSERT INTO page_library(account_id,owner_id,page_id,member_role)
SELECT a.id,p.owner_id,p.page_id,'EDITOR' FROM accounts a CROSS JOIN owned_pages p WHERE a.subject='editor';
UPDATE owned_pages SET owner_id=(SELECT id FROM accounts WHERE subject='editor');
UPDATE page_library SET member_role='VIEWER' WHERE account_id<>owner_id;
DELETE FROM page_library WHERE account_id<>owner_id;
DO $$
BEGIN
  IF (SELECT count(*) FROM page_access WHERE role='OWNER')<>1 OR
     (SELECT revision FROM owned_pages)<>4 THEN RAISE EXCEPTION 'Page permission check failed'; END IF;
END $$;
DELETE FROM owned_pages;
ROLLBACK;
SQL
for denied in 'CREATE TABLE unwanted(id integer)' 'DELETE FROM pages' 'SELECT * FROM quests' 'DROP TABLE accounts' 'UPDATE page_comments SET body=body' 'DELETE FROM comment_reads' 'DELETE FROM page_operations' 'UPDATE page_operations SET revision=3'; do
  if sql questbook -c "SET ROLE questbook_runtime; $denied" >/dev/null 2>&1; then
    echo "Unexpected runtime privilege: $denied" >&2; exit 1
  fi
done
# Restore to a different database. Keep the source untouched and check a known record.
docker exec "$db" pg_dump -U postgres -Fc -f /tmp/check.dump questbook
docker exec "$db" pg_restore -U postgres -d recovered -e /tmp/check.dump
[ "$(sql recovered -Atc "SELECT count(*) FROM accounts WHERE subject='user'")" = 1 ]
[ "$(sql recovered -Atc "SELECT revision FROM owned_pages WHERE graph->>'name'='fixture'")" = 2 ]
docker run -d --name "$api" --network "$net" -e SPRING_PROFILES_ACTIVE=staging -e PORT=8093 \
  -e SPRING_DATASOURCE_URL=jdbc:postgresql://db:5432/recovered -e QUESTBOOK_DB_PASSWORD=runtime \
  -e QUESTBOOK_PROJECT_ID=fixture-project "$image" >/dev/null
base=http://127.0.0.1:8093/api/v1
for i in $(seq 1 90); do
  if docker exec "$api" curl -fs "$base/health" | grep -q '"UP"'; then break; fi
  if [ "$i" = 90 ] || [ "$(docker inspect -f '{{.State.Running}}' "$api")" != true ]; then
    docker logs "$api"; exit 1
  fi
  sleep 1
done
status() { docker exec "$api" curl -s -o /dev/null -w '%{http_code}' "$@"; }
[ "$(status "$base/me")" = 401 ]
[ "$(status "$base/me" -H 'Authorization: Bearer invalid')" = 401 ]
[ "$(status "$base/pages")" = 401 ]
[ "$(status "$base/me/pages")" = 401 ]
[ "$(status "$base/shared" -X POST)" = 401 ]
[ "$(status "http://127.0.0.1:8093/account/index.html")" = 200 ]
for asset in share.html share.js share.css; do
  [ "$(status "http://127.0.0.1:8093/$asset")" = 401 ]
done
[ "$(status "http://127.0.0.1:8093/account/portal.js")" = 200 ]
for asset in index.html portal.js; do
  content=$(docker exec "$api" curl -fs "http://127.0.0.1:8093/account/$asset")
  if printf '%s' "$content" | grep -Eiq 'preview|simulated|reader@example|0[12] / 02|Continue with Google|signInWithPopup|GoogleAuthProvider'; then
    echo "Unexpected preview or provider content in $asset" >&2
    exit 1
  fi
done
echo 'Release checks passed: migration failure, retry, privileges, restore, health and access control.'
