# Nội dung học

Nguồn **duy nhất** là `content-data/` ở repo này. App giữ một bản chép (seed) để dùng khi chưa có mạng; không sửa tay
bản chép.

| Tệp | Nội dung |
|---|---|
| `decks/T05.json` | một bộ từ: `T..` chủ đề, `X..` luyện thi, `J..` tiếng Nhật |
| `exams.json` | các đề thi (`E..`) |
| `languages.json` | ngôn ngữ |
| `content.lock` | tự sinh: version, mã băm của từng bộ/đề, mọi uid **từng** dùng |

Hiện có: T01–T15 (20 từ mỗi bộ; T01–T07 A1, T08–T12 A2, T13–T15 B1), X01 TOEIC 40 từ, X02 IELTS 30, X03 Aptis 30,
J01–J02 tiếng Nhật 20 từ; đề E01 TOEIC, E02 IELTS, E03 Aptis, mỗi đề 30 câu, 20 phút. Không còn bộ hay đề nào là dữ
liệu mẫu. Version từng mục xem trong `content.lock`.

## Ba luật phải nhớ

1. **uid không bao giờ đổi và không dùng lại.** Tiến độ của người học gắn với uid (dạng `T05-0001`).
2. **Sửa gì cũng tăng `version`** của bộ hoặc đề đó. Không tăng thì máy đã cài không nhận bản sửa.
3. **Không xóa file bộ hay đề.** Muốn bỏ thì ẩn: `"retired": true`.

Trang admin và `tools/content.ps1` tự cấp uid và tăng version. Quên luật nào thì lệnh `lock`, CI hoặc lệnh nạp báo lỗi và
không ghi gì.

## Trang admin

Mở `https://admin.<tên miền>` (hiện là `admin.vinhlinh-story.live`), đăng nhập bằng tài khoản dev của mình. Cách bật
trang và thêm tài khoản: [DEPLOYMENT.md](DEPLOYMENT.md) mục 4.

Trang có hai mục: **Bộ từ** (quiz của app sinh từ bộ từ) và **Đề thi**. Ô tìm kiếm tìm trong tên bộ, từ và nghĩa, không
cần gõ dấu. Thanh trên cùng luôn hiện: danh sách thay đổi đã lưu chờ đưa lên, trạng thái CI, và nút **Đưa lên app**.

- **Bộ từ:** thêm, sửa, xóa từ trong form. **Thêm bộ mới** điền sẵn mã kế tiếp (ví dụ T16). Nhập CSV có xem trước;
  **Tải CSV** để xuất.
- **Đề thi:** thêm, sửa, xóa câu hỏi (câu hỏi, 4 lựa chọn, chọn đáp án đúng, giải thích, đoạn văn nếu có; hiện từ được
  gắn). **Thêm đề mới**. Nhập và xuất CSV như bộ từ.
- Ẩn hoặc hiện lại một bộ, một đề: ô "Ẩn … trong app" trong thông tin của nó. App giữ tiến độ và lịch sử làm bài.

**Lưu và đưa lên:**

1. Mỗi lần lưu một bộ hoặc đề đã có là **một commit** vào PR duy nhất từ nhánh `content/admin`. Trang kiểm như CI, cấp
   uid, tăng version. Bộ hoặc đề mới giữ bản nháp trên máy và cảnh báo nếu rời trang khi chưa lưu.
2. Báo cần **tải lại** (lỗi 409): có người vừa lưu trước bạn. Tải lại rồi sửa tiếp.
3. **Đưa lên app** merge PR khi CI xanh. Bấm lúc CI còn chạy thì trang tự đưa lên khi CI xong.
4. Khoảng 10 phút sau server tự deploy và nạp nội dung; app nhận khi được mở lại, không cần phát hành APK.

### CSV bộ từ

Chọn tệp, xem trước từng dòng: `+` thêm, `~` sửa, `−` xóa, hoặc giữ nguyên; dòng lỗi có số dòng. Hai chế độ:
**Thêm và sửa** (từ không có trong tệp giữ nguyên) và **Thay cả bộ** (từ không có trong tệp bị xóa).

- UTF-8, có hay không có BOM. Ngăn cách bằng dấu phẩy, chấm phẩy hoặc tab, tự nhận ra; dòng `sep=;` của Excel ở đầu
  cũng được. Phẩy và chấm phẩy ngang nhau thì trang đoán (thường là phẩy) và ghi "Đoán dấu ngăn cách là …; nếu sai,
  thêm dòng tiêu đề hoặc dòng sep=,".
- Dòng đầu chỉ được coi là tiêu đề khi tên cột chỉ tới ít nhất hai trường khác nhau (hoặc một trường nếu dòng chỉ có
  một ô). Vì vậy dòng dữ liệu như `word,từ` không bị nuốt làm tiêu đề. Luật này dùng cho cả CSV đề thi.
- Tệp xuất có cột `term,reading,meaning,example,example_translation,uid`. **Giữ cột `uid`** khi sửa bằng Excel: sửa
  chính tả của từ mà vẫn giữ tiến độ người học. `uid` trống là từ mới. Không có cột `uid` thì khớp theo `term`, không kể
  hoa thường và dấu.
- Dòng tiêu đề không bắt buộc và có thể thiếu cột: cột không có giữ giá trị cũ; từ mới cần ít nhất `term` và `meaning`.
  Thêm được cột `pos`; tên cột tiếng Việt cũng nhận.
- Không có tiêu đề thì đọc theo vị trí: 2 cột là từ, nghĩa; 3–4 cột thêm ví dụ, bản dịch; 5 cột trở lên theo mẫu của
  app (`term,reading,meaning,example,example_translation`).
- Xem trước cảnh báo khi một từ bị xóa và một từ được thêm trông giống nhau (có thể là sửa chính tả mất uid).
- Ô bắt đầu bằng `=`, `+`, `-`, `@` được xuất với dấu `'` phía trước để Excel không chạy công thức; khi nhập dấu đó
  được bỏ.
- Tệp mẫu: `/mau-bo-tu.csv` (cần đăng nhập). Tối đa khoảng 250 KB mỗi tệp.

### CSV đề thi

- Cột `question,option_a,option_b,option_c,option_d,correct,explanation`, thêm `passage` nếu có đoạn văn.
- `correct` là A–D hoặc 1–4. Dòng tiêu đề không bắt buộc (6–7 cột theo vị trí). 4 lựa chọn phải khác nhau.
- Không có cột `passage` thì câu hỏi khớp theo nội dung câu và giữ đoạn văn cũ.
- Tệp mẫu: `/mau-de-thi.csv`.

### Sửa đề đã có người làm

App lưu câu hỏi theo (đề, số câu), và câu trả lời đã lưu trỏ tới đúng các dòng đó. Xóa một câu hoặc đổi thứ tự (trong
form hay CSV **Thay cả đề**) làm các câu sau đổi số: người đã làm đề sẽ thấy câu trả lời cũ cạnh câu hỏi khác; bớt câu
thì mất câu trả lời của các câu cuối. Trang admin cảnh báo trong mọi trường hợp này.

Với đề đã có người làm: chỉ sửa chính tả hoặc đáp án tại chỗ. Muốn đổi hẳn câu hỏi thì tạo đề mới (E04…) và ẩn đề cũ.

## Dòng lệnh: `tools/content.ps1`

Chạy trên máy có repo, cần JDK 17 trở lên; không cần Docker hay MongoDB.

| Lệnh | Việc |
|---|---|
| `tools/content.ps1 check` | kiểm nội dung và `content.lock` (CI cũng kiểm) |
| `tools/content.ps1 lock` | kiểm rồi ghi lại `content.lock`; chạy sau khi sửa thẳng JSON |
| `tools/content.ps1 export T05 T05.csv` | xuất danh sách từ ra CSV |
| `tools/content.ps1 import T05 T05.csv` | thay danh sách từ bằng CSV: tự cấp uid, tăng version, ghi lock |
| `tools/content.ps1 new T16 T16.csv` | tạo bộ mới từ CSV |

- CSV của lệnh này có đủ 7 cột `uid,term,reading,pos,meaning,example,example_translation` (bắt buộc dòng tiêu đề, đủ
  cột), khác tệp của trang admin; không dùng lẫn.
- Thêm từ: dòng mới với `uid` trống. Sửa: giữ `uid`. Xóa: xóa dòng. Excel: lưu kiểu **CSV UTF-8**.
- Sau `new`: mở `decks/T16.json` điền `name`, `name_en`, `description`, `level`, `source`, rồi `lock`. `icon` là tên
  trong `TopicArt.java` của app; `null` thì app dùng hình quyển sách.
- **Bẫy:** `new` luôn đặt `"language": "en"`. Bộ tiếng Nhật phải tự sửa thành `"ja"` trước khi `lock`.
- Ẩn bộ hoặc đề: thêm `"retired": true`, tăng `version`, `lock`. Bỏ dòng đó và tăng `version` là hiện lại.
- Đề thi: `number` phải liên tục từ 1.

Sửa bằng dòng lệnh thì mở PR với `content-data/` (gồm `content.lock`); CI kiểm lại toàn bộ.

## Đồng bộ seed của app

Trước khi phát hành APK, chép nội dung vào app để bản cài mới có sẵn nội dung:

1. Checkout server ở `main`, `content-data/` sạch (script từ chối nếu có thay đổi chưa commit).
2. Ở repo app: `tools/sync-content.ps1 -Server <đường dẫn repo server>`.
3. Commit seed và `app/seed.lock` ở repo app.

Seed hiện chép từ commit server nào: xem `server_commit` trong `app/seed.lock` của repo app. Nút nhập CSV trong app chỉ hiện với `learninge.devTools=true`; app nhập
được tệp Quizlet, Anki, Excel và bỏ qua các cột `uid`, `pos`, `tags`.

## Hoàn tác

Không hạ `version`. Lấy lại nội dung cũ từ Git, đặt `version` **lớn hơn** bản đang chạy, `lock`, rồi đưa lên như thường.

## Giới hạn

Ở `ContentValidator`: `term` 50 ký tự, `reading` 60, `pos` 20, `meaning` 200, `example` 300; trong một bộ không có hai
từ giống nhau khi bỏ dấu và hoa thường (`resume` và `résumé`); `exam_tag` chỉ `TOEIC`, `IELTS`, `APTIS` vì app chỉ có
màn cho ba kỳ này.

## Chỗ còn thiếu đã biết

App chỉ tạo câu điền từ khi câu ví dụ chứa nguyên từ đó. Các từ sau có ví dụ không chứa từ nên không bao giờ có câu
điền từ: T03 star; T04 eye, tooth, hand, leg; T05 egg, vegetable; T06 chicken, duck, monkey, snake, bee; T08 classmate;
T12 collect; X02 decrease, analyze, consequence, benefit, conclude; X03 complain, organize, attend. Bộ tiếng Nhật không
có câu điền từ (khớp nguyên từ không tách được chữ Nhật).
