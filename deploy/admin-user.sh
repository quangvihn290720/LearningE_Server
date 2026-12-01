#!/usr/bin/env bash
# Thêm hoặc đổi mật khẩu một tài khoản trang admin; bỏ bằng --remove. Mỗi dev một tài khoản.
#   deploy/admin-user.sh vinh
#   deploy/admin-user.sh vinh --remove
set -euo pipefail

CADDY_IMAGE=caddy:2.10.2@sha256:c3d7ee5d2b11f9dc54f947f68a734c84e9c9666c92c88a7f30b9cba5da182adb

main() {
  cd "$(dirname "$0")"
  local name=${1:-} users=admin-users hash password again
  [[ "$name" =~ ^[a-z][a-z0-9_]{1,30}$ ]] || { echo "Cách dùng: admin-user.sh <tên: chữ thường, số, _> [--remove]"; exit 1; }
  umask 077
  touch "$users"
  if [ "${2:-}" = --remove ]; then
    grep -v "^$name " "$users" > "$users.tmp" || true
    mv "$users.tmp" "$users"
  else
    read -rsp "Mật khẩu cho $name (ít nhất 12 ký tự): " password; echo
    read -rsp "Nhập lại: " again; echo
    [ "$password" = "$again" ] || { echo "Hai lần nhập khác nhau"; exit 1; }
    [ "${#password}" -ge 12 ] || { echo "Mật khẩu quá ngắn"; exit 1; }
    # Qua stdin để mật khẩu không hiện trong danh sách tiến trình.
    hash=$(printf '%s\n' "$password" | docker run --rm -i "$CADDY_IMAGE" caddy hash-password)
    grep -v "^$name " "$users" > "$users.tmp" || true
    printf '%s %s\n' "$name" "$hash" >> "$users.tmp"
    mv "$users.tmp" "$users"
  fi
  # Caddy tắt API quản trị nên đọc lại tài khoản bằng cách khởi động lại (vài giây).
  if [ -n "$(docker compose ps -q caddy 2>/dev/null)" ]; then
    docker compose restart caddy >/dev/null
  fi
  echo "Tài khoản admin: $(cut -d' ' -f1 "$users" | tr '\n' ' ')"
}

main "$@"
