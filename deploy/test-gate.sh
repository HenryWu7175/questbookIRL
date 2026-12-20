#!/usr/bin/env bash
# Replace the CLI entirely. A failed migration must propagate the job's status.
set -eu
export DEPLOY=true PROJECT=questbookirl RELEASE=aaaaaaaa-0000-4000-8000-000000000000
export RUNTIME_VERSION=1 MIGRATION_VERSION=1
gcloud() {
  case "$1 $2 $3" in
    'artifacts docker images') printf 'sha256:%064d\n' 0 ;;
    'run jobs deploy') [[ " $* " == *' --execute-now --wait '* ]] || exit 11; return 42 ;;
    *) echo "Unexpected command after migration failure" >&2; exit 10 ;;
  esac
}
export -f gcloud
status=0
bash deploy/stage.sh || status=$?
[[ $status == 42 ]]
echo 'Migration failure stopped deployment.'

# Reject incomplete trigger metadata before resolving the image or touching the job.
export AUTO_PROMOTE=true SOURCE_COMMIT=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
for branch in feature/main main-backup ''; do
  status=0
  SOURCE_BRANCH="$branch" bash deploy/stage.sh || status=$?
  [[ $status == 1 ]]
done
echo 'Only main can request automatic promotion.'
