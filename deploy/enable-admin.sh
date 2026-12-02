#!/usr/bin/env bash
# Bật trang admin nội dung trên VPS (một lần). Cần bản ghi DNS admin.<tên miền> trỏ về máy, mây xám.
#   deploy/enable-admin.sh admin.example.com
# Hỏi token GitHub fine-grained (chỉ repo này; Contents và Pull requests: Read and write) và tài khoản đầu tiên.
set -euo pipefail

set_value() {
  if grep -q "^$1=" .env; then
    sed -i "s|^$1=.*|$1=$2|" .env
  else
    printf '%s=%s\n' "$1" "$2" >> .env
  fi
}

env_value() {
  sed -n "s/^$1=//p" .env | tail -1
}

main() {
  cd "$(dirname "$0")"
  local domain=${1:-} token user files
  [[ "$domain" =~ ^([a-z0-9-]+\.)+[a-z]{2,}$ ]] || { echo "Cách dùng: enable-admin.sh admin.example.com"; exit 1; }
  [ -f .env ] && [ -n "$(env_value COMPOSE_FILE)" ] || { echo "Chưa có deploy/.env bản prod"; exit 1; }
  umask 077

  set_value ADMIN_DOMAIN "$domain"
  [ -n "$(env_value LEARNINGE_ADMIN_PROXY_TOKEN)" ] || set_value LEARNINGE_ADMIN_PROXY_TOKEN "$(openssl rand -hex 32)"
  if [ -z "$(env_value LEARNINGE_ADMIN_GITHUB_TOKEN)" ]; then
    read -rsp "Token GitHub (không hiện khi gõ): " token; echo
    [[ "$token" =~ ^github_pat_[A-Za-z0-9_]+$ ]] || { echo "Cần token fine-grained, bắt đầu bằng github_pat_"; exit 1; }
    set_value LEARNINGE_ADMIN_GITHUB_TOKEN "$token"
  fi
  files=$(env_value COMPOSE_FILE)
  [[ ":$files:" == *":docker-compose.admin.yml:"* ]] || set_value COMPOSE_FILE "$files:docker-compose.admin.yml"
  trap 'set_value COMPOSE_FILE "$files"; echo "Chưa bật được, đã trả COMPOSE_FILE về như cũ"' ERR

  if [ ! -s admin-users ]; then
    read -rp "Tên tài khoản admin đầu tiên (vd vinh): " user
    ./admin-user.sh "$user"
  fi
  # Kiểm cấu hình bằng đúng container Caddy trước: Caddy hỏng thì app cũng mất kết nối.
  docker compose run --rm --no-deps -T caddy caddy validate --config /etc/caddy/Caddyfile >/dev/null
  docker compose up -d --no-build --wait --wait-timeout 300
  trap - ERR
  echo "Xong: https://$domain (đợi Caddy xin chứng chỉ khoảng một phút)"
}

main "$@"
