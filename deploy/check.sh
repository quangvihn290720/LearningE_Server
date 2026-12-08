#!/usr/bin/env bash
# Kiểm máy chủ từ bên ngoài container; chạy bằng cron mỗi 10 phút:
#   */10 * * * * /opt/LearningE_Server/deploy/check.sh >/dev/null
# Kiểm: container, dòng ERROR trong log, hàng đợi sự kiện (outbox) dồn, tuổi bản sao lưu, đĩa, RAM + swap, hạn chứng
# chỉ TLS. In ra vấn đề và thoát 1. Có ALERT_WEBHOOK_URL (môi trường hoặc deploy/.env, xem notify.sh) thì gửi khi
# tình trạng ĐỔI, không gửi lặp. Ngưỡng và đường dẫn đổi được bằng biến CHECK_* bên dưới; deploy/check-test.sh kiểm
# script này bằng docker, openssl, curl giả.
set -uo pipefail
cd "$(dirname "$0")" || exit
# shellcheck source=/dev/null
. ./notify.sh
export MSYS_NO_PATHCONV=1
PROJECT="${COMPOSE_PROJECT_NAME:-learninge}"
SINCE="${CHECK_SINCE:-10m}"
STATE="${CHECK_STATE_FILE:-${TMPDIR:-/tmp}/learninge-check.state}"
MEMINFO="${CHECK_MEMINFO:-/proc/meminfo}"
MEM_MIN_MB="${CHECK_MEM_MIN_MB:-256}"           # RAM trống + swap trống, dưới mức này là sắp bị kernel giết
TLS_DAYS="${CHECK_TLS_DAYS:-14}"                # Caddy tự gia hạn từ 30 ngày trước hạn; còn < 14 là gia hạn hỏng
TLS_ADDRESS="${CHECK_TLS_ADDRESS:-127.0.0.1:443}"
problems=()
keys=()
log_file=$(mktemp)
trap 'rm -f "$log_file"' EXIT

# problem "nội dung" [khóa]: khóa dùng để so tình trạng; mặc định là nội dung bỏ mọi con số, để "3 dòng" thành
# "5 dòng" hay RAM lên xuống không bị coi là đổi.
problem() {
  problems+=("$1")
  keys+=("${2:-$(sed -E 's/[0-9]+/N/g' <<< "$1")}")
}

# Còn bao nhiêu ngày thì báo lại: 14 → 7 → 3 → 1 → hết hạn.
tls_bucket() {
  if [ "$1" -le 0 ]; then echo 0; elif [ "$1" -le 1 ]; then echo 1; elif [ "$1" -le 3 ]; then echo 3
  elif [ "$1" -le 7 ]; then echo 7; else echo 14; fi
}

container_of() {
  docker ps -q --filter "label=com.docker.compose.project=$PROJECT" --filter "label=com.docker.compose.service=$1" | head -1
}

mapfile -t containers < <(docker ps -a --filter "label=com.docker.compose.project=$PROJECT" \
  --filter "label=com.docker.compose.oneoff=False" --format '{{.Names}}')
[ "${#containers[@]}" -gt 0 ] || problem "không có container nào của $PROJECT"
for c in "${containers[@]}"; do
  state=$(docker inspect "$c" --format '{{.State.Status}}/{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}')
  case "$state" in
    running/healthy|running/none) ;;
    *) problem "$c: $state"; continue ;;
  esac
  # Lọc ngay khi đọc: log 10 phút của edge có thể lớn, không giữ cả trong bộ nhớ.
  docker logs --since "$SINCE" "$c" 2>&1 | grep -E '"level":"ERROR"|outbox_pending|outbox_retry' > "$log_file"
  errors=$(grep -c '"level":"ERROR"' "$log_file")
  [ "$errors" -eq 0 ] || problem "$c: $errors dòng ERROR trong $SINCE"
  # Dịch vụ có outbox ghi mỗi phút "outbox_pending destination=… count=… oldest_seconds=…" khi hàng đợi dồn
  # (> 10 000 sự kiện hoặc cũ hơn 5 phút). Lấy dòng mới nhất của từng đích.
  while IFS= read -r backlog; do
    problem "$c: $backlog"
  done < <(grep -oE 'outbox_pending destination=[a-z]+ count=[0-9]+ oldest_seconds=[0-9]+' "$log_file" \
    | awk '{ split($2, d, "="); split($3, n, "="); split($4, s, "=")
             last[d[2]] = "hàng đợi sự kiện tới " d[2] " dồn: " n[2] " sự kiện, cũ nhất " s[2] " giây" }
           END { for (k in last) print last[k] }' | sort)
  retries=$(grep -c 'outbox_retry' "$log_file")
  [ "$retries" -eq 0 ] || problem "$c: $retries lần gửi sự kiện lỗi phải thử lại trong $SINCE"
done

# Bản sao lưu mới nhất của auth và sync không được quá 26 giờ.
for service in auth sync; do
  holder=$(container_of "$service")
  [ -n "$holder" ] || holder=$(container_of edge)          # chế độ gộp
  [ -n "$holder" ] || continue
  fresh=$(docker exec "$holder" find /backup -name "${service}-*.db" -mmin -1560 2>/dev/null | head -1)
  [ -n "$fresh" ] || problem "$service: không có bản sao lưu trong 26 giờ"
done

used=$(df -P . | awk 'NR==2 {gsub("%","",$5); print $5}')
# Khóa theo nấc 5%: đầy thêm (85 → 90 → 95%) thì báo lại.
[ "${used:-0}" -lt "${CHECK_DISK_PERCENT:-85}" ] || problem "đĩa đã dùng ${used}%" "đĩa ≥ $((used / 5 * 5))%"

# Máy 1 GB: RAM hết thì kernel đẩy sang swap; cả hai cùng cạn thì JVM hoặc MongoDB bị giết. Không có
# MemAvailable (kernel cũ) thì bỏ qua.
if [ -r "$MEMINFO" ] && read -r ram swap < <(awk '/^MemAvailable:/ {a = $2} /^SwapFree:/ {s = $2}
    END {if (a != "") print int(a / 1024), int(s / 1024)}' "$MEMINFO"); then
  [ $((ram + swap)) -ge "$MEM_MIN_MB" ] \
    || problem "RAM + swap còn trống $((ram + swap)) MB (RAM $ram MB, swap $swap MB)"
fi

# Chứng chỉ của Caddy, hỏi thẳng cổng 443 trên máy (không qua DNS). "tls internal" (thử trên máy cá nhân) thì bỏ qua.
# ADMIN_DOMAIN chỉ khi trang admin đang bật (COMPOSE_FILE có docker-compose.admin.yml, xem enable-admin.sh).
if [ -n "${CHECK_TLS_DOMAINS:-}" ] || { [ -n "$(container_of caddy)" ] && [ -z "$(setting CADDY_TLS)" ]; }; then
  served=$(setting EDGE_DOMAIN)
  [[ ":$(setting COMPOSE_FILE):" != *":docker-compose.admin.yml:"* ]] || served+=" $(setting ADMIN_DOMAIN)"
  read -ra domains <<< "${CHECK_TLS_DOMAINS:-$served}"
  for domain in "${domains[@]}"; do
    end=$(timeout 15 openssl s_client -connect "$TLS_ADDRESS" -servername "$domain" </dev/null 2>/dev/null \
      | openssl x509 -noout -enddate 2>/dev/null | sed 's/^notAfter=//')
    if [ -z "$end" ] || ! end_at=$(date -d "$end" +%s 2>/dev/null); then
      problem "không đọc được chứng chỉ TLS của $domain"
      continue
    fi
    days=$(((end_at - $(date +%s)) / 86400))
    [ "$days" -ge "$TLS_DAYS" ] || problem "chứng chỉ TLS của $domain còn $days ngày, Caddy chưa gia hạn được" \
      "chứng chỉ TLS của $domain còn ≤ $(tls_bucket "$days") ngày"
  done
fi

if [ "${#problems[@]}" -eq 0 ]; then
  message="OK"
  summary="OK"
else
  message=$(printf '%s\n' "${problems[@]}")
  summary=$(printf '%s\n' "${keys[@]}")
fi
echo "$message"
previous=$(cat "$STATE" 2>/dev/null || echo OK)
if [ "$summary" != "$previous" ]; then
  printf '%s' "$summary" > "$STATE"
  notify_send alert "$message"
fi
[ "$message" = "OK" ]
