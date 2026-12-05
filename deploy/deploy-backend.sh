#!/usr/bin/env bash
# Builds the API image with Cloud Build and rolls it out to Cloud Run. The service's settings and secrets are set once
# by deploy/setup.sh; this only ships new code. Run from anywhere: ./deploy/deploy-backend.sh
# --build-only: build and push the image, print its name on stdout, deploy nothing (setup.sh's first rollout).
set -euo pipefail
BUILD_ONLY=false
[[ "${1:-}" == "--build-only" ]] && BUILD_ONLY=true
cd "$(dirname "$0")/.."

PROJECT="${PROJECT:-qualityspend}"
REGION="${REGION:-us-central1}"
SERVICE="${SERVICE:-qualityspend-api}"

if [[ -n "$(git status --porcelain -- backend shared gradle)" ]]; then
  echo "backend/, shared/ or gradle/ has uncommitted changes; commit first so the image matches a commit." >&2
  exit 1
fi
IMAGE="$REGION-docker.pkg.dev/$PROJECT/qualityspend/api:$(git rev-parse --short HEAD)"
if ! $BUILD_ONLY && ! gcloud run services describe "$SERVICE" --project "$PROJECT" --region "$REGION" >/dev/null 2>&1; then
  echo "$SERVICE doesn't exist yet: run ./deploy/setup.sh first (it sets the service's settings and secrets)." >&2
  exit 1
fi

./gradlew -q :backend:installDist >&2

context="$(mktemp -d)"
trap 'rm -rf "$context"' EXIT
cp -R backend/build/install/backend "$context/backend"
cp deploy/backend/Dockerfile "$context/"

gcloud builds submit "$context" --project "$PROJECT" --region "$REGION" --tag "$IMAGE" >&2
if $BUILD_ONLY; then
  echo "$IMAGE"
  exit 0
fi
gcloud run deploy "$SERVICE" --project "$PROJECT" --region "$REGION" --image "$IMAGE"
echo "Deployed $IMAGE"
