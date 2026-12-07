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
  s_client) echo "-----BEGIN CERTIFICATE-----" ;;
  x509) [ -z "${FAKE_CERT_END:-}" ] || echo "notAfter=$FAKE_CERT_END" ;;
esac
EOF
cat > "$work/bin/curl" <<'EOF'
#!/usr/bin/env bash
{ printf '%s ' "${@: -1}"; cat; echo; } >> "$FAKE_SENT"
EOF
chmod +x "$work/bin/"*

export PATH="$work/bin:$PATH"
export FAKE_SENT="$work/sent" CHECK_STATE_FILE="$work/state" CHECK_MEMINFO="$work/meminfo"
export NOTIFY_ENV_FILE="$work/env" CHECK_DISK_PERCENT=101 COMPOSE_PROJECT_NAME=learninge
unset ALERT_WEBHOOK_URL NOTIFY_WEBHOOK_URL CHECK_TLS_DOMAINS EDGE_DOMAIN ADMIN_DOMAIN CADDY_TLS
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
expect "tin đi tới đúng URL" contains "$(cat "$FAKE_SENT")" "https://alert.example/hook {\"text\":\"LearningE"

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

# notify.sh: kênh notify dùng NOTIFY_WEBHOOK_URL, thiếu thì ALERT_WEBHOOK_URL.
: > "$FAKE_SENT"
bash "$here/notify.sh" notify "bản tin"
expect "notify rơi về ALERT" contains "$(cat "$FAKE_SENT")" "https://alert.example/hook"
echo "NOTIFY_WEBHOOK_URL=https://notify.example/hook" >> "$NOTIFY_ENV_FILE"
bash "$here/notify.sh" notify "bản tin"
bash "$here/notify.sh" alert "lỗi \"x\""
expect "notify có URL riêng" contains "$(sed -n 2p "$FAKE_SENT")" "https://notify.example/hook"
expect "alert vẫn đi ALERT, có thoát chuỗi" contains "$(sed -n 3p "$FAKE_SENT")" 'https://alert.example/hook {"text":"LearningE'
expect "dấu nháy được thoát" contains "$(sed -n 3p "$FAKE_SENT")" 'lỗi \"x\"'
bash "$here/notify.sh" sai 2>/dev/null
expect "sai cách dùng thì thoát 2" [ $? -eq 2 ]

echo "check-test: $passed đúng, $failures sai"
[ "$failures" -eq 0 ]
