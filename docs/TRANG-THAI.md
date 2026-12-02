# Trạng thái task LearningE

Rà ngày **03/12/2026**, đối chiếu với **code thật**, không theo cột trạng thái trong `PROJECT-PLAN.md` (cột đó gần như
không ai cập nhật). Phụ trách ghi theo kế hoạch.

- App: `at1308033-sketch/LearningE_app`, `main` ở `fb13c23`.
- Server: repo này, `main` ở `9745335`. VPS `api.vinhlinh-story.live` đang chạy đúng bản này.

## Tóm tắt

| | Số task |
|---|---|
| ✅ Xong | 58 |
| 🟡 Làm một phần | 6 |
| ❔ Cần người phụ trách xác nhận | 3 |
| ⬜ Chưa làm | 7 |
| **Còn phải làm trong kế hoạch** (một phần + xác nhận + chưa) | **16** / 74 |
| ⬜ Task mới thêm 03/12: thông báo cho nhóm dev N-01..N-06 (Vinh) | 6 |
| ⬜ Việc phát sinh còn mở (2 việc chặn) | 9 / 10 |
| **Tổng việc còn lại** | **31** |
| Đã hủy theo thay đổi phạm vi (không tính) | 18 |

### Theo người

| Người | Còn lại | Gồm |
|---|---|---|
| Vinh | 13 | T-102, T-103, T-107 (xác nhận) · N-01..N-06 · thử "Đưa lên app" · `NVD_API_KEY` · diễn tập khôi phục · quyết định 4 GB |
| Lực | 10 | T-008, T-010, T-013, T-040, T-082, T-096, T-099, T-126, T-130 · T01 lệch app/server (chặn, đi cùng T-010) |
| Tuấn | 6 | T-001, T-083, T-085 · CI app đỏ · `proto.lock` · sửa `feature-gap.md` |
| Cả nhóm / chưa phân công | 2 | T-154 · cột trạng thái `PROJECT-PLAN.md` |

T-082 và T-083 cần cả nhóm nhưng tính cho người đứng tên.

## ⛔ Chặn: sửa trước

| Việc | Vì sao | Phụ trách |
|---|---|---|
| CI của app trên `main` đỏ từ `fb13c23` | Commit "build: downgrade SDK" bắt bản debug ký bằng `debug.keystore` ở thư mục gốc; tệp này không có trong repo (và không được commit), nên CI và mọi máy clone mới đều build hỏng | Tuấn (tác giả commit) |
| Bộ T01 lệch giữa app và server | App seed T01 v2 có 20 từ; server `content-data` T01 v1 vẫn là 12 từ mẫu. Seed phải là bản chép từ server: sửa T01 trên trang admin (dán 20 từ, đổi `source`) rồi chạy lại `tools/sync-content.ps1` ở app | Lực (T-010) |

## 🟡 Làm một phần

| Task | Còn thiếu | Phụ trách |
|---|---|---|
| T-001 | Bảo vệ nhánh `main` (cả hai repo đều chưa) | Tuấn |
| T-008 | `QuizGenerator`, `AnswerChecker` chưa tách thành luật trong `domain.rules` có unit test; logic nằm trong `QuizViewModel` | Lực |
| T-010 | T01 chỉ đúng ở app, server còn bản mẫu (xem mục Chặn) | Lực |
| T-040 | Quiz mới có trắc nghiệm 4 lựa chọn (kèm nút nghe); thiếu dạng điền từ và sắp xếp. Nếu dùng dự phòng X3 thì ghi vào kế hoạch | Lực |
| T-085 | Chưa đặt `learninge.releaseGrpcHost=api.vinhlinh-story.live`; chưa có keystore release; `RELEASE-CHECKLIST.md` 0/30 mục | Tuấn |
| T-130 | Có `FlameStage`, `TopicStars` kèm test; chưa có `ChestCounts` trong `domain.rules` | Lực |

## ❔ Cần xác nhận (code có, nhưng chỉ người làm biết đã đủ chưa)

| Task | Thấy trong code | Phụ trách |
|---|---|---|
| T-102 | Giao diện Figma V2 đã dựng (#43, #47); kế hoạch ghi "≈ 3/4" | Vinh |
| T-103 | Figma "Pixel layer", SCR-34, SCR-35 | Vinh |
| T-107 | 24 drawable pixel (ngọn lửa, rương, cúp); kế hoạch ghi 15 icon + 13 minh họa | Vinh |

## ⬜ Chưa làm

| Task | Việc | Phụ trách |
|---|---|---|
| T-013 | Bộ T13–T15 (60 từ): chưa có ở app lẫn server | Lực |
| T-096 | X01 TOEIC 40 từ + đề E01 20 câu: hiện là mẫu (8 từ, 6 câu) | Lực |
| T-099 | J01 tiếng Nhật 20 từ: hiện là mẫu (6 từ) | Lực |
| T-126 | Kiểm thử tích hợp 2 máy (đồng bộ, mất mạng, xung đột): chưa có biên bản | Lực |
| T-082 | UAT trên 3 cấu hình + báo cáo kiểm thử | Lực + nhóm |
| T-154 | Rà soát bảo mật RC-01..RC-33, TC-SEC-01..50: chưa có biên bản | chưa phân công |
| T-083 | Báo cáo đồ án theo mẫu HCMUTE (kế hoạch: bắt đầu 10/12) | Tuấn + nhóm |
| N-01 | `check.sh` kiểm thêm RAM + swap, chứng chỉ TLS, hàng đợi outbox | Vinh (mới) |
| N-02 | Báo bảo mật ngay: tài khoản bị khóa, sai mật khẩu dồn dập, đăng nhập admin sai nhiều | Vinh (mới) |
| N-03 | Bản tin 08:00 mỗi ngày (tài khoản mới, người học hoạt động, quiz, XP, lỗi) | Vinh (mới) |
| N-04 | Báo tài khoản mới, gộp theo đợt, chỉ bật khi UAT hoặc demo | Vinh (mới) |
| N-05 | Báo "Đưa lên app" xong hay lỗi, server lên nội dung mới | Vinh (mới) |
| N-06 | Tách kênh cảnh báo và kênh tin | Vinh (mới) |

N-01..N-06: ưu tiên, ước lượng và luật ở mục [Thông báo cho nhóm dev](#thông-báo-cho-nhóm-dev-mở-rộng-cảnh-báo-vinh).

Nội dung (T-013, T-096, T-099, T-010) nay thêm được trên trang admin `admin.vinhlinh-story.live`, không cần Git.

## ✅ Xong (58)

| Nhóm | Task |
|---|---|
| Nền tảng app | T-002 theme sáng · T-003 CSDL · T-004 seed · T-005 ServiceLocator · T-006 băm mật khẩu chuyển sang server · T-007 Leitner, chuỗi ngày |
| Nội dung | T-011 T05–T08 · T-012 T09–T12 · T-097 X02 IELTS · T-098 X03 Aptis |
| Tài khoản | T-020 · T-021 · T-022 thiết lập lần đầu · T-023 quên mật khẩu · T-024 Tôi, đổi mật khẩu, xóa tài khoản |
| Học | T-030 bộ từ · T-031 chi tiết từ, TTS, yêu thích · T-032 flashcard · T-033 ôn thẻ đến hạn · T-041 lịch sử quiz |
| Tiến độ, nhắc học | T-050 trang chủ · T-051 tiến độ, biểu đồ · T-052 nhắc học, khởi động lại máy |
| Bộ của tôi, CSV, thi thử | T-090 · T-091 ngôn ngữ · T-092 `CsvCodec` · T-093 nhập/xuất · T-094 · T-095 |
| Online | T-120 gRPC client · T-121 · T-122 đồng bộ · T-123 tải nội dung · T-124 XP, bảng xếp hạng · T-125 trạng thái đồng bộ |
| Pixel, thêm | T-131 · T-132 · T-133 bản đồ chủ đề · T-061 tra từ · T-063 giới thiệu |
| Kiểm thử, tài liệu | T-080 test DAO · T-101 sơ đồ (PlantUML) · T-104 · T-105 |
| Server | T-142 TLS qua Caddy (thay tunnel) · T-143 · T-144 proto · T-145 · T-146 edge · T-147 auth · T-148 sync · T-149 gamification · T-150 content · T-151 insight · T-152 compose, VPS · T-153 309 test · T-156 · T-157 |

## Việc phát sinh ngoài kế hoạch

| Việc | Trạng thái | Phụ trách |
|---|---|---|
| CI app đỏ (`debug.keystore`) | ⛔ chặn | Tuấn |
| T01 lệch app / server | ⛔ chặn | Lực |
| `proto.lock` ở app: commit `fb13c23` cho bỏ qua khi thiếu tệp, mất lớp kiểm proto khớp server | ⬜ nên trả lại như cũ | Tuấn |
| Cột trạng thái trong `PROJECT-PLAN.md` | ⬜ mỗi người cập nhật task của mình theo tệp này | cả nhóm |
| `docs/audit/feature-gap.md` ghi "Dark Mode hoàn thành", trái quyết định C2 (chỉ chế độ sáng) | ⬜ sửa lại tài liệu | Tuấn |
| Cảnh báo tự động: cron `check.sh` mỗi 10 phút + webhook Discord trong `deploy/.env` (03/12) | ✅ | Vinh |
| Thử nút "Đưa lên app" với GitHub thật | ⬜ | Vinh |
| Job *Dependency check* của server đỏ: thiếu secret `NVD_API_KEY` | ⬜ | Vinh |
| Diễn tập khôi phục sao lưu trên VPS (docs/VAN-HANH.md mục 4) | ⬜ | Vinh |
| Nâng VPS lên 4 GB (`B2als_v2`) trước buổi chấm: khoảng 15 phút, ngừng 3–5 phút, làm trước 1–2 ngày | ⬜ quyết định | Vinh |

**Đã quyết không làm:** chép bản sao lưu từ VPS về máy cá nhân. Rủi ro: xóa nhầm VM là mất cả dữ liệu lẫn 14 bản sao
lưu nằm trên chính VM.

## Thông báo cho nhóm dev (mở rộng cảnh báo, Vinh)

Hiện có, chung một webhook: `check.sh` báo khi container hỏng, log có ERROR, thiếu sao lưu, đầy đĩa (chỉ gửi khi tình
trạng **đổi**); `auto-deploy.sh` báo khi lên bản mới hoặc deploy lỗi.

Nguồn cho phần mở rộng đã có sẵn: dịch vụ insight nhận mọi sự kiện qua outbox và đếm theo ngày `new_users`, `dau`,
`login_failed`, `locks`, `xp_total`, `cards_reviewed`, `quiz_count`, `exam_count`. Chỉ cần thêm phần **gửi đi**.

| Task | Việc | Ưu tiên | Ước lượng | Trạng thái |
|---|---|---|---|---|
| N-01 | `check.sh` kiểm thêm: RAM + swap còn ít, chứng chỉ TLS còn < 14 ngày, hàng đợi outbox dồn | Cao (máy 1 GB) | 1 giờ, chỉ shell | ⬜ |
| N-02 | Báo bảo mật ngay: tài khoản bị khóa (`auth.locked`), sai mật khẩu dồn dập (> 20 lần/10 phút cả hệ thống), đăng nhập trang admin sai nhiều | Cao | 3–4 giờ | ⬜ |
| N-03 | Bản tin 08:00 mỗi ngày: tài khoản mới, tài khoản xóa, người học hoạt động, thẻ đã ôn, quiz, XP, số lỗi. Lệnh `--ops=digest` dùng lại `AnalyticsStore`, cron gửi | Cao | 2–3 giờ | ⬜ |
| N-04 | Tài khoản mới gần thời gian thực, **gộp**: "+3 tài khoản mới trong 30 phút (hôm nay: 12)". Chỉ bật khi UAT, demo (`NOTIFY_SIGNUPS=on`) | Trung bình | 2 giờ | ⬜ |
| N-05 | Nội dung: "Đưa lên app" xong hay lỗi, server lên `content_version` mới | Trung bình | 1–2 giờ | ⬜ |
| N-06 | Tách 2 kênh: `ALERT_WEBHOOK_URL` (lỗi, bảo mật: phải xử lý) và `NOTIFY_WEBHOOK_URL` (bản tin, đăng ký, nội dung: để xem). Thiếu cái sau thì dùng cái trước | Làm cùng N-03 | 30 phút | ⬜ |

Luật chung:

- **Không gửi dữ liệu người dùng**: không email, nickname, tên hiển thị, IP. Chỉ số đếm (sự kiện vốn chỉ mang HMAC).
- **Gộp, không lặp**: tối đa 1 tin mỗi loại trong 10 phút; điều kiện còn nguyên thì không gửi lại.
- Webhook gửi lỗi thì ghi log và bỏ qua, không làm hỏng đăng ký, đăng nhập.

Không làm:

- Báo từng lần đăng ký, đăng nhập, đồng bộ, cộng XP: thành spam, kênh bị tắt tiếng và lỡ cảnh báo thật.
- Thông báo đẩy tới điện thoại người học (nhắc học, xếp hạng): là tính năng của app, cần Firebase, ngoài phạm vi
  server; app đã nhắc học bằng báo thức cục bộ (T-052).

## Cách cập nhật tệp này

Xong một việc thì sửa dòng của nó và con số ở bảng tóm tắt, trong cùng PR với việc đó.
