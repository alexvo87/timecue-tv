# Báo cáo nghiệm thu

Ngày ghi: 28/12/2026. Trạng thái dùng trong báo cáo: **Đạt**, **Chưa đạt**, **Chưa thử**.

Ứng dụng chưa được nghiệm thu trên TV Sony. Chưa có ca nào được chạy trên TV thật hoặc emulator.

## Môi trường kiểm tra

| Môi trường | Tình trạng |
|---|---|
| Máy build: macOS chip Apple, JDK 17, Gradle 8.11.1, AGP 8.7.3 | Đã dùng |
| Emulator Android TV API 29 (chỉ có bản x86) | Chưa dùng, sẽ chạy trên máy chip Intel |
| Sony BRAVIA 4K UR2, Android TV 10 | Chưa dùng |

## Kiểm tra tự động

| Bước | Kết quả |
|---|---|
| `:app:assembleDebug` | Đạt, tạo được `app-debug.apk` |
| `:app:lintDebug` | Đạt, 0 lỗi, 53 cảnh báo |
| `:app:testDebugUnitTest` | Chưa đạt: 83/84 test đạt ở lần chạy 17:14 |

Test không đạt là "the sync status keeps its error code and arguments" trong nhóm lưu trữ Room. Test này so sánh cả số giây chờ `Retry-After`, trong khi kho lưu trữ chỉ giữ mốc thời gian được thử lại (đã được đọc lại đúng). Giá trị mong đợi của test đã được sửa nhưng chưa có lần chạy lại, nên bước này vẫn ghi Chưa đạt.

83 test đạt gồm toàn bộ nhóm reducer đo thời gian, suy luận ứng dụng đang mở, PIN, phiên quản trị, đọc lịch, kiểm tra URL, tải HTTP, kho lịch, chữ hiển thị và 7 trên 8 test lưu trữ Room (trong đó có test lưu số liệu không cộng đúp).

Phần lớn cảnh báo lint là về phiên bản thư viện, plugin và targetSdk có bản mới hơn; phần còn lại là gợi ý về layout và biểu tượng.

## Review mã nguồn

Một lượt review độc lập (đọc mã, không chạy) nêu 14 điểm. 13 điểm đã sửa, gồm: câu lệnh lưu số liệu dùng cú pháp SQLite mà Android 10 có thể không hỗ trợ; đồng hồ nhảy xa làm xoá số liệu; mở lại thiết lập không cần PIN; bấm trùng làm crash thiết lập; overlay lỗi một lần làm mất màn hình hết giờ. Điểm chưa sửa chỉ xảy ra trên Android 11 trở lên: cửa sổ của ứng dụng không nằm trong danh sách ứng dụng TV nhìn thấy được có thể không được nhận là đang mở cho tới lần đối chiếu kế tiếp (tối đa khoảng 5 giây).

Lượt review chưa đối chiếu mã với đặc tả. Câu lệnh lưu số liệu mới đã đạt unit test trên SQLite của máy build, nhưng vẫn cần được xác nhận trên SQLite thật của Android 10 (emulator API 29 hoặc TV).

Unit test đã viết cho: reducer đo thời gian (ngân sách chung, mốc nhắc, nhắc sắp hết giờ, hết giờ, cấp thêm giờ, nửa đêm, đồng hồ nhảy), suy luận ứng dụng đang mở, PIN và phiên quản trị, đọc JSON chuẩn/JSON cũ/CSV, kiểm tra URL, tải HTTP (200, 304, 404, 429, 5xx, chuyển hướng, quá lớn, HTML, mất mạng), kho lịch (giữ cache khi lỗi, đổi nguồn giữa chừng), lưu trữ Room và chữ hiển thị.

## Ma trận nghiệm thu

"Tự động" là phần logic có unit test tương ứng: **Đạt** khi mọi test của ca đó đạt, **Chưa đạt** khi ca đó có test không đạt. "Thiết bị" là kết quả trên TV thật hoặc emulator.

| Ca thử | Tự động | Thiết bị |
|---|---|---|
| Cài APK mới, ô ứng dụng, thiết lập và PIN bằng remote | Không áp dụng | Chưa thử |
| YouTube, Netflix, launcher dùng chung ngân sách | Đạt | Chưa thử |
| Pause video, screensaver, standby rồi wake | Đạt | Chưa thử |
| Mốc nhắc và đếm ngược | Đạt | Chưa thử |
| Hết giờ trên từng ứng dụng đã chọn, video và audio | Đạt | Chưa thử |
| Cấp thêm giờ, reboot, qua nửa đêm | Đạt | Chưa thử |
| Kill tiến trình, force-stop, thu hồi quyền | Đạt | Chưa thử |
| Đồng hồ nhảy và phiên qua nửa đêm | Đạt | Chưa thử |
| Lịch JSON chuẩn, JSON cũ, CSV | Đạt | Chưa thử |
| HTTP 200, 304, offline, 404, 429, file lỗi | Đạt | Chưa thử |
| Ngày nghỉ, thiếu bản ghi, lịch dài, bản xem thử | Đạt | Chưa thử |
| HDMI/tuner/Cast, boot nguội, Home/Back, Netflix DRM | Không áp dụng | Chưa thử |

## Tương thích từng ứng dụng

| Ứng dụng | Kết quả |
|---|---|
| YouTube | Chưa thử |
| Netflix | Chưa thử |

## Việc cần làm khi có thiết bị

1. Chạy lại `./gradlew :app:testDebugUnitTest` cho tới khi cả 84 test đạt và ghi kết quả vào bảng "Kiểm tra tự động".
2. Trên emulator Android TV API 29 (máy Intel): cài APK, đi hết màn hình thiết lập bằng D-pad, dùng "Kiểm tra giám sát" và hai bản xem thử, dùng hạn mức ngắn của bản debug để thử mốc nhắc và hết giờ.
3. Trên TV Sony: lặp lại các ca trong ma trận, đặc biệt quyền Trợ năng sau khi khởi động nguội, standby, và hành vi hết giờ trên YouTube và Netflix.
