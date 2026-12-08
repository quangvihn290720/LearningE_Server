# Triển khai và vận hành

Mọi lệnh chạy ở thư mục gốc của repo, trừ khi ghi khác. Git Bash trên Windows: `export MSYS_NO_PATHCONV=1` trước,
nếu không `/backup/…` bị đổi thành đường dẫn Windows. Chạy trên máy phát triển: [README](../README.md).

## 1. Chọn cách chạy

| Cách | Tệp compose | Khi nào |
|---|---|---|
| Tách 6 dịch vụ | `deploy/docker-compose.yml` | máy phát triển, CI |
| Gộp một JVM | `deploy/docker-compose.small.yml` | VPS nhỏ (MongoDB + một JVM, khoảng 1 GB RAM) |
| Thêm TLS | thêm `-f deploy/docker-compose.tls.yml` sau một trong hai tệp trên | triển khai thật |
| Thêm trang admin | thêm `docker-compose.admin.yml` (chỉ với gộp + TLS) | VPS, bật bằng `enable-admin.sh` |

Hai cách đầu dùng chung volume dữ liệu: `down` bản cũ (không `-v`) rồi `up` bản mới. Chỉ chế độ gộp gửi được mọi tin
webhook: chế độ tách chỉ edge ra được Internet.

## 2. Triển khai lên VPS

VPS hiện tại: Azure `B2als_v2` (2 vCPU, 4 GB RAM, nâng từ `B2ats_v2` 1 GB ngày 08/12/2026), Ubuntu 24.04, chế độ
gộp sau Caddy, `api.vinhlinh-story.live`. Máy không biên dịch: mỗi lần `main` xanh, CI đẩy image
`ghcr.io/quangvihn290720/learninge/all-in-one:<commit>`.

**Một lần cho cả dự án:** sau lần đầu job `images` của CI chạy trên `main`, vào GitHub → Packages →
`learninge/all-in-one` → Package settings → đổi sang *Public* (nếu chưa), để VPS kéo image không cần đăng nhập. Image
chỉ chứa mã đã biên dịch, không có khóa.

**Máy mới (một lần):**

1. Tường lửa ở nhà cung cấp (Azure NSG): mở 80 và 443 cho mọi nơi, 22 chỉ cho IP của bạn. UFW không chặn được cổng
   Docker mở.
2. DNS: bản ghi `A` tên `api` → IP máy, **DNS only (mây xám)**. Caddy tự xin chứng chỉ.
3. Trên máy:

```bash
curl -fsSLO https://raw.githubusercontent.com/quangvihn290720/LearningE_Server/main/deploy/setup-vm.sh
less setup-vm.sh                    # đọc trước khi chạy
bash setup-vm.sh                    # Docker, swap 2 GB, tự vá bảo mật, mã nguồn ở /opt/LearningE_Server
exit                                # đăng nhập lại để dùng docker không cần sudo
cd /opt/LearningE_Server
bash deploy/gen-env.sh prod api.example.com
deploy/deploy.sh                    # kéo image, sao lưu, chạy, nạp nội dung, gọi thử qua TLS
bash deploy/install-auto-deploy.sh  # tự deploy mỗi 5 phút; --remove để gỡ
```

Sau đó thêm cron theo dõi (mục 7) và, nếu cần, trang admin (mục 4).

**Cất `deploy/.env` ở nơi an toàn ngoài máy chủ.** Mất `LEARNINGE_PSEUDONYM_KEY` thì số liệu cũ không nối được với
người dùng; mất `LEARNINGE_SERVER_KEY` thì bộ đếm khóa đăng nhập về 0; mất mật khẩu Mongo thì không vào được kho phụ.
Trong `/opt/LearningE_Server/deploy`, `docker compose …` tự dùng đúng các tệp trong `COMPOSE_FILE`, không cần `-f`.

**Tự deploy.** Mỗi lần merge vào `main`, khoảng 5–10 phút sau server lên bản mới. Chưa bật tự deploy thì sau mỗi lần
merge chạy `deploy/deploy.sh` trên máy chủ.

| Lệnh | Việc |
|---|---|
| `deploy/auto-deploy.sh status` | bản đang chạy, bản mới nhất, lần kiểm kế tiếp, bản lỗi bị bỏ qua |
| `deploy/auto-deploy.sh pause` / `resume` | tạm dừng / chạy lại |
| `journalctl -u learninge-deploy -n 50` | nhật ký |
| `deploy/deploy.sh [commit]` | lên bản mới nhất của `main` hoặc một commit, bằng tay |

- Chỉ chạy khi image đã có, tức CI trên `main` đã xanh. Chờ image quá 1 giờ thì báo kênh alert.
- Commit chỉ đổi `docs/`, `bruno/`, `.github/` hay tệp `.md` thì không khởi động lại server.
- Bản mới không lên thì tự quay lại bản trước một lần, báo, và không thử lại bản đó; commit mới trên `main` mới thử tiếp.
- `deploy.sh` sao lưu trước, dừng trước khi đụng bản đang chạy nếu chưa có image, và thoát ngay nếu đang có lần deploy
  khác.

**Quay lại bản cũ:** `deploy/auto-deploy.sh pause`, rồi `deploy/deploy.sh <commit cũ>`; xong việc thì `resume`. Nếu bản
mới đã đổi lược đồ SQLite (thêm tệp trong `db/migration`), bản cũ có thể chạy sai trên lược đồ mới: khôi phục bản sao lưu
ngay trước lần đổi (mục 8). Trước mỗi lần đổi lược đồ, dịch vụ còn tự tạo `<file>.bak-<phiên bản>` cạnh tệp SQLite:
hoàn tác lần đổi lược đồ = dừng dịch vụ, chép tệp đó đè lên `auth.db` hoặc `sync.db`, rồi chạy lại bản cũ.

**gen-env không sửa `.env` đã có.** Biến mới trong `deploy/.env.example` (ví dụ `NOTIFY_WEBHOOK_URL`, `NOTIFY_SIGNUPS`)
phải tự thêm vào `.env` trên VPS rồi `docker compose up -d`.

App bản release đặt `learninge.releaseGrpcHost` (cổng 443, luôn TLS); hiện là `api.vinhlinh-story.live`.

## 3. Caddy, TLS, Cloudflare

- `deploy/caddy/Caddyfile`: Caddy nhận `EDGE_DOMAIN` qua TLS và chuyển gRPC (h2c) tới `edge:50051`. Caddy ghi đè
  `X-Forwarded-For` bằng IP thật; `docker-compose.tls.yml` bật `EDGE_TRUST_PROXY` cho edge.
- Chứng chỉ giữ trong volume `caddy-data`. Caddy tự gia hạn; `check.sh` báo khi còn dưới 14 ngày.
- Thử Caddy trên máy cá nhân: `CADDY_TLS="tls internal"`.
- Cloudflare Tunnel **không dùng được** (không chuyển gRPC qua tên miền công khai). Mây cam thì Caddy thấy IP của
  Cloudflare, mọi người bị gộp chung ở giới hạn đăng nhập; muốn bật phải sửa Caddyfile (`trusted_proxies` là dải IP
  Cloudflare, IP lấy từ `CF-Connecting-IP`), chặn 443 từ ngoài dải đó, bật gRPC và SSL *Full (strict)*.
- Không dùng VPS (ngrok trên máy cá nhân): chạy `docker-compose.yml` và đặt `EDGE_TRUST_PROXY=true`, nếu không mọi
  người bị tính chung một IP.

## 4. Bật trang admin

Trang `admin.<tên miền>` để nhóm dev sửa bộ từ và đề thi; cách dùng ở [CONTENT.md](CONTENT.md). Chạy trong JVM gộp, cổng
8090 không publish ra máy chủ, chỉ Caddy gọi được.

1. DNS: bản ghi `A` tên `admin` → IP máy, **DNS only (mây xám)**.
2. GitHub → Settings → Developer settings → **Fine-grained tokens**: chỉ repo `LearningE_Server`; quyền **Contents** và
   **Pull requests**: Read and write, không gì khác; hạn tối đa 1 năm, đặt nhắc gia hạn.
3. Trên máy chủ:

```bash
cd /opt/LearningE_Server/deploy
./enable-admin.sh admin.example.com      # hỏi token (không hiện khi gõ) và tài khoản đầu tiên
./admin-user.sh tuan                     # thêm hoặc đổi mật khẩu; ./admin-user.sh tuan --remove để bỏ
```

- Mật khẩu băm bcrypt trong `deploy/admin-users` (không lên Git, quyền 644). Thêm, đổi, bỏ người có tác dụng ngay;
  đổi mật khẩu hoặc bỏ người thì phiên cũ hết hiệu lực.
- Phiên là cookie ký số 7 ngày. Sai mật khẩu 5 lần trong một phút thì IP đó phải chờ; hơn 10 lần sai trong 10 phút
  (toàn trang) thì báo kênh alert.
- Caddy gửi kèm `LEARNINGE_ADMIN_PROXY_TOKEN`; gọi thẳng 8090 thiếu khóa thì bị từ chối. Đổi khóa là đăng xuất mọi người.
- "Đưa lên app" merge PR `content/admin` khi CI xanh, **không cần ai duyệt**; muốn duyệt thì merge tay trên GitHub.
- Lộ token GitHub: thu hồi trên GitHub, tạo token mới, sửa `LEARNINGE_ADMIN_GITHUB_TOKEN` trong `deploy/.env`, rồi
  `docker compose up -d`.
- Ai đăng nhập, lưu, đưa lên lúc nào: `docker compose logs edge | grep admin_`.
- Tắt trang: bỏ `:docker-compose.admin.yml` khỏi `COMPOSE_FILE` trong `deploy/.env`, rồi
  `docker compose up -d --remove-orphans`.

## 5. Biến môi trường

Tạo `deploy/.env` bằng `deploy/gen-env.ps1` (Windows) hoặc `bash deploy/gen-env.sh [prod <tên miền>]`; tên biến ở
`deploy/.env.example`. Mặc định của từng dịch vụ ở `<dịch vụ>/src/main/resources/<dịch vụ>.yml` và
`common/src/main/resources/learninge-defaults.yml`. Không commit `.env`.

| Biến | Ai dùng | Ghi chú |
|---|---|---|
| `APP_ENV` | mọi dịch vụ | `dev` hoặc `prod` |
| `LEARNINGE_INTERNAL_TOKEN` | mọi dịch vụ | ≥ 32 ký tự; thiếu thì không khởi động |
| `LEARNINGE_SERVER_KEY` | auth | base64 ≥ 32 byte; bắt buộc khi `APP_ENV=prod` |
| `LEARNINGE_PSEUDONYM_KEY` | auth, sync | base64 ≥ 32 byte, **phải giống nhau** ở hai dịch vụ |
| `MONGO_ROOT_PASSWORD`, `MONGO_CONTENT_PASSWORD`, `MONGO_GAME_PASSWORD`, `MONGO_INSIGHT_PASSWORD` | compose | mỗi dịch vụ Mongo một user riêng |
| `LEARNINGE_MONGO_URI`, `LEARNINGE_MONGO_DB` | content, gamification, insight | compose tự đặt |
| `AUTH_DB_PATH`, `SYNC_DB_PATH` | auth, sync | phải nằm trên volume bền vững |
| `LEARNINGE_BACKUP_DIR`, `LEARNINGE_BACKUP_INTERVAL_HOURS`, `LEARNINGE_BACKUP_KEEP` | auth, sync | sao lưu tự động; mặc định compose: `/backup`, 24 giờ, giữ 14 bản |
| `TOKEN_TTL_DAYS`, `TOKEN_MAX_AGE_DAYS` | auth | 30 ngày không dùng thì hết phiên; tối đa 180 ngày |
| `LISTEN_HOST`, `LISTEN_PORT` | mọi dịch vụ | mặc định loopback |
| `EDGE_TRUST_PROXY`, `EDGE_TRUSTED_PROXIES`, `EDGE_CLIENT_IP_HEADER` | edge | **bật khi đứng sau proxy/tunnel**, nếu không mọi người dùng chung một IP và chặn lẫn nhau |
| `EDGE_MIN_CLIENT` | edge | phiên bản app thấp nhất được gọi (`x-client-version`) |
| `LEARNINGE_GRPC_REFLECTION` | edge | `true` chỉ khi dev, để dùng grpcurl |
| `LOG_FORMAT`, `LOG_LEVEL` | compose, mọi dịch vụ | `logstash` = log JSON |
| `EDGE_DOMAIN` | Caddy | tên miền API, với `docker-compose.tls.yml` |
| `CADDY_TLS` | Caddy | `tls internal` để thử trên máy cá nhân; trống trên VPS |
| `COMPOSE_FILE` | compose trong `deploy/` | `gen-env.sh prod` ghi; `enable-admin.sh` thêm tệp admin |
| `LEARNINGE_IMAGES`, `LEARNINGE_TAG` | compose | kho image và commit đang chạy; `gen-env.sh prod` và `deploy.sh` tự ghi |
| `ADMIN_DOMAIN`, `LEARNINGE_ADMIN_GITHUB_TOKEN`, `LEARNINGE_ADMIN_PROXY_TOKEN` | admin, Caddy | `enable-admin.sh` điền |
| `LEARNINGE_ADMIN_REPO` | admin | mặc định `quangvihn290720/LearningE_Server` |
| `ALERT_WEBHOOK_URL` | mọi dịch vụ, script | kênh lỗi và bảo mật (mục 7); trống thì không gửi |
| `NOTIFY_WEBHOOK_URL` | mọi dịch vụ, script | kênh tin để đọc; trống thì dùng `ALERT_WEBHOOK_URL` |
| `NOTIFY_SIGNUPS` | insight | `on` (hoặc `true`, `yes`, `1`): báo tài khoản mới; mặc định `off` |
| `LEARNINGE_DEMO_SEED`, `LEARNINGE_DEMO_PASSWORD` | edge | chỉ cho `--ops=demo-seed` (mục 6) |
| `NVD_API_KEY` | Gradle | cho `dependencyCheckAggregate` |

Ngưỡng tin trong Spring: `learninge.notify.login-failures` (mặc định 20) và `learninge.notify.admin-login-failures` (10).

## 6. Lệnh vận hành

Lệnh chạy bằng chính image của dịch vụ, không mở cổng.

**Chế độ tách** (`C="docker compose -f deploy/docker-compose.yml"`):

| Việc | Lệnh |
|---|---|
| Nạp nội dung | `$C run --rm content --ops=import --dir=/content-data` |
| Dựng lại bảng xếp hạng | `$C run --rm gamification --ops=rebuild` (thêm `--clean` sau khi khôi phục) |
| Sao lưu ngay | `$C run --rm auth --ops=backup --out=/backup` (tương tự `sync`) |
| Báo cáo số liệu, độ trễ, lỗi từng RPC (HTML) | `$C run --rm -T insight --ops=report --days=30 > report.html` |
| Bản tin một ngày | `$C run --rm -T insight --ops=digest --date=2026-12-07` |
| Hàng đợi sự kiện, sự kiện "chết" | `$C run --rm -T sync --ops=outbox-list` (và `auth`) |
| Cho sự kiện "chết" chạy lại | `$C run --rm sync --ops=outbox-requeue --all-dead` hoặc `--event-id=<id>` |
| Tài khoản demo | `$C run --rm -e LEARNINGE_DEMO_SEED=true -e LEARNINGE_DEMO_PASSWORD='<mật khẩu>' edge --ops=demo-seed` |
| Một lời gọi cụ thể | `$C logs edge \| grep <request_id>` |

`demo-seed` tạo `demo1@learninge.test`, `demo2@learninge.test` và 8 người học giả cho bảng xếp hạng, đi qua đúng RPC
như app. Chạy lại thì bỏ qua người đã có. `APP_ENV=prod` phải thêm `--confirm-prod`.

**Chế độ gộp (VPS).** Cùng lệnh, chạy trong container `edge` đang có, thêm `--only=<dịch vụ>`. Mỗi lệnh khởi động JVM
thứ hai (`-Xmx128m`) trong container (giới hạn 800 MB, JVM chính `-Xmx384m`): chạy lúc vắng, không chạy khi đang deploy.

```bash
cd /opt/LearningE_Server/deploy
ops() { docker compose exec -T -e JAVA_TOOL_OPTIONS="-Xmx128m -Dorg.sqlite.tmpdir=/app/native -Dio.netty.native.workdir=/app/native" \
  edge java org.springframework.boot.loader.launch.JarLauncher "$@"; }
ops --only=content --ops=import --dir=/content-data
ops --only=gamification --ops=rebuild
ops --only=auth --ops=outbox-list
```

## 7. Theo dõi và tin cho nhóm dev

Hai kênh webhook (Discord, Slack), đặt trong `deploy/.env`. Không URL nào thì không gửi gì và không mở luồng gửi.

| Kênh | Biến | Gửi gì |
|---|---|---|
| alert | `ALERT_WEBHOOK_URL` | `check.sh`; deploy lỗi; chờ image quá 1 giờ; nạp nội dung lỗi; tài khoản bị khóa; hơn 20 lần sai mật khẩu trong 10 phút cả hệ thống; hơn 10 lần đăng nhập admin sai trong 10 phút |
| notify | `NOTIFY_WEBHOOK_URL` (trống thì dùng alert) | bản tin 08:00; tài khoản mới (khi `NOTIFY_SIGNUPS=on`); `content_version` mới; "Đưa lên app" xong hoặc lỗi; tự deploy đã lên bản |

Luật chung:

- Tin alert mở đầu bằng `🚨 [Cảnh báo]`, tin notify bằng `📢 [Tin]`, nên vẫn phân biệt được khi hai kênh dùng
  chung một URL.
- Chỉ số đếm: không email, nickname, tên hiển thị, IP, mã băm người dùng. Bộ lọc còn che email, IPv4, IPv6, UUID,
  chuỗi hex dài phòng khi lọt vào.
- Tối đa một tin mỗi loại trong 10 phút. Webhook lỗi thì ghi log WARN và bỏ qua.
- Sự kiện cũ hơn 30 phút không báo; lần sai mật khẩu cũ hơn 2 phút không tính vào đợt dồn dập.
- `NOTIFY_SIGNUPS=on` gộp 30 phút một tin, ví dụ "+3 tài khoản mới trong 30 phút (hôm nay: 12)". Chỉ bật khi UAT, demo.

**Cron trên VPS** (`crontab -e`):

```
*/10 * * * * /opt/LearningE_Server/deploy/check.sh >/dev/null
0 1 * * * /opt/LearningE_Server/deploy/digest.sh >/dev/null    # 08:00 giờ VN khi máy chạy UTC (kiểm: timedatectl)
```

**`deploy/check.sh`** kiểm container, dòng ERROR trong log, hàng đợi outbox dồn theo từng đích, outbox phải thử lại,
tuổi bản sao lưu (26 giờ), đĩa, RAM + swap, hạn chứng chỉ TLS. In vấn đề và thoát 1; chỉ gửi khi tình trạng **đổi**.
Hàng đợi đọc từ log của dịch vụ: `outbox_retry` (gửi lỗi phải thử lại, tối đa một dòng mỗi phút mỗi đích) và
`outbox_pending` (mỗi phút, khi sự kiện cũ nhất chờ quá 5 phút hoặc hàng đợi quá 10.000 dòng).
Báo lại khi chứng chỉ còn 14, 7, 3, 1 ngày và khi hết hạn; đĩa báo lại mỗi 5% (85, 90, 95…). Kiểm TLS chỉ khi có
container caddy và `CADDY_TLS` trống. Thiếu `MemAvailable` thì bỏ qua RAM. Biến lấy từ môi trường trước, rồi
`deploy/.env` (bỏ nháy và `\r` cuối dòng như Compose).

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `CHECK_SINCE` | `10m` | đọc log trong khoảng này |
| `CHECK_STATE_FILE` | `${TMPDIR:-/tmp}/learninge-check.state` | nhớ tình trạng lần trước |
| `CHECK_DISK_PERCENT` | `85` | ngưỡng đĩa đã dùng |
| `CHECK_MEMINFO` | `/proc/meminfo` | nguồn số liệu RAM |
| `CHECK_MEM_MIN_MB` | `256` | RAM trống + swap trống thấp hơn thì báo |
| `CHECK_TLS_DAYS` | `14` | chứng chỉ còn ít ngày hơn thì báo |
| `CHECK_TLS_ADDRESS` | `127.0.0.1:443` | nơi đọc chứng chỉ |
| `CHECK_TLS_DOMAINS` | `EDGE_DOMAIN`, thêm `ADMIN_DOMAIN` khi `COMPOSE_FILE` có `docker-compose.admin.yml` | tên miền cần kiểm |
| `COMPOSE_PROJECT_NAME` | `learninge` | project compose |
| `NOTIFY_ENV_FILE` | `deploy/.env` | tệp env đọc webhook |

**`deploy/digest.sh`** chạy `--only=insight --ops=digest` trong `edge` (thêm `--date=YYYY-MM-DD` cho một ngày; mặc định
hôm qua theo giờ VN), in ra rồi gửi kênh notify. Gồm: tài khoản mới, đã xóa, người học hoạt động, thẻ đã ôn, quiz, đề
thi, XP, sai mật khẩu, khóa, lỗi RPC phía server. Như mọi lệnh ops ở chế độ gộp, nó khởi động JVM thứ hai: đừng chạy
khi đang deploy.

**`deploy/notify.sh`** gửi một tin bằng tay: `deploy/notify.sh alert "thử"` hoặc `deploy/notify.sh notify "…"`. Các
script khác source tệp này (`notify_send`, `env_file_value`).

**Log:** JSON (`LOG_FORMAT=logstash`), lọc theo `request_id`. Mỗi container giữ tối đa 30 MB (10 MB × 3 tệp) nên
log cũ tự mất; cần giữ thì chép ra tệp sớm (`docker compose logs edge > edge.log`).

**Thử:** `bash deploy/check-test.sh` (CI cũng chạy), `./gradlew build`, rồi `deploy/notify.sh alert "thử"` trên VPS.

**MongoDB "unhealthy"** (máy 1 GB thiếu RAM làm kiểm sức khỏe chậm): API, đăng nhập, đồng bộ và trang admin vẫn chạy;
nội dung và bảng xếp hạng có thể tạm báo không dùng được. Xử lý: `cd deploy && docker compose restart mongo`.

## 8. Sao lưu và khôi phục

`auth` và `sync` tự sao lưu mỗi ngày vào volume riêng, giữ 14 bản; mỗi bản được kiểm trước khi mang tên chính thức.
`deploy.sh` cũng tạo một bản trước mỗi lần deploy. MongoDB không cần sao lưu: nội dung nạp lại từ `content-data`, bảng
xếp hạng dựng lại từ SQLite; chỉ mất nhật ký và số liệu của `insight`.

Các bản này nằm **trên cùng máy**: xóa nhầm VM là mất cả dữ liệu lẫn bản sao lưu. Có sẵn script kéo về máy Windows
(kiểm mã băm, giữ 30 lần; tệp chứa email và mật khẩu đã băm, giữ như bí mật). Nhóm đã quyết **không** chép
bản sao lưu về máy cá nhân và chấp nhận rủi ro trên; script để sẵn nếu đổi ý:

```powershell
powershell -ExecutionPolicy Bypass -File deploy/pull-backup.ps1 -Server <user>@api.example.com -Destination D:\LearningE-backup
```

**Khôi phục** (chế độ tách; lệnh từ chối nếu dịch vụ còn chạy hoặc bản sao lưu hỏng, kho đang dùng giữ lại với đuôi
`.before-restore-…`):

```bash
$C exec sync ls /backup
$C stop sync
$C run --rm --no-deps sync --ops=restore --from=/backup/sync-20261124-111650.db
$C up -d --wait
$C run --rm auth --ops=outbox-replay --destination=sync
$C run --rm gamification --ops=rebuild --clean
```

Chế độ gộp (VPS, trong `/opt/LearningE_Server/deploy`, hàm `ops` ở mục 6):

```bash
docker compose stop edge
docker compose run --rm --no-deps edge --only=sync --ops=restore --from=/backup/sync-….db
docker compose up -d --wait
ops --only=auth --ops=outbox-replay --destination=sync
ops --only=gamification --ops=rebuild --clean
```

Khôi phục `auth` làm tương tự (`--only=auth`), bỏ bước `outbox-replay`.

| Kho | Sau khi khôi phục |
|---|---|
| `sync` | `data_epoch` đổi nên app tự kéo lại từ đầu và đẩy lại phần server đã mất. XP cũ hơn 7 ngày được đẩy lại tính 0 điểm, nên đừng khôi phục bản cũ hơn một tuần |
| `auth` | Mọi máy phải đăng nhập lại. Tài khoản tạo sau bản sao lưu bị mất; tài khoản đã xóa sau bản sao lưu sống lại (đồng bộ vẫn bị từ chối): phải xóa lại |
| Cả hai | Nên lấy hai bản cùng thời điểm |

Diễn tập khôi phục ít nhất một lần trước buổi chấm, trên một bản sao: thêm `-p learninge-thu` vào lệnh compose.

## 9. Sự cố thường gặp

| Triệu chứng | Cách xử lý |
|---|---|
| Mọi người bị chặn đăng nhập cùng lúc | Edge đứng sau proxy mà `EDGE_TRUST_PROXY=false`, hoặc Cloudflare mây cam (mục 3) |
| `deploy.sh`: "không gọi được https://…" | Kiểm DNS, cổng 80/443, `docker compose logs caddy` |
| `deploy.sh`: "deploy/.env không phải bản prod" | Tạo lại bằng `bash deploy/gen-env.sh prod <tên miền>` (giữ khóa cũ nếu đã có dữ liệu) |
| Tự deploy không chạy bản mới | `deploy/auto-deploy.sh status`: đang `pause`, CI chưa xanh, hoặc commit đó từng lỗi (`resume` để thử lại) |
| Bản mới lên rồi lỗi, bản cũ không chạy | Lược đồ SQLite đã đổi: khôi phục bản sao lưu trước lần deploy (mục 2, 8) |
| MongoDB "unhealthy" | `cd deploy && docker compose restart mongo`; lặp lại thường xuyên thì máy thiếu RAM |
| Không nhận tin webhook | Kiểm URL trong `deploy/.env` (VPS cũ phải tự thêm `NOTIFY_WEBHOOK_URL`); `deploy/notify.sh alert "thử"`; chế độ tách không gửi được tin của insight, content |
| `check.sh` báo hàng đợi outbox dồn (`outbox_pending`, `outbox_retry`) | `ops --only=sync --ops=outbox-list` (và `auth`); sửa lỗi rồi `--ops=outbox-requeue --all-dead` |
| Cần log cũ hơn mà không còn | Log mỗi container tối đa 30 MB (10 MB × 3 tệp, `docker-compose.yml`): lưu log ra tệp sớm khi điều tra |
| Trang admin: "Server chưa có quyền ghi lên GitHub" | Token hết hạn hoặc thiếu quyền: tạo token mới (mục 4) |
| Build dừng "Dependency verification failed" | `./gradlew --write-verification-metadata sha256 build` (README) |
