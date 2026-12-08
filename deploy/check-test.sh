#!/usr/bin/env bash
# Kiểm check.sh và notify.sh bằng docker, openssl, curl giả: không cần Docker, không gửi gì ra ngoài.
#   bash deploy/check-test.sh
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/bin"
failures=0
passed=0

# --- Lệnh giả -------------------------------------------------------------------------------------------------------
cat > "$work/bin/docker" <<'EOF'
#!/usr/bin/env bash
case "$1" in
  ps)
    if [[ " $* " == *" -q "* ]]; then
      service=$(printf '%s\n' "$@" | sed -n 's/^label=com.docker.compose.service=//p')
      case " ${FAKE_SERVICES:-} " in *" $service "*) echo "id-$service" ;; esac
    else
      for s in ${FAKE_SERVICES:-}; do echo "learninge-$s-1"; done
    fi ;;
  inspect) echo "${FAKE_STATE:-running/healthy}" ;;
  logs) cat "${FAKE_LOG:-/dev/null}" ;;
  exec) echo "/backup/x-20261207.db" ;;
esac
EOF
cat > "$work/bin/openssl" <<'EOF'
#!/usr/bin/env bash
case "$1" in
  s_client) while [ $# -gt 0 ]; do [ "$1" != -servername ] || echo "CERT $2"; shift; done ;;
  x509)
    input=$(cat)
    [[ "$input" != *"CERT ${FAKE_TLS_MISSING:-none}"* ]] || exit 1
    [ -z "${FAKE_CERT_END:-}" ] || echo "notAfter=$FAKE_CERT_END" ;;
esac
EOF
cat > "$work/bin/curl" <<'EOF'
#!/usr/bin/env bash
{ printf '%s ' "${@: -1}"; cat; echo; } >> "$FAKE_SENT"
EOF
cat > "$work/bin/df" <<'EOF'
#!/usr/bin/env bash
printf 'Filesystem 1024-blocks Used Available Capacity Mounted on\n/dev/root 100 %s 0 %s%% /\n' \
  "${FAKE_DISK:-10}" "${FAKE_DISK:-10}"
EOF
chmod +x "$work/bin/"*

export PATH="$work/bin:$PATH"
export FAKE_SENT="$work/sent" CHECK_STATE_FILE="$work/state" CHECK_MEMINFO="$work/meminfo"
export NOTIFY_ENV_FILE="$work/env" COMPOSE_PROJECT_NAME=learninge
unset ALERT_WEBHOOK_URL NOTIFY_WEBHOOK_URL CHECK_TLS_DOMAINS EDGE_DOMAIN ADMIN_DOMAIN CADDY_TLS COMPOSE_FILE
unset CHECK_DISK_PERCENT CHECK_MEM_MIN_MB CHECK_TLS_DAYS
export FAKE_SERVICES="mongo edge"
: > "$NOTIFY_ENV_FILE"

memory() {
  printf 'MemTotal: 1000000 kB\nMemAvailable: %s kB\nSwapTotal: 2097148 kB\nSwapFree: %s kB\n' "$1" "$2" \
    > "$CHECK_MEMINFO"
}

run_check() {
  output=$(bash "$here/check.sh" 2>&1)
  code=$?
}

sent_count() {
  if [ -f "$FAKE_SENT" ]; then wc -l < "$FAKE_SENT" | tr -d ' '; else echo 0; fi
}

expect() {
  local name=$1
  shift
  if "$@"; then
    passed=$((passed + 1))
  else
    failures=$((failures + 1))
    echo "SAI: $name"
    echo "  output: $output"
    echo "  sent:   $(cat "$FAKE_SENT" 2>/dev/null)"
  fi
}

contains() { [[ "$1" == *"$2"* ]]; }

# --- Ca kiểm --------------------------------------------------------------------------------------------------------
memory 800000 1500000
run_check
expect "khỏe thì in OK" [ "$output" = OK ]
expect "khỏe thì thoát 0" [ "$code" -eq 0 ]
expect "không URL thì không gửi" [ "$(sent_count)" = 0 ]

echo "ALERT_WEBHOOK_URL=https://alert.example/hook" > "$NOTIFY_ENV_FILE"
memory 60000 90000
run_check
expect "RAM + swap cạn thì báo, thoát 1" contains "$output" "RAM + swap còn trống 145 MB (RAM 58 MB, swap 87 MB)"
expect "thoát 1 khi có vấn đề" [ "$code" -eq 1 ]
expect "gửi một tin qua ALERT_WEBHOOK_URL lấy từ .env" [ "$(sent_count)" = 1 ]
expect "tin đi tới đúng URL" contains "$(cat "$FAKE_SENT")" "https://alert.example/hook {\"text\":\"🚨 [Cảnh báo] LearningE"

memory 70000 80000
run_check
expect "số đổi mà vấn đề vẫn vậy thì không gửi lại" [ "$(sent_count)" = 1 ]

memory 800000 1500000
run_check
expect "hết vấn đề thì báo OK một lần" [ "$(sent_count)" = 2 ]
expect "tin OK" contains "$(tail -1 "$FAKE_SENT")" ": OK"

export ALERT_WEBHOOK_URL="https://env.example/hook"
cat > "$work/log" <<'EOF'
{"level":"ERROR","message":"boom"}
{"level":"WARN","message":"outbox_pending destination=insight count=12001 oldest_seconds=30"}
{"level":"WARN","message":"outbox_pending destination=insight count=12500 oldest_seconds=90"}
{"level":"WARN","message":"outbox_pending destination=gamification count=3 oldest_seconds=400"}
{"level":"WARN","message":"outbox_retry destination=insight code=UNAVAILABLE rows=5"}
EOF
FAKE_LOG="$work/log" run_check
expect "dòng ERROR được đếm" contains "$output" "learninge-edge-1: 1 dòng ERROR trong 10m"
expect "hàng đợi lấy dòng mới nhất" contains "$output" "hàng đợi sự kiện tới insight dồn: 12500 sự kiện, cũ nhất 90 giây"
expect "hàng đợi từng đích" contains "$output" "hàng đợi sự kiện tới gamification dồn: 3 sự kiện, cũ nhất 400 giây"
expect "lần thử lại được đếm" contains "$output" "1 lần gửi sự kiện lỗi phải thử lại"
expect "biến môi trường thắng .env" contains "$(tail -1 "$FAKE_SENT")" "https://env.example/hook"
unset ALERT_WEBHOOK_URL

FAKE_STATE=exited/none run_check
expect "container dừng" contains "$output" "learninge-edge-1: exited/none"

FAKE_SERVICES="mongo edge caddy" FAKE_CERT_END="$(date -u -d '+5 days 1 hour' '+%b %e %H:%M:%S %Y GMT')" \
  EDGE_DOMAIN=api.example.com run_check
expect "chứng chỉ sắp hết hạn" contains "$output" "chứng chỉ TLS của api.example.com còn 5 ngày"

FAKE_SERVICES="mongo edge caddy" FAKE_CERT_END="$(date -u -d '+60 days' '+%b %e %H:%M:%S %Y GMT')" \
  EDGE_DOMAIN=api.example.com run_check
expect "chứng chỉ còn lâu thì OK" [ "$output" = OK ]

FAKE_SERVICES="mongo edge caddy" EDGE_DOMAIN=api.example.com run_check
expect "không đọc được chứng chỉ" contains "$output" "không đọc được chứng chỉ TLS của api.example.com"

FAKE_SERVICES="mongo edge caddy" EDGE_DOMAIN=api.example.com CADDY_TLS="tls internal" run_check
expect "tls internal thì bỏ qua" [ "$output" = OK ]

FAKE_SERVICES="mongo edge" FAKE_CERT_END="$(date -u -d '+1 days' '+%b %e %H:%M:%S %Y GMT')" \
  EDGE_DOMAIN=api.example.com run_check
expect "không có Caddy thì không kiểm TLS" [ "$output" = OK ]

# Hạn TLS báo lại theo nấc 14 → 7 → 3 → 1 ngày, không phải mỗi ngày.
cert_in() { date -u -d "+$1 days 1 hour" '+%b %e %H:%M:%S %Y GMT'; }
tls_check() {
  FAKE_SERVICES="mongo edge caddy" FAKE_CERT_END="$(cert_in "$1")" EDGE_DOMAIN=api.example.com run_check
}
tls_check 60
: > "$FAKE_SENT"
tls_check 10
expect "TLS còn 10 ngày thì báo" [ "$(sent_count)" = 1 ]
tls_check 9
expect "TLS còn 9 ngày không báo lại" [ "$(sent_count)" = 1 ]
tls_check 6
expect "TLS xuống nấc 7 ngày thì báo lại" [ "$(sent_count)" = 2 ]
tls_check 60

# Đĩa báo lại theo nấc 5%.
: > "$FAKE_SENT"
FAKE_DISK=86 run_check
expect "đĩa 86% thì báo" contains "$output" "đĩa đã dùng 86%"
FAKE_DISK=88 run_check
expect "đĩa 88% không báo lại" [ "$(sent_count)" = 1 ]
FAKE_DISK=91 run_check
expect "đĩa 91% báo lại" [ "$(sent_count)" = 2 ]
run_check

# ADMIN_DOMAIN chỉ được kiểm khi trang admin đang bật.
admin_check() {
  FAKE_SERVICES="mongo edge caddy" FAKE_CERT_END="$(cert_in 60)" FAKE_TLS_MISSING=admin.example.com \
    EDGE_DOMAIN=api.example.com ADMIN_DOMAIN=admin.example.com run_check
}
COMPOSE_FILE=docker-compose.small.yml:docker-compose.tls.yml admin_check
expect "ADMIN_DOMAIN cũ khi admin đã tắt thì bỏ qua" [ "$output" = OK ]
COMPOSE_FILE=docker-compose.small.yml:docker-compose.tls.yml:docker-compose.admin.yml admin_check
expect "admin bật thì kiểm ADMIN_DOMAIN" contains "$output" "không đọc được chứng chỉ TLS của admin.example.com"

# Không có MemAvailable thì bỏ qua RAM.
printf 'MemTotal: 1000000 kB\nSwapFree: 0 kB\n' > "$CHECK_MEMINFO"
run_check
expect "thiếu MemAvailable thì không báo RAM" [ "$output" = OK ]
memory 800000 1500000

# notify.sh: kênh notify dùng NOTIFY_WEBHOOK_URL, thiếu thì ALERT_WEBHOOK_URL.
: > "$FAKE_SENT"
bash "$here/notify.sh" notify "bản tin"
expect "notify rơi về ALERT" contains "$(cat "$FAKE_SENT")" "https://alert.example/hook"
echo "NOTIFY_WEBHOOK_URL=https://notify.example/hook" >> "$NOTIFY_ENV_FILE"
bash "$here/notify.sh" notify "bản tin"
bash "$here/notify.sh" alert "lỗi \"x\""
expect "notify có URL riêng" contains "$(sed -n 2p "$FAKE_SENT")" "https://notify.example/hook"
expect "notify có nhãn Tin" contains "$(sed -n 2p "$FAKE_SENT")" '{"text":"📢 [Tin] LearningE'
expect "alert vẫn đi ALERT, có thoát chuỗi" contains "$(sed -n 3p "$FAKE_SENT")" 'https://alert.example/hook {"text":"🚨 [Cảnh báo] LearningE'
expect "dấu nháy được thoát" contains "$(sed -n 3p "$FAKE_SENT")" 'lỗi \"x\"'
bash "$here/notify.sh" sai 2>/dev/null
expect "sai cách dùng thì thoát 2" [ $? -eq 2 ]

# Như Docker Compose: bỏ nháy bao ngoài và \r của tệp sửa trên Windows.
printf 'ALERT_WEBHOOK_URL="https://quoted.example/hook"\r\n' >> "$NOTIFY_ENV_FILE"
: > "$FAKE_SENT"
bash "$here/notify.sh" alert "x"
expect "nháy và CR bị bỏ" contains "$(cat "$FAKE_SENT")" 'https://quoted.example/hook {"text"'
# env_file_value (deploy.sh, auto-deploy.sh): chỉ đọc tệp, không đọc môi trường.
printf "LEARNINGE_TAG='abc123'\r\nEDGE_DOMAIN=api.example.com\n" > "$work/prod.env"
value=$(LEARNINGE_TAG=env-wins bash -c '. "$1/notify.sh"; env_file_value LEARNINGE_TAG "$2"' _ "$here" "$work/prod.env")
expect "env_file_value bỏ nháy, CR và không lấy môi trường" [ "$value" = abc123 ]

echo "check-test: $passed đúng, $failures sai"
[ "$failures" -eq 0 ]
