# QuestBook staging

The deployment target is `questbookirl` in `us-central1`. These instructions create billable resources. Use [the offline checks](../docs/development.md#test-the-staging-image-locally) to test changes first. The deployment bundles the desktop API and browser authentication portal in one Spring Boot image. Desktop packaging, guest books and the local page sandbox stay separate.

## Automatic releases from main

The [questbook-deploy-main trigger](https://console.cloud.google.com/cloud-build/triggers;region=us-central1?project=questbookirl) watches pushes to `^main$` in `HenryWu7175/questbookIRL`. Merge a pull request after its GitHub Verify checks pass. A matching push starts Cloud Build independently of the GitHub Actions run on the merge commit.

Changes under `backend/` or `shared/`, the root or desktop POM, `Dockerfile`, `.dockerignore`, `cloudbuild.yaml`, `deploy/check-image.sh`, `deploy/stage.sh` or `deploy/traffic.py` qualify. Markdown is ignored. Desktop source and documentation changes alone skip the cloud release. The desktop POM is a build input for the Maven reactor.

After deployment, verify the account portal and desktop sign-in. The retired `/share.html`, `/share.js` and `/share.css` routes must not serve content. Test links by pasting them into **Cloud pages → Open link** in the desktop app.

The trigger uses `cloudbuild.yaml` with `_DEPLOY=true`, `_AUTO_PROMOTE=true` and the existing `qb-builder` identity. It waits up to ten minutes for earlier staging builds before changing the migration job. Compilation, container checks and migration must succeed before Cloud Run stages the candidate. The candidate must be the latest ready revision, and the service must have a single traffic target. The release checks database health, rejection of unauthorized requests, portal configuration and static assets before and after switching traffic. A failed post-switch check routes traffic back and rechecks the previous service. This does not reverse database changes.

Check the [regional build history](https://console.cloud.google.com/cloud-build/builds;region=us-central1?project=questbookirl) for the merge commit and the serving revision. The automated checks never sign in as a user. For a browser sign-in check, use the manual promotion procedure below. Avoid concurrent manual deployments. Disable this trigger before emergency fixes that must stay off staging.

## Staging verification on December 18, 2026

The [desktop launch instructions](../run.md) connect to the [live staging API](https://questbook-staging-492848782511.us-central1.run.app/api/v1/health). Use the release commands below for updates. Skip one-time provisioning for this project.

- [Cloud Build c9ae5c91](https://console.cloud.google.com/cloud-build/builds;region=us-central1/c9ae5c91-2308-480a-80bb-572d021e2360?project=questbookirl) passed all four steps. The migration job validated five migrations. The runtime and migrator connected with separate schema permissions. PostgreSQL reported 25 maximum connections.
- A disposable, preverified email identity enrolled in TOTP. A fresh Chrome login reopened a private page. Anonymous requests, invalid tokens and revoked sessions were denied. Repeating the upload kept one page. Both test accounts were deleted. Email delivery and a physical phone scan remain manual checks.
- Traffic switched to `questbook-staging-rc9ae5c91-230`, back to `questbook-staging-r7f4edb14-25d`, then to the new revision again. Each switch preserved authenticated access to the page. Both revisions ran the same application code, so this exercised routing and persistence across revisions with compatible schemas.
- Automatic and on-demand backups succeeded. Cloud SQL recovered the isolated copy to 07:05:18 UTC in about 19 minutes from the start of the restore operation. The five migrations, runtime grants, account ID, page ID, revision and row counts matched the snapshot. No test data was missing at the selected recovery point. The previous image passed its database health probe against that copy. The live database was never replaced.

## Capacity and cost review

- Check [Cloud SQL pricing](https://cloud.google.com/sql/pricing) and the [pricing calculator](https://cloud.google.com/products/calculator) before enabling billing. Set a project budget and alerts. Alerts do not cap charges.
- The proposed PostgreSQL 16 Enterprise instance uses one zonal shared-core `db-f1-micro`, 10 GB SSD, auto-growth limited to 20 GB, seven automatic backups and seven days of point-in-time recovery logs. It runs continuously even if Cloud Run scales to zero. Shared CPU has no Cloud SQL SLA. Revisit capacity, HA, backup retention and deletion protection before production.
- Include backups, restores, logs, network, build time, source archives, registry storage, secret versions, Identity Platform and Cloud Run usage. Plan cleanup of old artifacts and source archives while retaining recent rollback images.
- Each API revision scales from zero to two instances with eight simultaneous requests and three database connections each. Two overlapping revisions and one migration job can use 15 connections. Allow extra headroom for temporary scaling and administration. Check `SHOW max_connections` and monitor connection count before increasing limits.

## One-time setup for a new staging project

Use Bash in Cloud Shell with a reviewed checkout at the repository root. Ensure the active account administers the intended project. Complete the [Identity Platform setup](../docs/development.md#optional-account-setup) for a dedicated verified test account. Enable only email/password. QuestBook verifies Google Authenticator codes after the first factor. Only release administrators should control the builder, build definitions, uploaded source and release permissions. The builder has Cloud Run administration within this dedicated project and can deploy code as either service identity.

After approval for paid resources, run `bash deploy/provision.sh --create-billable-staging`. Review any partial creation before retrying individual failed commands. The script creates the registry with immutable tags, a private source bucket, build and service identities, database password secrets, a generated TOTP encryption key and an empty web key secret and a connector-only Cloud SQL database. It leaves existing project billing and Identity Platform settings alone.

Before deploying, add the Firebase web API key to the runtime-only secret and protect the TOTP encryption key separately from database backups. Losing `qb-totp-key` prevents existing users from signing in. Rotation requires re-encryption of enrolled seeds.

```bash
read -rsp "Firebase web API key: " webkey
printf '%s' "$webkey" | gcloud secrets versions add qb-web-key --project=questbookirl --data-file=-
unset webkey
```

Set a strong administrator password for the newly provisioned instance and start the [Cloud SQL Auth Proxy](https://cloud.google.com/sql/docs/postgres/connect-auth-proxy). Keep the proxy in its own terminal.

```bash
gcloud sql users set-password postgres --instance=questbook-staging --project=questbookirl --prompt-for-password
cloud-sql-proxy --address 127.0.0.1 --port 55433 questbookirl:us-central1:questbook-staging
```

In another terminal, connect using `psql -h 127.0.0.1 -p 55433 -U postgres -d questbook`. Create ordinary database roles directly in PostgreSQL to avoid the [default Cloud SQL administrative role](https://cloud.google.com/sql/docs/postgres/create-manage-users). Use distinct generated passwords from a password manager when prompted.

```sql
CREATE ROLE questbook_runtime LOGIN;
CREATE ROLE questbook_migrator LOGIN;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO questbook_runtime, questbook_migrator;
GRANT CREATE ON SCHEMA public TO questbook_migrator;
\password questbook_runtime
\password questbook_migrator
\q
```

Stop the proxy. Save the matching passwords as version 1 of the two secrets using Bash with tracing disabled. The API reads its own database password, web key and TOTP encryption key. It gets account and session table access plus the health query. Only the job owns the migrated tables. The Java connector uses the service identity and an encrypted connection. PostgreSQL driver-level SSL is disabled inside this connector tunnel.

```bash
set +x
for name in runtime migrate; do
  read -rsp "Password for qb-$name-pass: " password
  echo
  printf '%s' "$password" | gcloud secrets versions add "qb-$name-pass" --project=questbookirl --data-file=-
  unset password
done
```

For rotation, coordinate database password changes with pinned secret versions. Keep the previous revision's credentials usable for rollback, using a replacement role if necessary. A previous secret version alone cannot restore a changed database password.

## Release and verification

Serialize releases. Review `gcloud meta list-files-for-upload` and the current revision before submitting. Confirm that no private files are present. The submitter needs authorized access to submit builds, upload to the source bucket and act as the builder. Cloud Build runs backend and shared unit tests, builds a non-root image and exercises migration, privileges, backup restore and HTTP checks using disposable containers. The separate GitHub workflow runs the full Testcontainers suite with signed fixture tokens.

Before submitting, verify that both database roles can connect through the connector, only the migrator can create tables, and the pinned secret versions are enabled. In this project the TOTP key uses version 2. Version 1 contained a trailing carriage return and is disabled. For a fresh environment, set `_TOTP_VERSION` to its validated version. Never print the key or change the underlying bytes during deployment.

```bash
project=questbookirl
number=$(gcloud projects describe "$project" --format='value(projectNumber)')
gcloud builds submit . --project="$project" --region=us-central1 --config=cloudbuild.yaml \
  --service-account="projects/$project/serviceAccounts/qb-builder@$project.iam.gserviceaccount.com" \
  --gcs-source-staging-dir="gs://questbookirl-stage-src-$number/source" \
  --substitutions=_DEPLOY=true,_RUNTIME_VERSION=1,_MIGRATION_VERSION=1,_TOTP_VERSION=2
```

Omit the substitutions for a build-only cloud test, which still incurs cloud usage. With deployment enabled, Cloud Build publishes a unique build tag, resolves the digest, then runs the migration job synchronously. On job failure inspect the job logs, correct the cause and submit a fresh build. Database changes must remain compatible with the previous revision.

The first revision receives the default URL immediately. Later builds use a tagged URL with no default traffic until promotion. The service accepts public HTTP requests over HTTPS so the portal can verify Identity Platform tokens and issue QuestBook sessions after TOTP. Health is public. Unauthenticated account requests and sandbox page routes must fail. Never set the local profile on Cloud Run.

Use the revision printed by the build. Run promotion from a machine with a browser. Complete portal login with a verified test account and a fresh Google Authenticator code. The release tool signs out its temporary session afterward. The script checks anonymous access, invalid tokens and the authenticated account UUID. It checks the main URL again after switching traffic and attempts to restore the previous target on failure.

```bash
python3 deploy/traffic.py promote questbook-staging-rXXXXXXXX-XXX
```

## Recovery rehearsal

1. Before a risky update, record the current revision, image digest, secret versions and database recovery time. Create an on-demand backup and confirm it completed. Keep at least one healthy tagged revision.
2. For an application rollback, use `python3 deploy/traffic.py rollback PREVIOUS_REVISION`. This checks the tagged endpoint and routes traffic back. Verify the signed-in account again with the promotion check. If a first deployment fails, there is no previous revision. Restrict public access until fixed.
3. Rehearse [Cloud SQL restore](https://cloud.google.com/sql/docs/postgres/backup-recovery/restoring) or [point-in-time recovery](https://cloud.google.com/sql/docs/postgres/backup-recovery/pitr) on a **separate** isolated instance. Verify Flyway history, grants, known account IDs and row counts. Check the previous image against that copy and record elapsed recovery time and data loss. Remove the temporary instance after review.
4. Traffic rollback does not undo SQL. During an actual database incident, halt writes, preserve a backup of the current state, reconcile later writes, and review the target connection and secrets before cutover. Do not promote to production until these cloud rehearsals and authenticated staging checks pass.
