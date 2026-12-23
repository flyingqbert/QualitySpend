#!/usr/bin/env bash
# D2 (deploy/PLAN.md): creates or updates every Google Cloud piece the API needs, then rolls out the first image.
# Safe to run again: whatever exists is left alone or brought back to these settings. It never prints secret values.
#
#   ./deploy/setup.sh                 # asks before changing anything
#   ALLOWED_EMAILS="a@x.com,b@y.com" ./deploy/setup.sh   # who may sign up (default: your gcloud account)
#
# Secrets come from the repo's .env, read only the first time each secret is created:
#   PLAID_CLIENT_ID, PLAID_SECRET (PLAID_ENV must be production then), TOKEN_ENCRYPTION_KEY (the same key that encrypted
#   the Plaid tokens in qualityspend_prod, so they still decrypt after D4). The database password is generated here and
#   lives only in Secret Manager.
set -euo pipefail
cd "$(dirname "$0")/.."

PROJECT="${PROJECT:-qualityspend}"
REGION="${REGION:-us-central1}"
SERVICE="${SERVICE:-qualityspend-api}"
SQL_INSTANCE="${SQL_INSTANCE:-qualityspend-db}"
DB_NAME="qualityspend"
DB_USER="qualityspend"
REPO="qualityspend"
QUEUE="plaid-sync"
SCHEDULER_JOB="savings-run"
TICK_JOB="notifications-tick"
RETIREMENT_JOB="retirement-refresh"
SITE="${SITE:-https://qualityspend.web.app}"
API_SA="qs-api@$PROJECT.iam.gserviceaccount.com"
TASKS_SA="qs-tasks@$PROJECT.iam.gserviceaccount.com"
ENV_FILE="${ENV_FILE:-.env}"

g() { gcloud --project "$PROJECT" --quiet "$@"; }
step() { printf '\n== %s\n' "$*"; }
exists() { "$@" >/dev/null 2>&1; }

# A value from .env, without echoing it. Quotes around the value are dropped.
env_value() {
  local v
  v="$(grep -E "^$1=" "$ENV_FILE" | tail -1 | cut -d= -f2-)" || true
  v="${v%\"}"; v="${v#\"}"; v="${v%\'}"; v="${v#\'}"
  printf '%s' "$v"
}

PROJECT_NUMBER="$(g projects describe "$PROJECT" --format='value(projectNumber)')"
# Cloud Run's deterministic URL: known before the service exists, so INTERNAL_BASE_URL and the OIDC audience are too.
SERVICE_URL="https://$SERVICE-$PROJECT_NUMBER.$REGION.run.app"
ALLOWED_EMAILS="${ALLOWED_EMAILS:-$(gcloud config get-value account 2>/dev/null)}"
[[ -n "$ALLOWED_EMAILS" ]] || { echo "Set ALLOWED_EMAILS (comma-separated)." >&2; exit 1; }
[[ "$(g billing projects describe "$PROJECT" --format='value(billingEnabled)')" == "True" ]] \
  || { echo "Billing is off for $PROJECT (D0)." >&2; exit 1; }

cat <<EOF
Project $PROJECT ($PROJECT_NUMBER), region $REGION
  Cloud Run      $SERVICE  →  $SERVICE_URL
  Cloud SQL      $SQL_INSTANCE (Postgres 16, db-f1-micro, 10 GB SSD, daily backups x7, deletion protection)  ~\$11-13/month
  Tasks queue    $QUEUE;  Scheduler jobs $SCHEDULER_JOB (hourly), $TICK_JOB (every 5 minutes), $RETIREMENT_JOB (daily 06:00)
  Push           PUSH_SENDER=fcm (sent through FCM; switched on Dec 23, 2026)
  Sign-up        invite-only: $(tr ',' '\n' <<<"$ALLOWED_EMAILS" | wc -l | tr -d ' ') email(s)
Creating the Cloud SQL instance takes about 10 minutes.
EOF
if [[ "${YES:-}" != "1" ]]; then
  read -r -p "Create/update these now? [y/N] " answer
  [[ "$answer" == "y" || "$answer" == "Y" ]] || exit 1
fi

step "APIs"
g services enable run.googleapis.com sqladmin.googleapis.com cloudbuild.googleapis.com artifactregistry.googleapis.com \
  secretmanager.googleapis.com cloudtasks.googleapis.com cloudscheduler.googleapis.com iam.googleapis.com \
  fcm.googleapis.com

# Newly enabled APIs take a minute or two to answer.
for _ in $(seq 1 30); do
  exists g artifacts repositories list --location "$REGION" && exists g sql instances list && break
  sleep 10
done

step "Artifact Registry repo $REPO"
exists g artifacts repositories describe "$REPO" --location "$REGION" \
  || g artifacts repositories create "$REPO" --repository-format docker --location "$REGION" --description "QualitySpend images"

step "Service accounts"
exists g iam service-accounts describe "$API_SA" \
  || g iam service-accounts create qs-api --display-name "QualitySpend API (Cloud Run)"
exists g iam service-accounts describe "$TASKS_SA" \
  || g iam service-accounts create qs-tasks --display-name "QualitySpend background calls (Cloud Tasks, Scheduler)"
# The API: connect to Cloud SQL, queue syncs, sign those tasks as qs-tasks, delete Firebase users and send pushes. Nothing else.
for role in roles/cloudsql.client roles/cloudtasks.enqueuer; do
  g projects add-iam-policy-binding "$PROJECT" --member "serviceAccount:$API_SA" --role "$role" --condition None >/dev/null
done
g iam service-accounts add-iam-policy-binding "$TASKS_SA" --member "serviceAccount:$API_SA" \
  --role roles/iam.serviceAccountUser >/dev/null
# Delete account also removes the person's Firebase sign-in record (AccountDeletionService): a custom role with only
# that permission, rather than Firebase Auth Admin (which could also read, create and edit every user).
exists g iam roles describe qsAuthUserDelete \
  || g iam roles create qsAuthUserDelete --title "QualitySpend: delete Firebase users" \
       --permissions firebaseauth.users.delete --stage GA >/dev/null
g projects add-iam-policy-binding "$PROJECT" --member "serviceAccount:$API_SA" \
  --role "projects/$PROJECT/roles/qsAuthUserDelete" --condition None >/dev/null
# Push notifications (design/push-notifications/delivery.md §2.2, FcmPushSender): send FCM messages and nothing else,
# rather than Firebase Cloud Messaging Admin (which also manages topics and app instances).
exists g iam roles describe qsFcmSend \
  || g iam roles create qsFcmSend --title "QualitySpend: send push notifications" \
       --permissions cloudmessaging.messages.create --stage GA >/dev/null
g projects add-iam-policy-binding "$PROJECT" --member "serviceAccount:$API_SA" \
  --role "projects/$PROJECT/roles/qsFcmSend" --condition None >/dev/null

step "Secrets"
new_secret() { # name, value-producer...: creates the secret with one version, only if it doesn't exist yet
  local name="$1"; shift
  if exists g secrets describe "$name"; then echo "$name: exists, kept"; return; fi
  local value; value="$("$@")"
  [[ -n "$value" ]] || { echo "$name: no value (check $ENV_FILE)" >&2; exit 1; }
  g secrets create "$name" --replication-policy automatic >/dev/null
  printf '%s' "$value" | g secrets versions add "$name" --data-file=- >/dev/null
  echo "$name: created"
}
if ! exists g secrets describe plaid-secret; then
  [[ "$(env_value PLAID_ENV)" == "production" ]] \
    || { echo "PLAID_ENV in $ENV_FILE isn't production; the cloud must get the production Plaid secret." >&2; exit 1; }
fi
new_secret plaid-secret env_value PLAID_SECRET
new_secret token-encryption-key env_value TOKEN_ENCRYPTION_KEY
new_secret database-password openssl rand -base64 32
for s in plaid-secret token-encryption-key database-password; do
  g secrets add-iam-policy-binding "$s" --member "serviceAccount:$API_SA" --role roles/secretmanager.secretAccessor >/dev/null
done

step "Cloud SQL $SQL_INSTANCE"
if ! exists g sql instances describe "$SQL_INSTANCE"; then
  g sql instances create "$SQL_INSTANCE" --database-version POSTGRES_16 --edition enterprise --tier db-f1-micro \
    --region "$REGION" --availability-type zonal --storage-type SSD --storage-size 10 --storage-auto-increase \
    --backup-start-time 08:00 --retained-backups-count 7 --deletion-protection
fi
exists g sql databases describe "$DB_NAME" --instance "$SQL_INSTANCE" \
  || g sql databases create "$DB_NAME" --instance "$SQL_INSTANCE"
if ! g sql users list --instance "$SQL_INSTANCE" --format='value(name)' | grep -qx "$DB_USER"; then
  g sql users create "$DB_USER" --instance "$SQL_INSTANCE" \
    --password "$(g secrets versions access latest --secret database-password)" >/dev/null
  echo "user $DB_USER: created"
fi

step "Tasks queue $QUEUE"
queue_flags=(--location "$REGION" --max-concurrent-dispatches 2 --max-attempts 5 --min-backoff 30s --max-backoff 600s)
if exists g tasks queues describe "$QUEUE" --location "$REGION"; then
  g tasks queues update "$QUEUE" "${queue_flags[@]}" >/dev/null
else
  g tasks queues create "$QUEUE" "${queue_flags[@]}"
fi

step "Cloud Run $SERVICE"
env_file="$(mktemp)"
trap 'rm -f "$env_file"' EXIT
cat >"$env_file" <<EOF
APP_ENV: "production"
FIREBASE_PROJECT_ID: "$PROJECT"
GOOGLE_CLOUD_PROJECT: "$PROJECT"
PLAID_ENV: "production"
PLAID_CLIENT_ID: "$(env_value PLAID_CLIENT_ID)"
PLAID_WEBHOOK_URL: "$SITE/webhooks/plaid"
PLAID_WEB_REDIRECT_URIS: "$SITE/plaid/oauth/"
DATABASE_URL: "jdbc:postgresql:///$DB_NAME?cloudSqlInstance=$PROJECT:$REGION:$SQL_INSTANCE&socketFactory=com.google.cloud.sql.postgres.SocketFactory"
DATABASE_USER: "$DB_USER"
DATABASE_POOL_SIZE: "5"
ALLOWED_EMAILS: "$ALLOWED_EMAILS"
CLOUD_TASKS_QUEUE: "projects/$PROJECT/locations/$REGION/queues/$QUEUE"
INTERNAL_BASE_URL: "$SERVICE_URL"
INTERNAL_INVOKER: "$TASKS_SA"
# Push (delivery.md §10): fcm = sent for real (since Dec 23, 2026). Back to logged-only: PUSH_SENDER: "log" plus
# PUSH_DARK_LAUNCH: "true"; kill switch: PUSH_SENDER: "off" (nothing evaluated or sent). Unset or anything else
# refuses to start in production. Quick switch without this script:
#   gcloud run services update qualityspend-api --region us-central1 --update-env-vars PUSH_SENDER=off
PUSH_SENDER: "fcm"
NOTIFICATIONS_TICK_SCHEDULED: "true"
EOF
run_flags=(
  --region "$REGION" --service-account "$API_SA"
  --env-vars-file "$env_file"
  --set-secrets "PLAID_SECRET=plaid-secret:latest,TOKEN_ENCRYPTION_KEY=token-encryption-key:latest,DATABASE_PASSWORD=database-password:latest"
  --cpu 1 --memory 512Mi --min-instances 0 --max-instances 3 --cpu-boost --concurrency 40 --timeout 120
)
if exists g run services describe "$SERVICE" --region "$REGION"; then
  g run services update "$SERVICE" "${run_flags[@]}"
else
  IMAGE="$(./deploy/deploy-backend.sh --build-only)"
  # Public: the app checks every request itself (Firebase ID tokens, /internal/ OIDC).
  g run deploy "$SERVICE" --image "$IMAGE" --allow-unauthenticated "${run_flags[@]}"
fi
# Only qs-tasks may call /internal/ (the app checks its token too); the public API needs no Cloud Run IAM.
g run services add-iam-policy-binding "$SERVICE" --region "$REGION" --member "serviceAccount:$TASKS_SA" \
  --role roles/run.invoker >/dev/null

step "Scheduler job $SCHEDULER_JOB (hourly savings run)"
job_flags=(--location "$REGION" --schedule "0 * * * *" --time-zone "America/Chicago" --uri "$SERVICE_URL/internal/savings/run"
  --http-method POST --oidc-service-account-email "$TASKS_SA" --oidc-token-audience "$SERVICE_URL" --attempt-deadline 120s)
if exists g scheduler jobs describe "$SCHEDULER_JOB" --location "$REGION"; then
  g scheduler jobs update http "$SCHEDULER_JOB" "${job_flags[@]}" >/dev/null
else
  g scheduler jobs create http "$SCHEDULER_JOB" "${job_flags[@]}"
fi

# Push notifications (design/push-notifications/delivery.md §3.4): the only thing that runs the tick on Cloud Run, which
# is why NOTIFICATIONS_TICK_SCHEDULED is set above in the same run (the API refuses PUSH_SENDER=log/fcm without it).
# No retries: the next minute is the retry.
step "Scheduler job $TICK_JOB (notification tick, every 5 minutes)"
tick_flags=(--location "$REGION" --schedule "*/5 * * * *" --time-zone "Etc/UTC" --uri "$SERVICE_URL/internal/notifications/tick"
  --http-method POST --oidc-service-account-email "$TASKS_SA" --oidc-token-audience "$SERVICE_URL" --attempt-deadline 60s
  --max-retry-attempts 0)
if exists g scheduler jobs describe "$TICK_JOB" --location "$REGION"; then
  g scheduler jobs update http "$TICK_JOB" "${tick_flags[@]}" >/dev/null
else
  g scheduler jobs create http "$TICK_JOB" "${tick_flags[@]}"
fi

# Retirement balances (design/retirement-balances/plan.md §2.8): investment-only banks rarely send transactions webhooks,
# so banks holding a linked retirement account get the usual sync task once a day. Retries are the queue's own.
step "Scheduler job $RETIREMENT_JOB (daily retirement balance refresh, 06:00 Central)"
retirement_flags=(--location "$REGION" --schedule "0 6 * * *" --time-zone "America/Chicago" --uri "$SERVICE_URL/internal/retirement/refresh"
  --http-method POST --oidc-service-account-email "$TASKS_SA" --oidc-token-audience "$SERVICE_URL" --attempt-deadline 120s)
if exists g scheduler jobs describe "$RETIREMENT_JOB" --location "$REGION"; then
  g scheduler jobs update http "$RETIREMENT_JOB" "${retirement_flags[@]}" >/dev/null
else
  g scheduler jobs create http "$RETIREMENT_JOB" "${retirement_flags[@]}"
fi

step "Scheduler job plaid-webhooks (points every bank's Plaid webhooks here; monthly, and run by hand after moving data)"
hook_flags=(--location "$REGION" --schedule "0 4 1 * *" --time-zone "America/Chicago" --uri "$SERVICE_URL/internal/plaid/webhooks"
  --http-method POST --oidc-service-account-email "$TASKS_SA" --oidc-token-audience "$SERVICE_URL" --attempt-deadline 120s)
if exists g scheduler jobs describe plaid-webhooks --location "$REGION"; then
  g scheduler jobs update http plaid-webhooks "${hook_flags[@]}" >/dev/null
else
  g scheduler jobs create http plaid-webhooks "${hook_flags[@]}"
fi

step "Check"
code="$(curl -s -o /dev/null -w '%{http_code}' "$SERVICE_URL/health")"
echo "GET $SERVICE_URL/health → $code"
[[ "$code" == "200" ]] || { echo "Not healthy yet: gcloud run services logs read $SERVICE --region $REGION --limit 50" >&2; exit 1; }
echo "Done. Next: D3 (web on Firebase Hosting), then D4 (move the data)."
