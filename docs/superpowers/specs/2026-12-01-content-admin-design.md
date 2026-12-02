# Trang admin nội dung học

Ngày: 01/12/2026. Người quyết: Vinh.

## Vì sao
Thêm, sửa bộ từ hiện phải dùng `tools/content.ps1` trên máy có JDK, có repo và biết Git. Nhóm dev muốn làm việc đó trên
một trang web chạy ở server.

## Mục tiêu
- Xem danh sách bộ; xem, thêm, sửa, xóa từ của một bộ; sửa thông tin bộ; ẩn hoặc hiện lại bộ; tạo bộ mới.
- Nhập CSV cho một bộ (xem trước thêm/sửa/xóa trước khi lưu); xuất CSV.
- Lưu không ghi thẳng vào CSDL: mở hoặc cập nhật **một PR** vào repo. Merge thì tự deploy nạp nội dung (khoảng 10 phút).

## Không làm
- Sửa đề thi (cấu trúc câu hỏi phức tạp hơn; vẫn sửa JSON như cũ).
- Quyền theo từng người, nhật ký riêng: lịch sử là Git.
- Chế độ tách 6 dịch vụ: trang admin chỉ bật ở chế độ gộp (VPS).

## Phải tránh
- Trang admin làm hỏng luật nội dung: uid đổi hoặc dùng lại, quên tăng version, xóa file bộ.
- Lộ token GitHub, hoặc để người ngoài nhóm sửa được nội dung.
- Trang admin làm server học chậm hoặc hết RAM (VPS 1 GB).

## Cách làm (đã chọn A)

| Cách | Được | Mất |
|---|---|---|
| **A. Ghi vào Git qua PR** (chọn) | `content-data/` vẫn là nguồn duy nhất; review, lịch sử, hoàn tác bằng Git; không cần sao lưu thêm | Trễ 10–15 phút; server giữ token GitHub |
| B. Ghi thẳng MongoDB | Thấy ngay | Đổi nguồn chính, chuyển luật sang server, phải sao lưu Mongo, seed app lấy từ server, không review |

## Thiết kế
- **Module `admin`** (Spring Boot WebFlux, không gRPC), chạy trong JVM của chế độ gộp khi có
  `LEARNINGE_ADMIN_GITHUB_TOKEN`. Nghe cổng 8090 trong container, không publish ra máy chủ.
- **Logic chung với công cụ dòng lệnh:** `ContentEditor` (module `content`) nhận cả bộ nội dung + `content.lock` + bộ đã
  sửa, cấp uid, tăng version, kiểm toàn bộ, trả tệp mới và danh sách `+ ~ -`. `ContentTool` dùng lại cùng lớp này.
- **GitHub:** đọc `content-data/` từ nhánh `content/admin` nếu đang có, không thì từ `main`. Lưu = một commit vào
  `content/admin` (tạo từ `main` nếu chưa có) và mở PR nếu chưa mở. Mọi lần lưu dồn vào **một PR** nên không xung đột
  `content.lock`. Lưu kèm mã commit đã đọc; nhánh đã đổi thì trả 409 "tải lại".
- **Đăng nhập (đổi 02/12):** trang đăng nhập riêng thay hộp thoại `basic_auth` của Caddy. Tài khoản vẫn trong
  `deploy/admin-users` (bcrypt), trang admin tự kiểm bằng `spring-security-crypto`; phiên là cookie ký HMAC 7 ngày,
  gắn với băm mật khẩu nên đổi mật khẩu là hết phiên; 5 lần sai mỗi phút mỗi IP. Caddy vẫn gửi khóa riêng
  (`LEARNINGE_ADMIN_PROXY_TOKEN`); yêu cầu ghi phải có `X-Requested-With`.
- **Đưa lên app (đổi 02/12, Vinh chọn):** nút merge PR khi CI xanh, không cần duyệt; merge xong xóa nhánh `content/admin`.
- **Token GitHub:** fine-grained, chỉ repo này, quyền Contents + Pull requests (đọc/ghi). Chỉ nằm trong `deploy/.env`.
- **Giao diện:** HTML + JS thuần trong `admin/src/main/resources/static`, không build front-end. Rà theo
  [unslop](https://github.com/heydamir/unslop) (Damir Sokolovsky, CC BY 4.0):
  - *Sản phẩm:* công cụ để nhóm dev sửa bộ từ của LearningE rồi đưa lên bằng PR.
  - *Tính cách:* chính xác, yên lặng, hơi giống từ điển.
  - *Thế giới:* trang từ điển và bản in thử có dấu sửa.
  - *Điểm nhấn:* bảng từ dàn như một trang từ điển; danh sách thay đổi sau khi lưu.
  - *Chữ ký:* dấu sửa bản in `+ ~ −` ở lề trái mỗi dòng và trong bản tóm tắt.
  - Màu: dải xám trung tính, một màu nhấn là indigo `#5146E0` của app; font Lexend của app.

## Để người làm tự quyết
Bố cục giao diện, tên endpoint, cách hiển thị lỗi.
