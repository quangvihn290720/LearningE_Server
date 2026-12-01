#!/usr/bin/env bash
# Cài hẹn giờ systemd chạy auto-deploy.sh mỗi 5 phút, bằng người dùng đang đăng nhập. Chạy lại được nhiều lần.
#   bash deploy/install-auto-deploy.sh            cài hoặc cập nhật
#   bash deploy/install-auto-deploy.sh --remove   gỡ
set -euo pipefail

main() {
  [ "$(id -u)" -ne 0 ] || { echo "Chạy bằng người dùng thường, script tự gọi sudo"; exit 1; }
  local repo user units=/etc/systemd/system
  repo=$(cd "$(dirname "$0")/.." && pwd)
  user=$(id -un)
  if [ "${1:-}" = --remove ]; then
    sudo systemctl disable --now learninge-deploy.timer 2>/dev/null || true
    sudo rm -f "$units/learninge-deploy.service" "$units/learninge-deploy.timer"
    sudo systemctl daemon-reload
    echo "Đã gỡ tự deploy"
    return
  fi
  [ -f "$repo/deploy/.env" ] || { echo "Chưa có deploy/.env: chạy gen-env.sh prod và deploy.sh trước"; exit 1; }
  id -nG "$user" | grep -qw docker || { echo "$user chưa thuộc nhóm docker"; exit 1; }

  sudo tee "$units/learninge-deploy.service" >/dev/null <<EOF
[Unit]
Description=LearningE: tự deploy bản mới của main
After=docker.service network-online.target
Wants=network-online.target

[Service]
Type=oneshot
User=$user
ExecStart=$repo/deploy/auto-deploy.sh run
TimeoutStartSec=25min
Nice=5
EOF
  sudo tee "$units/learninge-deploy.timer" >/dev/null <<EOF
[Unit]
Description=LearningE: kiểm main mỗi 5 phút

[Timer]
OnBootSec=3min
OnUnitActiveSec=5min

[Install]
WantedBy=timers.target
EOF
  sudo systemctl daemon-reload
  sudo systemctl enable --now learninge-deploy.timer
  echo "Đã bật tự deploy. Xem: deploy/auto-deploy.sh status, journalctl -u learninge-deploy"
}

main "$@"
