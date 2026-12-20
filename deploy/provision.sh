#!/usr/bin/env bash
# One-time bootstrap for a NEW staging project. Run from Cloud Shell only after cost review.
set -euo pipefail
[[ ${1:-} == --create-billable-staging ]] || { echo 'No changes. Read deploy/README.md first.'; exit 2; }
project=questbookirl
region=us-central1
gc() { gcloud --project="$project" "$@"; }
[[ $(gc billing projects describe "$project" --format='value(billingEnabled)') == True ]]
gc services enable cloudbuild.googleapis.com run.googleapis.com sqladmin.googleapis.com \
  artifactregistry.googleapis.com secretmanager.googleapis.com iam.googleapis.com logging.googleapis.com \
  identitytoolkit.googleapis.com securetoken.googleapis.com apikeys.googleapis.com
gc artifacts repositories create questbook --location="$region" --repository-format=docker --immutable-tags
builder=qb-builder@$project.iam.gserviceaccount.com
gc iam service-accounts create qb-builder
for name in runtime migrate; do
  gc iam service-accounts create "qb-$name"
  gc secrets create "qb-$name-pass" --replication-policy=automatic
done
# Only the API needs to decrypt authenticator seeds. Never regenerate the key on a routine deploy.
gc secrets create qb-totp-key --replication-policy=automatic
openssl rand -base64 32 | tr -d '\r\n' | gc secrets versions add qb-totp-key --data-file=-
gc secrets create qb-web-key --replication-policy=automatic
# New service accounts can take time to propagate before IAM bindings succeed.
sleep 60
grant() {
  gc projects add-iam-policy-binding "$project" --member="serviceAccount:$1" --role="roles/$2" --condition=None --quiet >/dev/null
}
grant "$builder" logging.logWriter
gc iam roles create qbReleaseQueue --title="QuestBook release queue" --permissions=cloudbuild.builds.list --stage=GA
gc projects add-iam-policy-binding "$project" --member="serviceAccount:$builder" \
  --role="projects/$project/roles/qbReleaseQueue" --condition=None --quiet >/dev/null
for secret in qb-totp-key qb-web-key; do
  gc secrets add-iam-policy-binding "$secret" --member="serviceAccount:qb-runtime@$project.iam.gserviceaccount.com" --role=roles/secretmanager.secretAccessor
done
grant "$builder" run.admin
gc artifacts repositories add-iam-policy-binding questbook --location="$region" \
  --member="serviceAccount:$builder" --role=roles/artifactregistry.writer
bucket="gs://questbookirl-stage-src-$(gc projects describe "$project" --format='value(projectNumber)')"
gc storage buckets create "$bucket" --location="$region" --uniform-bucket-level-access --public-access-prevention
gc storage buckets add-iam-policy-binding "$bucket" --member="serviceAccount:$builder" --role=roles/storage.objectViewer
for name in runtime migrate; do
  sa="qb-$name@$project.iam.gserviceaccount.com"
  grant "$sa" cloudsql.client
  gc secrets add-iam-policy-binding "qb-$name-pass" --member="serviceAccount:$sa" --role=roles/secretmanager.secretAccessor
  gc iam service-accounts add-iam-policy-binding "$sa" --member="serviceAccount:$builder" --role=roles/iam.serviceAccountUser
done
gc sql instances create questbook-staging --database-version=POSTGRES_16 --edition=ENTERPRISE \
  --tier=db-f1-micro --region="$region" --availability-type=zonal --storage-size=10GB \
  --storage-type=SSD --storage-auto-increase --storage-auto-increase-limit=20 --assign-ip --connector-enforcement=REQUIRED \
  --backup-start-time=04:00 --retained-backups-count=7 --enable-point-in-time-recovery \
  --retained-transaction-log-days=7 --deletion-protection
gc sql databases create questbook --instance=questbook-staging
echo "Source bucket: $bucket. Complete the role setup in deploy/README.md before the first release."
