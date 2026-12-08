#!/usr/bin/env bash
# Gửi một tin cho nhóm dev qua webhook (Discord, Slack). Hai kênh:
#   alert   ALERT_WEBHOOK_URL: lỗi, bảo mật, phải xử lý
#   notify  NOTIFY_WEBHOOK_URL: bản tin, tài khoản mới, nội dung, bản mới; trống thì dùng ALERT_WEBHOOK_URL
# Tin mở đầu bằng nhãn kênh (🚨 [Cảnh báo], 📢 [Tin]) để phân biệt khi hai kênh dùng chung một URL.
# Biến lấy từ môi trường, không có thì từ deploy/.env (NOTIFY_ENV_FILE để đổi tệp). Không URL nào thì không gửi gì.
#   deploy/notify.sh alert "nội dung"                  chạy thẳng
#   . deploy/notify.sh; notify_send notify "nội dung"   trong script khác
# Chỉ gửi tình trạng và số đếm, không bao giờ gửi dữ liệu người dùng. Gửi lỗi thì in ra stderr và bỏ qua.

NOTIFY_ENV_FILE="${NOTIFY_ENV_FILE:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/.env}"

# env_file_value TÊN [tệp]: giá trị trong tệp env (mặc định deploy/.env), dòng cuối thắng. Như Docker Compose: bỏ \r
# cuối dòng (tệp sửa trên Windows) và cặp nháy bao ngoài. deploy.sh, auto-deploy.sh cũng dùng.
env_file_value() {
  local file=${2:-$NOTIFY_ENV_FILE} value
  [ -f "$file" ] || return 0
  value=$(sed -n "s/^$1=//p" "$file" | tail -1)
  value=${value%$'\r'}
  case "$value" in
    \"*\") value=${value#\"}; value=${value%\"} ;;
    \'*\') value=${value#\'}; value=${value%\'} ;;
  esac
  printf '%s' "$value"
}

# Giá trị một biến: môi trường trước, rồi deploy/.env.
setting() {
  local value="${!1:-}"
  [ -n "$value" ] || value=$(env_file_value "$1")
  printf '%s' "$value"
}

notify_url() {
  local url=''
  [ "$1" != notify ] || url=$(setting NOTIFY_WEBHOOK_URL)
  [ -n "$url" ] || url=$(setting ALERT_WEBHOOK_URL)
  printf '%s' "$url"
}

notify_send() {
  local url tag text
  url=$(notify_url "$1")
  [ -n "$url" ] || return 0
  if [ "$1" = notify ]; then tag='📢 [Tin]'; else tag='🚨 [Cảnh báo]'; fi
  text=$(printf '%s LearningE %s: %s' "$tag" "$(hostname)" "$2" | sed 's/\\/\\\\/g; s/"/\\"/g; s/\t/ /g' \
    | awk '{printf "%s\\n", $0}')
  # Qua stdin: đối số dòng lệnh bị đổi bảng mã trên Windows. Không in URL (chứa khóa của webhook).
  printf '{"text":"%s","content":"%s"}' "$text" "$text" \
    | curl -fsS -m 10 -H 'content-type: application/json' --data-binary @- "$url" >/dev/null 2>&1 \
    || echo "không gửi được tin ($1) tới webhook" >&2
  return 0
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  set -uo pipefail
  case "${1:-}" in
    alert|notify) [ $# -eq 2 ] && notify_send "$1" "$2" ;;
    *) false ;;
  esac || { echo "Cách dùng: notify.sh alert|notify \"nội dung\"" >&2; exit 2; }
fi
