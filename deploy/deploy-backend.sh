#!/usr/bin/env bash
# Builds the API image with Cloud Build and rolls it out to Cloud Run. The service's settings and secrets are set once
# by deploy/setup.sh; this only ships new code. Run from anywhere: ./deploy/deploy-backend.sh
set -euo pipefail
cd "$(dirname "$0")/.."

PROJECT="${PROJECT:-qualityspend}"
REGION="${REGION:-us-central1}"
SERVICE="${SERVICE:-qualityspend-api}"

if [[ -n "$(git status --porcelain -- backend shared gradle)" ]]; then
  echo "backend/, shared/ or gradle/ has uncommitted changes; commit first so the image matches a commit." >&2
  exit 1
fi
IMAGE="$REGION-docker.pkg.dev/$PROJECT/qualityspend/api:$(git rev-parse --short HEAD)"

./gradlew -q :backend:installDist

context="$(mktemp -d)"
trap 'rm -rf "$context"' EXIT
cp -R backend/build/install/backend "$context/backend"
cp deploy/backend/Dockerfile "$context/"

gcloud builds submit "$context" --project "$PROJECT" --region "$REGION" --tag "$IMAGE"
gcloud run deploy "$SERVICE" --project "$PROJECT" --region "$REGION" --image "$IMAGE"
echo "Deployed $IMAGE"
