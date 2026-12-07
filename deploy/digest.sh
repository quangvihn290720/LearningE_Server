#!/usr/bin/env bash
# Bản tin hằng ngày cho nhóm dev (kênh NOTIFY_WEBHOOK_URL, thiếu thì ALERT_WEBHOOK_URL), chế độ gộp trên VPS.
# Cron 08:00 giờ Việt Nam; máy chủ để giờ UTC (xem: timedatectl) thì là 01:00:
#   0 1 * * * /opt/LearningE_Server/deploy/digest.sh >/dev/null
#   deploy/digest.sh --date=2026-12-06     một ngày cụ thể (mặc định hôm qua)
# Chỉ số đếm (tài khoản mới, đã xóa, người học hoạt động, thẻ, quiz, XP, sai mật khẩu, lỗi máy chủ).
set -euo pipefail
cd "$(dirname "$0")"
docker compose exec -T \
  -e JAVA_TOOL_OPTIONS="-Xmx128m -Dorg.sqlite.tmpdir=/app/native -Dio.netty.native.workdir=/app/native" \
  edge java org.springframework.boot.loader.launch.JarLauncher --only=insight --ops=digest "$@"
