#!/usr/bin/env bash
# D6 (deploy/PLAN.md): email alerts for the cloud API. Safe to run again: whatever exists is brought back to these settings.
#   1. Uptime: GET <Cloud Run URL>/health every 5 minutes from several regions; email when it fails from 2+ regions
#      for 5 minutes (a cold start alone doesn't trip it: the check waits 30 s).
#   2. Errors: email on any ERROR log from the API (unhandled exceptions, 5xx responses, failed Cloud Tasks syncs) or
#      from Cloud Scheduler (savings run, Plaid webhooks, notification tick, retirement refresh); at most one email an hour.
#   3. Notification tick: email when the API hasn't logged "Notification tick: ..." for 20 minutes (the Scheduler job, every 5 minutes
#      notifications-tick paused or deleted, which no ERROR shows; design/push-notifications/delivery.md §3.5). Needs
#      PUSH_SENDER other than off: with push off the tick writes nothing and this alert fires.
#
#   ./deploy/alerts.sh                         # alerts go to your gcloud account's email
#   ALERT_EMAIL=someone@example.com ./deploy/alerts.sh
#   ./deploy/alerts.sh --test                  # only writes one ERROR log: a test email within ~5 min (run it a few
#                                              # minutes after setting up; new alerts need that long to start)
set -euo pipefail
cd "$(dirname "$0")/.."

PROJECT="${PROJECT:-qualityspend}"
REGION="${REGION:-us-central1}"
SERVICE="${SERVICE:-qualityspend-api}"
ALERT_EMAIL="${ALERT_EMAIL:-$(gcloud config get-value account 2>/dev/null)}"
UPTIME_NAME="QualitySpend API health"
UPTIME_POLICY="QualitySpend API down"
ERROR_POLICY="QualitySpend API errors"
TICK_POLICY="QualitySpend notification tick stopped"
TICK_METRIC="notifications_tick_runs"

g() { gcloud --project "$PROJECT" --quiet "$@"; }
step() { printf '\n== %s\n' "$*"; }
api() { # method, path, [json body]: Cloud Monitoring REST (email channels aren't in GA gcloud)
  curl -sf -X "$1" "https://monitoring.googleapis.com/v3/projects/$PROJECT/$2" \
    -H "Authorization: Bearer $(gcloud auth print-access-token)" -H "Content-Type: application/json" ${3:+-d "$3"}
}
json() { python3 -c "import json,sys; d=json.load(sys.stdin); print($1)"; }

[[ -n "$ALERT_EMAIL" ]] || { echo "Set ALERT_EMAIL." >&2; exit 1; }

if [[ "${1:-}" == "--test" ]]; then
  # Test only: changes nothing else. A just-created or just-updated log alert needs a few minutes before it
  # sees new entries, so run this a few minutes after setting up.
  step "Test: writing one ERROR log as the API (expect an email within ~5 minutes)"
  curl -sf -X POST "https://logging.googleapis.com/v2/entries:write" \
    -H "Authorization: Bearer $(gcloud auth print-access-token)" -H "Content-Type: application/json" -d "{
      \"logName\": \"projects/$PROJECT/logs/alerts-test\",
      \"resource\": {\"type\": \"cloud_run_revision\", \"labels\": {\"project_id\": \"$PROJECT\", \"service_name\": \"$SERVICE\",
        \"location\": \"$REGION\", \"revision_name\": \"alerts-test\", \"configuration_name\": \"$SERVICE\"}},
      \"entries\": [{\"severity\": \"ERROR\", \"textPayload\": \"Test alert from deploy/alerts.sh --test (ignore)\"}]}" >/dev/null
  echo "written"
  exit 0
fi

HOST="$SERVICE-$(g projects describe "$PROJECT" --format='value(projectNumber)').$REGION.run.app"

step "Email channel ($ALERT_EMAIL)"
CHANNEL="$(api GET "notificationChannels" | json "next((c['name'] for c in d.get('notificationChannels', [])
  if c['type'] == 'email' and c['labels'].get('email_address') == '$ALERT_EMAIL'), '')")"
if [[ -z "$CHANNEL" ]]; then
  CHANNEL="$(api POST notificationChannels "{\"type\":\"email\",\"displayName\":\"QualitySpend alerts\",
    \"labels\":{\"email_address\":\"$ALERT_EMAIL\"}}" | json "d['name']")"
  echo "created"
else
  echo "exists"
fi

step "Uptime check: https://$HOST/health"
CHECK="$(g monitoring uptime list-configs --filter="displayName=\"$UPTIME_NAME\"" --format='value(name)' | head -1)"
uptime_flags=(--path /health --period 5 --timeout 30 --matcher-content '"ok"' --matcher-type contains-string)
if [[ -z "$CHECK" ]]; then
  g monitoring uptime create "$UPTIME_NAME" --resource-type uptime-url \
    --resource-labels "host=$HOST,project_id=$PROJECT" --protocol https "${uptime_flags[@]}" >/dev/null
  CHECK="$(g monitoring uptime list-configs --filter="displayName=\"$UPTIME_NAME\"" --format='value(name)' | head -1)"
  echo "created"
else
  g monitoring uptime update "${CHECK##*/}" "${uptime_flags[@]}" >/dev/null
  echo "updated"
fi
CHECK_ID="${CHECK##*/}"

policy() { # display name, policy JSON: create or update by display name
  local file; file="$(mktemp)"; printf '%s' "$2" >"$file"
  local existing; existing="$(g monitoring policies list --filter="displayName=\"$1\"" --format='value(name)' | head -1)"
  if [[ -z "$existing" ]]; then g monitoring policies create --policy-from-file "$file" >/dev/null; echo "$1: created"
  else g monitoring policies update "$existing" --policy-from-file "$file" >/dev/null; echo "$1: updated"; fi
  rm -f "$file"
}

step "Alert policies"
policy "$UPTIME_POLICY" "$(cat <<EOF
{
  "displayName": "$UPTIME_POLICY",
  "combiner": "OR",
  "notificationChannels": ["$CHANNEL"],
  "documentation": {"mimeType": "text/markdown", "content":
    "GET https://$HOST/health is failing. Logs: \`gcloud run services logs read $SERVICE --region $REGION --limit 50\`. Runbook: deploy/README.md."},
  "conditions": [{
    "displayName": "/health fails from 2+ regions",
    "conditionThreshold": {
      "filter": "metric.type=\"monitoring.googleapis.com/uptime_check/check_passed\" AND metric.label.check_id=\"$CHECK_ID\" AND resource.type=\"uptime_url\"",
      "aggregations": [{"alignmentPeriod": "600s", "perSeriesAligner": "ALIGN_NEXT_OLDER",
        "crossSeriesReducer": "REDUCE_COUNT_FALSE", "groupByFields": ["resource.label.host"]}],
      "comparison": "COMPARISON_GT", "thresholdValue": 1, "duration": "300s",
      "trigger": {"count": 1}
    }
  }],
  "alertStrategy": {"autoClose": "1800s"}
}
EOF
)"
# Logging queries bind OR tighter than AND, so every group is in parentheses.
LOG_FILTER="((resource.type=\\\"cloud_run_revision\\\" AND resource.labels.service_name=\\\"$SERVICE\\\") OR resource.type=\\\"cloud_scheduler_job\\\") AND severity>=ERROR"
policy "$ERROR_POLICY" "$(cat <<EOF
{
  "displayName": "$ERROR_POLICY",
  "combiner": "OR",
  "notificationChannels": ["$CHANNEL"],
  "documentation": {"mimeType": "text/markdown", "content":
    "An ERROR was logged by the API or a Scheduler job. See it in Logs Explorer (severity>=ERROR) or \`gcloud logging read 'severity>=ERROR' --freshness=1h --limit 20\`. Runbook: deploy/README.md."},
  "conditions": [{
    "displayName": "ERROR log from the API or Scheduler",
    "conditionMatchedLog": {"filter": "$LOG_FILTER"}
  }],
  "alertStrategy": {"notificationRateLimit": {"period": "3600s"}, "autoClose": "1800s"}
}
EOF
)"

step "Log-based metric $TICK_METRIC (one per notification tick pass)"
TICK_LOG_FILTER="resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"$SERVICE\" AND jsonPayload.message:\"Notification tick: released\""
tick_metric_flags=(--description "Notification tick passes (deploy/alerts.sh)" --log-filter "$TICK_LOG_FILTER")
if g logging metrics describe "$TICK_METRIC" >/dev/null 2>&1; then
  g logging metrics update "$TICK_METRIC" "${tick_metric_flags[@]}" >/dev/null; echo "updated"
else
  g logging metrics create "$TICK_METRIC" "${tick_metric_flags[@]}" >/dev/null; echo "created"
fi

# Summed across revisions, so a deploy (a new revision's series) doesn't look like the tick stopping.
policy "$TICK_POLICY" "$(cat <<EOF
{
  "displayName": "$TICK_POLICY",
  "combiner": "OR",
  "notificationChannels": ["$CHANNEL"],
  "documentation": {"mimeType": "text/markdown", "content":
    "The API hasn't logged a notification tick for 20 minutes. Check the Scheduler job: \`gcloud scheduler jobs describe notifications-tick --location $REGION\` (paused or deleted? re-run \`./deploy/setup.sh\`). Runbook: deploy/README.md."},
  "conditions": [{
    "displayName": "No notification tick for 20 minutes",
    "conditionAbsent": {
      "filter": "metric.type=\"logging.googleapis.com/user/$TICK_METRIC\" AND resource.type=\"cloud_run_revision\"",
      "aggregations": [{"alignmentPeriod": "300s", "perSeriesAligner": "ALIGN_SUM",
        "crossSeriesReducer": "REDUCE_SUM", "groupByFields": ["resource.label.service_name"]}],
      "duration": "1200s",
      "trigger": {"count": 1}
    }
  }],
  "alertStrategy": {"autoClose": "1800s"}
}
EOF
)"

echo "Done."
