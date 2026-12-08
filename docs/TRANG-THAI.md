# Trạng thái task LearningE

Rà ngày **08/12/2026**, đối chiếu với code thật của cả app lẫn server, không theo cột trạng thái trong
`PROJECT-PLAN.md`. Bảng dưới chỉ ghi việc **còn mở**; đoạn "Đã xong" tóm tắt những gì xong kể từ lần rà trước và
được viết lại mỗi lần rà.

**Đã xong từ lần rà 03/12:** nội dung đầy đủ trên server và app (T-010, T-013, T-096, T-099; T01 hết lệch), thông báo
cho nhóm dev N-01..N-06, T-008/T-040/T-130 trong code app (`QuizGenerator`, `AnswerChecker`, `ChestCounts` có test;
quiz điền từ và sắp xếp câu), CI app hết đỏ (`debug.keystore`), kiểm `proto.lock` chặt lại, `feature-gap.md` đã bỏ,
trang admin sửa được cả đề thi.

## Còn mở

| Task | Còn lại | Phụ trách |
|---|---|---|
| T-102, T-103, T-107 | Xác nhận giao diện Figma V2, "Pixel layer", bộ hình pixel đã đủ | Vinh |
| T-085 | Keystore release và `RELEASE-CHECKLIST.md` (đã đặt `learninge.releaseGrpcHost`) | Tuấn |
| T-001 | Bảo vệ nhánh `main` ở cả hai repo | Tuấn |
| T-082 | UAT trên 3 cấu hình + báo cáo kiểm thử | Lực + nhóm |
| T-126 | Biên bản kiểm thử tích hợp 2 máy (đồng bộ, mất mạng, xung đột) | Lực |
| T-154 | Biên bản rà soát bảo mật RC-01..RC-33, TC-SEC-01..50 | chưa phân công |
| T-083 | Báo cáo đồ án theo mẫu HCMUTE | Tuấn + nhóm |
| Dependency check | Thêm secret `NVD_API_KEY` cho job của server | Vinh |
| "Đưa lên app" | Thử với GitHub thật trên VPS | Vinh |
| Diễn tập khôi phục | Trên VPS, theo [DEPLOYMENT.md](DEPLOYMENT.md) mục 8 | Vinh |
| VPS 4 GB | Quyết có nâng lên `B2als_v2` trước buổi chấm không: khoảng 15 phút, ngừng 3–5 phút, làm trước 1–2 ngày | Vinh (quyết sau) |
| Câu điền từ | Một số từ có ví dụ không chứa từ nên không có câu điền từ ([CONTENT.md](CONTENT.md), mục cuối) | chưa phân công |
| `PROJECT-PLAN.md` | Cập nhật cột trạng thái theo tệp này | cả nhóm |

## Cách cập nhật tệp này

Xong một việc thì xóa dòng của nó khỏi bảng **trong cùng PR với việc đó**. Mỗi lần rà lại toàn bộ: đổi ngày rà, viết
lại đoạn "Đã xong" cho khoảng thời gian từ lần rà trước, thêm việc mới phát sinh vào bảng.
