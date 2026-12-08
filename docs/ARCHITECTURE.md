# Kiến trúc LearningE Server

Đọc 10 phút để biết server chia thế nào, dữ liệu đi đâu và tìm code ở đâu. Cài đặt và vận hành:
[DEPLOYMENT.md](DEPLOYMENT.md). Nội dung học: [CONTENT.md](CONTENT.md).

## 1. Bức tranh chung

```mermaid
flowchart LR
  APP["App Android"] -->|gRPC :50051| EDGE["edge<br/>token, giới hạn tần suất"]
  EDGE --> AUTH["auth<br/>auth.db"]
  EDGE --> SYNC["sync<br/>sync.db"]
  EDGE --> CONTENT["content<br/>MongoDB"]
  EDGE --> GAME["gamification<br/>MongoDB"]
  AUTH -->|outbox| SYNC
  AUTH -->|outbox| GAME
  AUTH -->|outbox| INSIGHT["insight<br/>MongoDB"]
  SYNC -->|outbox| GAME
  SYNC -->|outbox| INSIGHT
  DATA["content-data/ (Git)"] -->|--ops=import| CONTENT
  ADMIN["admin<br/>trang web"] -->|PR content/admin| DATA
```

- **Sáu dịch vụ gRPC** (`edge auth sync content gamification insight`) không phụ thuộc nhau, chỉ gọi nhau qua stub.
  Hợp đồng nằm ở `proto`, hạ tầng chung ở `common`.
- **Chỉ edge mở ra ngoài.** Dịch vụ nội bộ kiểm khóa `x-internal-auth` trước mọi thứ khác.
- **SQLite là nguồn sự thật** (tài khoản, tiến độ học). **MongoDB là kho phụ** dựng lại được: nội dung nạp lại từ
  `content-data/`, bảng xếp hạng dựng lại từ SQLite. Mongo tắt thì đăng nhập và đồng bộ vẫn chạy.
- **Hai cách chạy, cùng mã:** 6 container (`deploy/docker-compose.yml`) hoặc một JVM (`all-in-one`,
  `deploy/docker-compose.small.yml`, đang dùng trên VPS). Trang `admin` chỉ chạy trong JVM gộp, khi có token GitHub.

| Dịch vụ | Cổng gRPC | Cổng quản trị (health) |
|---|---|---|
| edge | 50051 | 8081 |
| auth | 50052 | 8082 |
| sync | 50053 | 8083 |
| content | 50054 | 8084 |
| gamification | 50055 | 8085 |
| insight | 50056 | 8086 |
| admin (HTTP) | 8090 | |

Trong container mọi dịch vụ dùng cổng quản trị 8081; compose chỉ publish edge ra `127.0.0.1:50051`.

## 2. Một lời gọi đi qua đâu (ví dụ `SyncService/Push`)

1. App gọi `edge:50051` với `authorization: Bearer <token>` và `x-client-version`.
2. Chuỗi interceptor của edge, thứ tự ở `common/…/grpc/InterceptorOrder.java`: xóa metadata giả → gắn
   `x-request-id` → kiểm phiên bản app → cắt deadline → giới hạn theo IP → **xác thực token** → giới hạn theo token →
   chặn gói quá 1 MiB → trần đồng thời → đổi ngoại lệ thành lỗi gRPC.
3. `edge/…/forward/SyncForwarder` gọi `sync` kèm `x-internal-auth` và `x-user-id` (lấy từ token). Deadline là phần còn
   lại trừ 100 ms, Push tối đa 18 s (`RpcDeadlines`).
4. `sync` kiểm khóa nội bộ trước (`InternalAuthServerInterceptor`), đúng mới đọc `x-user-id`.
5. `sync/…/service/PushService` mở **một giao dịch**: ghi bản ghi, cập nhật thống kê, ghi sự kiện outbox → commit.
6. Relay gửi sự kiện sang `gamification` và `insight` ở luồng nền. App không phải chờ bước này.

## 3. Từng module

| Module | Điểm chính | Lớp nên đọc |
|---|---|---|
| `common` | Mã lỗi; interceptor; SQLite 1 kết nối ghi + 4 đọc, Flyway, sao lưu; outbox; schema Mongo; HMAC, UUIDv5/v7, giờ VN; tin webhook | `ErrorCode`, `SqliteDatabase`, `OutboxWriter`, `OutboxDrainer`, `MongoSchema`, `DevNotifier` |
| `edge` | Mặc định mọi RPC cần token. Cache token 60 s (khóa là SHA-256), đăng xuất xóa cache ngay. Token sai quá 60 lần/phút/IP thì không hỏi auth nữa. Gói quá 1 MiB → `PAYLOAD_TOO_LARGE`. `GetMe` hỏi 3 dịch vụ song song, phần phụ quá 300 ms thì bỏ | `AppMethods`, `TokenAuthenticator`, `PayloadLimitInterceptor`, `Downstream`, `GetMeComposer` |
| `auth` | PBKDF2 120.000 vòng, tối đa 4 phép băm cùng lúc. Token 32 byte, DB chỉ giữ SHA-256. Sai 5 lần khóa 60 s, gấp đôi tới 1 giờ. Email không tồn tại vẫn băm, đếm, khóa như thật. Phiên 30 ngày không dùng thì hết, tối đa 180 ngày | `PasswordHasher`, `LockState`, `CredentialGuard`, `SessionService` |
| `sync` | Push ≤ 500 bản ghi, mỗi bản có kết quả riêng (`APPLIED`, `STALE`, `DUPLICATE`, `REJECTED`). `card_progress`: `updated_at` lớn hơn thắng; còn lại bản đến sau thắng. `server_seq` tăng dần, Pull hỏi "có gì sau số này". XP do server tính: trần 500/ngày, ngoài khoảng −7 ngày/+5 phút thì 0. Chuỗi ngày tính lại từ toàn bộ `study_log` | `PushService`, `RecordWriter`, `XpRules`, `Streak`, `UserLifecycle` |
| `content` | Nạp `content-data/`: kiểm hết rồi mới ghi, `manifest` ghi cuối nên app không thấy nội dung dở dang. Cũng chứa công cụ soạn nội dung (`tool`) và phần sửa dùng chung với admin (`edit`) | `ContentValidator`, `ContentLock`, `ContentImporter`, `ContentEditor`, `ContentTool` |
| `gamification` | Lưu sự kiện XP, tính lại XP tuần từ gốc (không cộng dồn), ghi bằng `$max`. Xử lý theo cụm 50 | `RebuildCommand` |
| `insight` | Chỉ có bút danh `user_hmac`. Chèn nhật ký theo `event_id`, chèn mới mới cộng số liệu. Dữ liệu tự hết hạn (TTL). Gửi tin bảo mật và bản tin cho nhóm dev | `EventRecorder`, `DevAlerts`, `DigestCommand`, `ReportCommand` |
| `admin` | Trang web (WebFlux) sửa bộ từ và đề thi; lưu bằng commit vào PR `content/admin` qua GitHub API | `AdminController`, `ContentWorkspace`, `GitHubClient`, `AdminAuth`, `AdminGuard` |

Mỗi dịch vụ chia tầng: `grpc` (đổi message) → `service` (nghiệp vụ, giao dịch) → `domain` (quy tắc thuần, không I/O) +
`store` (SQL, Mongo viết tay). Bean khai báo tường minh trong `<Dịch vụ>ServiceConfig`.

## 4. Outbox và sự kiện

Ghi SQLite rồi gọi dịch vụ khác thì sập giữa chừng là hai bên lệch nhau. Outbox ghi sự kiện **trong cùng giao dịch** với
dữ liệu: cả hai cùng có hoặc cùng không.

- Relay gửi sau, gửi lại tới khi được nhận ("ít nhất một lần"). Bên nhận khử trùng theo `event_id`.
- Mỗi đích một dòng và một luồng: đích ngừng không chặn đích khác. Lùi tối đa 15 s, đích sống lại thì xả ngay.
- Sự kiện bị từ chối vĩnh viễn nhiều lần thì thành "chết" (`dead_at`), không chặn hàng sau. Xem và cho chạy lại bằng
  `--ops=outbox-list`, `--ops=outbox-requeue` ([DEPLOYMENT.md](DEPLOYMENT.md) mục 6).
- Bên nhận ack một phần khi lô sắp hết hạn (`EventSinkBase`), `OutboxDrainer` gửi tiếp phần còn lại ngay.
- Hàng đợi đứng thì log có `outbox_retry` và `outbox_pending`; `deploy/check.sh` đọc hai dòng này.

**Tin cho nhóm dev** cũng đi từ đây: `insight` nhận sự kiện qua outbox và gửi tin khóa tài khoản, sai mật khẩu dồn
dập, tài khoản mới (khi bật). `content` báo nạp lỗi hoặc có `content_version` mới; `admin` báo đăng nhập sai nhiều và
"Đưa lên app". Mọi tin đi qua `DevNotifier`: chỉ số đếm, che email/IP/UUID, tối đa một tin mỗi loại trong 10 phút,
webhook lỗi thì ghi WARN và bỏ qua. Biến và ngưỡng: [DEPLOYMENT.md](DEPLOYMENT.md) mục 7.

## 5. Nội dung học

```mermaid
flowchart LR
  SOAN["admin / tools/content.ps1"] -->|commit + content.lock| PR["PR vào main"]
  PR -->|CI kiểm| MAIN["main"]
  MAIN -->|auto-deploy, --ops=import| MONGO[("MongoDB content")]
  MONGO -->|ContentService| APP["App"]
  MAIN -->|tools/sync-content.ps1 ở repo app| SEED["seed trong APK"]
```

- Nguồn duy nhất là `content-data/` (Git). App chỉ giữ bản chép (seed).
- Mỗi từ có `uid` cố định dạng `T05-0001`; tiến độ người học gắn với uid. uid không đổi, không dùng lại;
  `content.lock` ghi mọi uid từng dùng và version của từng bộ, đề.
- Sửa gì cũng tăng `version` của bộ hoặc đề đó; app chỉ nhận mục có version mới hơn.
- Luật kiểm ở `ContentValidator` (CI, lệnh `lock`, lệnh nạp và trang admin dùng chung). Chi tiết: [CONTENT.md](CONTENT.md).

**Khôi phục `sync.db` và `data_epoch`.** App nhớ mốc `server_seq` đã kéo. Bản sao lưu cũ hơn mốc đó thì thay đổi mới
sẽ nhận số app đã thấy và bị bỏ sót. Vì vậy `--ops=restore` nhảy số thứ tự qua mọi mốc đã cấp
(`SyncTables.startNewEpoch`, tính theo giờ khôi phục) và đổi `data_epoch`. App thấy `data_epoch` khác thì kéo lại từ
đầu và đẩy lại bản ghi của mình.

## 6. Quy tắc code

1. `user_id` **chỉ** lấy bằng `CallerContext.userId()`. Không đọc từ message.
2. SQL luôn dùng tham số `?`. Filter Mongo dựng bằng `Filters.*`, không từ chuỗi.
3. Thay đổi dịch vụ khác cần biết → `OutboxWriter.append` **trong cùng giao dịch**. Không gọi dịch vụ khác trong giao dịch.
4. Bên nhận sự kiện phải idempotent: trùng và lệch thứ tự là bình thường.
5. Lỗi nghiệp vụ ném `AppException` với `ErrorCode`; không tự tạo `Status`.
6. Không log message, token, email, mật khẩu. So sánh bí mật bằng `MessageDigest.isEqual`.
7. Không Lombok, JPA, Spring MVC, quét component, `@Transactional`; giao dịch mở tường minh bằng `inWriteTx`.
8. Thời gian lấy từ `Clock` được tiêm vào, không gọi `System.currentTimeMillis()`.
9. Thư viện có trong BOM Spring Boot thì không ghi phiên bản; thư viện mới phải nêu lý do trong PR.

## 7. Câu hỏi hay gặp

- **Vì sao không JWT?** JWT không thu hồi ngay được; token opaque xóa một dòng là hết hiệu lực.
- **SQLite chịu được đồng thời?** WAL cho đọc song song; ghi xếp hàng qua một kết nối, giao dịch ngắn. Vì chỉ một kết
  nối ghi nên `server_seq` cấp trước luôn commit trước, Pull không bỏ sót.
- **Vì sao `synchronous = FULL`?** App đánh dấu "đã đồng bộ" khi nhận trả lời, nên commit xong không được mất khi mất điện.
- **Vì sao đọc lại trạng thái trong giao dịch khi đăng nhập?** Băm mật khẩu chạy ngoài giao dịch; trong lúc đó yêu cầu
  khác có thể đã khóa tài khoản hoặc đổi mật khẩu.
- **Gửi lại cùng một lô Push?** Không nhân đôi: bản ghi chỉ-thêm thành `DUPLICATE`, XP không cộng lại.
- **Sai khóa nội bộ trả gì?** Không bao giờ là `UNAUTHENTICATED`, nếu không app sẽ đăng xuất người dùng oan (`Downstream`).
- **Xóa tài khoản?** `UserLifecycle` xóa dữ liệu và ghi `purged_users`; lô Push đến muộn nhận `ACCOUNT_DELETED`.

## 8. Tìm code ở đâu

| Muốn sửa | Xem |
|---|---|
| Hợp đồng app ↔ server | `proto/src/main/proto/learninge/app/v1/` |
| Thứ tự interceptor, khóa nội bộ | `common/…/grpc/` |
| RPC nào cần token, giới hạn tần suất | `edge/…/security/` |
| Gọi sang dịch vụ sau edge | `edge/…/forward/` |
| Lược đồ SQLite | `<dịch vụ>/src/main/resources/db/migration/` |
| Lược đồ MongoDB | `<dịch vụ>/src/main/resources/mongo/` |
| Cấu hình mặc định | `common/src/main/resources/learninge-defaults.yml`, `<dịch vụ>/src/main/resources/<dịch vụ>.yml` |
| Lệnh vận hành `--ops=…` | `common/…/ops/`, các lớp `*Command` |
| Luật nội dung, CSV | `content/…/domain/ContentValidator`, `content/…/edit/` |
| Trang admin | `admin/…/AdminController`, `admin/src/main/resources/static/` |
| Tin cho nhóm dev | `common/…/notify/`, `insight/…/service/DevAlerts`, `deploy/check.sh`, `deploy/notify.sh` |
| Triển khai | `deploy/` |

## 9. Giới hạn đã biết

- **MongoDB ghim 8.0.38** (`deploy/docker-compose.yml`, `TestMongo`), ngoại lệ của quy tắc chỉ dùng bản phát hành
  ≥ 2 tuần: bản cũ hơn không khởi động trên Linux kernel ≥ 6.19 (SERVER-121912), kernel của máy CI GitHub hiện nay.
- **Chỉ một bản edge:** cache token và bộ đếm giới hạn tần suất nằm trong bộ nhớ của edge. Chạy hai bản thì mỗi bản
  đếm riêng và cache thu hồi token không đồng bộ giữa các bản.
