#!/usr/bin/env bash
# Tự deploy main lên VPS. Hẹn giờ systemd gọi "run" mỗi 5 phút (cài bằng install-auto-deploy.sh).
#   deploy/auto-deploy.sh run      main có bản mới và image đã sẵn thì chạy deploy.sh
#   deploy/auto-deploy.sh pause    tạm dừng, vd trong lúc tự tay quay lại bản cũ
#   deploy/auto-deploy.sh resume   chạy tự động trở lại
#   deploy/auto-deploy.sh status   bản đang chạy, bản mới nhất, lần chạy kế tiếp
# Có ALERT_WEBHOOK_URL trong deploy/.env (Discord, Slack) thì báo khi lên bản mới hoặc khi lỗi.
set -euo pipefail

STATE="${LEARNINGE_STATE_DIR:-$HOME/.local/state/learninge}"
WAIT_ALERT_SECONDS=3600

env_value() {
  sed -n "s/^$1=//p" .env | tail -1
}

notify() {
  echo "$1"
  local url text
  url=$(env_value ALERT_WEBHOOK_URL)
  [ -n "$url" ] || return 0
  text=$(printf 'LearningE %s: %s' "$(hostname)" "$1" | sed 's/\\/\\\\/g; s/"/\\"/g' | awk '{printf "%s\\n", $0}')
  printf '{"text":"%s","content":"%s"}' "$text" "$text" \
    | curl -fsS -m 10 -H 'content-type: application/json' --data-binary @- "$url" >/dev/null \
    || echo "không gửi được thông báo"
}

# Chỉ đổi tài liệu, bộ Bruno hay CI thì không cần khởi động lại server.
runtime_changed() {
  ! git diff --quiet "$1" "$2" -- ':/' ':(top,exclude)docs' ':(top,exclude)bruno' ':(top,exclude).github' \
    ':(top,exclude,glob)**/*.md'
}

# Image do CI đẩy sau khi test xanh. CI đỏ thì image không bao giờ có: báo một lần sau một giờ chờ.
image_ready() {
  local target=$1 sha='' seen=0 alerted=''
  if docker pull -q "$(env_value LEARNINGE_IMAGES)/all-in-one:$target" >/dev/null 2>&1; then
    rm -f "$STATE/waiting"
    return 0
  fi
  [ ! -f "$STATE/waiting" ] || read -r sha seen alerted < "$STATE/waiting" || true
  if [ "$sha" != "$target" ]; then
    echo "$target $(date +%s)" > "$STATE/waiting"
  elif [ -z "$alerted" ] && [ $(($(date +%s) - seen)) -ge "$WAIT_ALERT_SECONDS" ]; then
    echo "$target $seen 1" > "$STATE/waiting"
    notify "chờ image ${target:0:7} quá 1 giờ: xem CI trên main"
  fi
  echo "chưa có image ${target:0:7}, chờ CI"
  return 1
}

run() {
  [ ! -e "$STATE/paused" ] || { echo "đang tạm dừng (auto-deploy.sh resume để chạy lại)"; return 0; }
  git fetch -q origin main
  local current target code
  current=$(env_value LEARNINGE_TAG)
  target=$(git rev-parse origin/main)
  [ "$current" != "$target" ] || return 0
  [ "$(cat "$STATE/failed" 2>/dev/null)" != "$target" ] || return 0
  if git cat-file -e "$current^{commit}" 2>/dev/null && ! runtime_changed "$current" "$target"; then
    return 0
  fi
  image_ready "$target" || return 0

  echo "== Tự deploy ${target:0:7} (đang chạy: ${current:0:7})"
  code=0
  ./deploy.sh "$target" || code=$?
  [ "$code" -ne 75 ] || return 0          # đang có lần deploy khác
  if [ "$code" -eq 0 ]; then
    rm -f "$STATE/failed"
    notify "đã lên bản ${target:0:7}: $(git log -1 --format=%s "$target")"
    return 0
  fi
  echo "$target" > "$STATE/failed"
  # Chưa đổi bản thì bản cũ vẫn chạy. Đã đổi mà hỏng thì quay lại một lần, rồi chờ commit mới trên main.
  if [ "$(env_value LEARNINGE_TAG)" = "$target" ] && git cat-file -e "$current^{commit}" 2>/dev/null; then
    if ./deploy.sh "$current"; then
      notify "deploy ${target:0:7} LỖI, đã quay lại ${current:0:7}. Nếu bản lỗi đã đổi lược đồ SQLite thì xem docs/VAN-HANH.md mục 2"
    else
      notify "deploy ${target:0:7} LỖI và quay lại ${current:0:7} cũng LỖI: server có thể đang ngừng, cần vào máy xem"
    fi
  else
    notify "deploy ${target:0:7} LỖI trước khi đổi bản, ${current:0:7} vẫn chạy. Xem: journalctl -u learninge-deploy"
  fi
  return 1
}

status() {
  git fetch -q origin main || true
  echo "đang chạy:  $(env_value LEARNINGE_TAG)"
  echo "main:       $(git rev-parse origin/main)"
  [ ! -e "$STATE/paused" ] || echo "TẠM DỪNG"
  [ ! -s "$STATE/failed" ] || echo "bản lỗi, không thử lại: $(cat "$STATE/failed")"
  systemctl list-timers learninge-deploy.timer --no-pager 2>/dev/null | head -2 || true
}

# Cả script nằm trong một hàm: deploy.sh đổi chính tệp này giữa chừng cũng không sao.
main() {
  cd "$(dirname "$0")"
  [ -f .env ] || { echo "chưa có deploy/.env" >&2; exit 1; }
  mkdir -p "$STATE"
  case "${1:-}" in
    run) run ;;
    pause) touch "$STATE/paused"; echo "Đã tạm dừng tự deploy" ;;
    resume) rm -f "$STATE/paused" "$STATE/failed"; echo "Đã bật lại tự deploy" ;;
    status) status ;;
    *) echo "Cách dùng: auto-deploy.sh run|pause|resume|status" >&2; exit 2 ;;
  esac
}

main "$@"
exit
