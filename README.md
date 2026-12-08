# LearningE Server

Máy chủ của app học tiếng Anh [LearningE](https://github.com/at1308033-sketch/LearningE_app): tài khoản, đồng bộ
offline-first, nội dung học, XP và bảng xếp hạng tuần. Viết bằng **Java 21 + Spring Boot 4**, app gọi vào bằng gRPC.

## Các module

| Module | Việc | Lưu ở |
|---|---|---|
| `proto` | Hợp đồng gRPC (app và nội bộ) | không lưu gì |
| `common` | Hạ tầng chung: interceptor, SQLite, outbox, Mongo, tin cho nhóm dev | không lưu gì |
| `edge` | Cổng duy nhất mở ra ngoài (`:50051`): xác thực token, giới hạn tần suất, chuyển tiếp | bộ nhớ (cache token, bộ đếm) |
| `auth` | Tài khoản, đăng nhập, phiên | SQLite `auth.db` |
| `sync` | Đồng bộ dữ liệu học, XP, chuỗi ngày | SQLite `sync.db` |
| `content` | Nạp và phát nội dung học từ `content-data/` | MongoDB |
| `gamification` | XP tuần, bảng xếp hạng | MongoDB |
| `insight` | Số liệu, báo cáo, bản tin cho nhóm dev | MongoDB |
| `admin` | Trang web sửa nội dung học, lưu bằng PR | Git (`content-data/` qua GitHub) |
| `all-in-one` | Chạy cả 6 dịch vụ trong một JVM (thêm admin khi có token GitHub) | như từng dịch vụ |

SQLite là nguồn sự thật. MongoDB là kho phụ, dựng lại được. Chi tiết: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Chạy nhanh

**Docker Compose (giống lúc demo).** Cần Docker Desktop.

```powershell
powershell -ExecutionPolicy Bypass -File deploy/gen-env.ps1        # một lần: sinh khóa vào deploy/.env
docker compose -f deploy/docker-compose.yml up --build -d --wait
docker compose -f deploy/docker-compose.yml run --rm content --ops=import --dir=/content-data
```

Emulator Android gọi `10.0.2.2:50051` (không TLS, chỉ bản debug). Dừng: `docker compose -f deploy/docker-compose.yml down`
(thêm `-v` để xóa dữ liệu).

**Một JVM, để phát triển.** Cần JDK 17 trở lên để chạy Gradle (Gradle tự tải JDK 21) và một MongoDB.

```powershell
docker run -d --name learninge-mongo -p 127.0.0.1:27017:27017 mongo:8.0.38
./gradlew :all-in-one:bootRun --args=--all
```

Không có Mongo thì đăng ký, đăng nhập, đồng bộ vẫn chạy; bảng xếp hạng và nội dung trả `UNAVAILABLE`.

**Gọi thử bằng Bruno ≥ 4.3:** Open Collection → thư mục [bruno/](bruno), chọn môi trường `Local` hoặc `VPS`, điền
biến rồi chạy [Auth/Login](bruno/Auth/Login.bru) (chưa có tài khoản thì chạy `Auth/Register` trước). Đổi proto thì chép
lại `proto/src/main/proto/learninge/app` vào `bruno/protos/learninge/app`.

## Kiểm thử

```powershell
./gradlew build                    # biên dịch, định dạng, toàn bộ test (cần Docker cho MongoDB)
./gradlew :sync:test               # một module
./gradlew spotlessApply            # sửa định dạng
./gradlew jacocoTestReport         # độ phủ: */build/reports/jacoco (gói domain phải ≥ 80% nhánh)
./gradlew dependencyCheckAggregate # quét lỗ hổng, cần biến NVD_API_KEY
bash deploy/check-test.sh          # test check.sh, notify.sh (không cần Docker)
```

Test chạy dịch vụ thật: Spring + Netty trên cổng ngẫu nhiên, SQLite thật, MongoDB thật (Testcontainers), đồng hồ giả.
Test không bao giờ gửi webhook (Gradle xóa `ALERT_WEBHOOK_URL`, `NOTIFY_WEBHOOK_URL`).

Thêm hoặc nâng thư viện thì cập nhật mã băm, nếu không build dừng với "Dependency verification failed":
`./gradlew --write-verification-metadata sha256 build`. Lệnh chỉ ghi tệp của hệ điều hành đang chạy; nâng `protoc`
thì thêm cả bản `linux-x86_64` cho CI và Docker.

## Tài liệu

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): module, luồng dữ liệu, quy tắc code, tìm code ở đâu.
- [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md): biến môi trường, VPS, Caddy, trang admin, sao lưu, theo dõi, sự cố.
- [docs/CONTENT.md](docs/CONTENT.md): thêm, sửa bộ từ và đề thi (trang admin, CSV, dòng lệnh), đưa lên app.
- [docs/TRANG-THAI.md](docs/TRANG-THAI.md): việc còn mở của cả app lẫn server.

## Quy ước làm việc

- `main` luôn chạy được. Nhánh `feat/…`, `fix/…`, `docs/…`; PR cần CI xanh và một người review.
- Commit: `feat(auth): …`, `fix(sync): …`, `test: …`, `docs: …`. Người viết phải tự giải thích được luồng code.
- Trước khi mở PR: `./gradlew spotlessApply build` xanh, có test cho quy tắc mới (mã BR/TC trong tên hoặc chú thích).
- Định dạng: kiểu mặc định của IntelliJ IDEA (Ctrl+Alt+L), ghi trong `.editorconfig`.
- Đổi `.proto`: chỉ **thêm** (trường số mới, RPC mới, giá trị enum mới); không đổi số, kiểu, tên, nghĩa; xóa thì
  `reserved`. Sau khi merge, ở repo app chạy `tools/sync-proto.ps1`; nhớ chép sang `bruno/protos` (CI kiểm).
- Đổi lược đồ SQLite: thêm tệp `V00N__mo_ta.sql`, không sửa tệp đã chạy. MongoDB: sửa
  `resources/mongo/<dịch vụ>/<collection>.schema.json`, dữ liệu cũ khác kiểu thì thêm bước chuyển đổi.
- Đổi nội dung học: theo [docs/CONTENT.md](docs/CONTENT.md), commit `content.lock` cùng nội dung.
- Quy tắc viết code: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) mục 6.
