#!/usr/bin/env bash
# Thêm hoặc đổi mật khẩu một tài khoản trang admin; bỏ bằng --remove. Mỗi dev một tài khoản.
#   deploy/admin-user.sh vinh
#   deploy/admin-user.sh vinh --remove
# Trang admin đọc lại tệp ngay khi nó đổi: không cần khởi động lại. Đổi mật khẩu hoặc bỏ người thì phiên đăng nhập
# của người đó hết hiệu lực luôn.
set -euo pipefail

CADDY_IMAGE=caddy:2.10.2@sha256:c3d7ee5d2b11f9dc54f947f68a734c84e9c9666c92c88a7f30b9cba5da182adb

main() {
  cd "$(dirname "$0")"
  local name=${1:-} users=admin-users hash password again lines
  [[ "$name" =~ ^[a-z][a-z0-9_]{1,30}$ ]] || { echo "Cách dùng: admin-user.sh <tên: chữ thường, số, _> [--remove]"; exit 1; }
  touch "$users"
  lines=$(grep -v "^$name " "$users" || true)
  if [ "${2:-}" != --remove ]; then
    read -rsp "Mật khẩu cho $name (ít nhất 12 ký tự): " password; echo
    read -rsp "Nhập lại: " again; echo
    [ "$password" = "$again" ] || { echo "Hai lần nhập khác nhau"; exit 1; }
    [ "${#password}" -ge 12 ] || { echo "Mật khẩu quá ngắn"; exit 1; }
    # Qua stdin để mật khẩu không hiện trong danh sách tiến trình. Caddy chỉ dùng để băm bcrypt.
    hash=$(printf '%s\n' "$password" | docker run --rm -i "$CADDY_IMAGE" caddy hash-password)
    # shellcheck disable=SC2016  # "$2" là tiền tố của mã băm bcrypt, không phải biến
    [[ "$hash" == '$2'* ]] || { echo "Không băm được mật khẩu"; exit 1; }
    lines=$(printf '%s\n%s %s' "$lines" "$name" "$hash" | sed '/^$/d')
  fi
  # Ghi đè tại chỗ, không thay tệp: container gắn đúng tệp này và sẽ không thấy tệp mới nếu đổi inode.
  printf '%s\n' "$lines" | sed '/^$/d' > "$users"
  # Trang admin chạy bằng user khác trong container: phải đọc được. Tệp chỉ có mật khẩu đã băm bcrypt.
  chmod 644 "$users"
  echo "Tài khoản admin: $(cut -d' ' -f1 "$users" | tr '\n' ' ')"
}

main "$@"
