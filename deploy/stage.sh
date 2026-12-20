#!/usr/bin/env bash
# Manual releases stop at a tagged revision. Only main can enable automatic promotion.
set -euo pipefail
[[ ${DEPLOY:-false} == true ]] || exit 0
[[ $PROJECT == questbookirl && $RELEASE =~ ^[a-f0-9-]{36}$ ]]
[[ $MIGRATION_VERSION =~ ^[1-9][0-9]*$ && $RUNTIME_VERSION =~ ^[1-9][0-9]*$ ]]
region=us-central1
action=check
if [[ ${AUTO_PROMOTE:-false} == true ]]; then
  [[ ${SOURCE_BRANCH:-} == main && ${SOURCE_COMMIT:-} =~ ^[0-9a-f]{40}$ ]] || {
    echo 'Automatic promotion requires a main commit.' >&2
    exit 1
  }
  action=auto
  # Use the SDK's bundled interpreter to wait before modifying the shared migration job.
  python_bin=$(gcloud info --format='value(basic.python_location)')
  "$python_bin" deploy/traffic.py wait "$RELEASE"
fi
[[ ${TOTP_VERSION:=1} =~ ^[1-9][0-9]*$ ]]
repo="$region-docker.pkg.dev/$PROJECT/questbook/api"
digest=$(gcloud artifacts docker images describe "$repo:$RELEASE" --project="$PROJECT" --format='value(image_summary.digest)')
[[ $digest =~ ^sha256:[0-9a-f]{64}$ ]]
service=questbook-staging
suffix="r${RELEASE:0:12}"
db="jdbc:postgresql:///questbook?cloudSqlInstance=$PROJECT:$region:questbook-staging&socketFactory=com.google.cloud.sql.postgres.SocketFactory&cloudSqlRefreshStrategy=lazy&sslmode=disable"
common=(--project="$PROJECT" --region="$region" --quiet --image="$repo@$digest" --cpu=1 --memory=512Mi)
# The job runs to completion. A nonzero execution stops this script before service changes.
gcloud run jobs deploy questbook-migrate "${common[@]}" \
  --service-account="qb-migrate@$PROJECT.iam.gserviceaccount.com" \
  --set-env-vars="SPRING_DATASOURCE_URL=$db" --set-secrets="QUESTBOOK_DB_PASSWORD=qb-migrate-pass:$MIGRATION_VERSION" \
  --args=migrate --tasks=1 --max-retries=0 --task-timeout=5m --execute-now --wait

# Cloud Run routes the first revision immediately. Subsequent revisions get only a tagged URL.
existing=$(gcloud run services list --project="$PROJECT" --region="$region" --filter="metadata.name=$service" --format='value(metadata.name)')
traffic=()
if [[ -n $existing ]]; then traffic=(--no-traffic); fi
gcloud run deploy "$service" "${common[@]}" "${traffic[@]}" \
  --revision-suffix="$suffix" --tag="$suffix" --no-invoker-iam-check \
  --service-account="qb-runtime@$PROJECT.iam.gserviceaccount.com" \
  --set-env-vars="SPRING_PROFILES_ACTIVE=staging,SPRING_DATASOURCE_URL=$db,QUESTBOOK_PROJECT_ID=$PROJECT" \
  --set-secrets="QUESTBOOK_DB_PASSWORD=qb-runtime-pass:$RUNTIME_VERSION,QUESTBOOK_TOTP_KEY=qb-totp-key:$TOTP_VERSION,QUESTBOOK_API_KEY=qb-web-key:1" \
  --min-instances=0 --max-instances=2 --concurrency=8 --timeout=30s --port=8080 \
  --startup-probe="httpGet.path=/api/v1/health,httpGet.port=8080,periodSeconds=5,timeoutSeconds=4,failureThreshold=24"
# The slim Cloud SDK image bundles Python outside PATH.
python_bin=${python_bin:-$(gcloud info --format='value(basic.python_location)')}
"$python_bin" deploy/traffic.py "$action" "$service-$suffix"
