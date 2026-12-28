# Nhắc giờ xem TV (timecue-tv)

Ứng dụng Android TV viết bằng Kotlin, giúp phụ huynh giới hạn thời gian con dùng các ứng dụng giải trí trên TV và nhắc con về lịch học ngày hôm sau.

## Giới thiệu

Trẻ xem YouTube hay Netflix trên TV thường khó tự dừng, còn phụ huynh thì không thể ngồi canh đồng hồ. "Nhắc giờ xem TV" làm việc đó thay phụ huynh, ngay trên TV, không cần điện thoại hay tài khoản nào:

- **Đo thời gian thật sự dùng.** Ứng dụng chỉ tính lúc một ứng dụng do phụ huynh chọn đang mở và màn hình đang bật. Màn hình chính của TV, màn hình chờ và lúc TV ngủ không bị tính.
- **Nhắc trước, không cắt ngang.** Khi chạm mốc (mặc định sau 60 phút) và khi sắp hết giờ (mặc định còn 5 phút), TV hiện lời nhắc 15 giây kèm lịch học ngày mai, rồi tự đóng để trẻ xem tiếp.
- **Hết giờ thì dừng.** Khi dùng hết hạn mức trong ngày (mặc định 2 giờ), màn hình hết giờ che ứng dụng. Trẻ có thể về màn hình chính; mở lại ứng dụng đã chọn thì màn hình hết giờ hiện lại.
- **Phụ huynh giữ quyền quyết định.** Mọi thay đổi và việc cấp thêm giờ (15, 30 hoặc 60 phút, chỉ cho hôm đó) đều cần PIN phụ huynh.
- **Lịch học lấy từ một file trên GitHub.** Phụ huynh sửa file lịch trên GitHub; TV tự tải về và vẫn hiện lịch đã lưu khi mất mạng.

Ứng dụng được viết cho Sony BRAVIA 4K UR2 (Android TV 10, API 29), điều khiển hoàn toàn bằng remote. Dữ liệu sử dụng chỉ nằm trên TV: ứng dụng không gửi số liệu ra ngoài, không đọc nội dung màn hình, và chỉ kết nối mạng để tải file lịch.

Phạm vi: ứng dụng chỉ kiểm soát các ứng dụng Android TV đã chọn. Cổng HDMI, truyền hình (tuner) và Cast không nằm trong phạm vi.

Trạng thái: bản đầu tiên. Ứng dụng **chưa được thử trên TV Sony thật và chưa được thử trên emulator**; chi tiết ở [docs/bao-cao-nghiem-thu.md](docs/bao-cao-nghiem-thu.md).

## Chức năng

| Nhóm | Nội dung |
|---|---|
| Hạn mức | Mặc định 120 phút mỗi ngày; có mức chung và mức riêng từng thứ; 0 phút = khóa cả ngày |
| Ứng dụng | Các ứng dụng phụ huynh chọn dùng chung một hạn mức (gợi ý YouTube, Netflix) |
| Nhắc | Mốc nhắc mặc định 60 phút (sửa được); nhắc trước khi hết giờ 5 phút (đổi hoặc tắt được); lời nhắc tự đóng sau 15 giây |
| Hết giờ | Màn hình che ứng dụng, nút "Về màn hình chính" và "Phụ huynh cấp thêm giờ" (PIN, +15/30/60 phút, chỉ trong ngày) |
| Lịch học | Một URL HTTPS trên `raw.githubusercontent.com`; JSON chuẩn, JSON cũ theo buổi hoặc CSV; đồng bộ khoảng 6 giờ một lần |
| Phụ huynh | PIN 4–8 chữ số; sai 5 lần thì chờ 60 giây; phiên quản trị tự đóng sau 5 phút không thao tác |
| Quản trị | Hạn mức, mốc nhắc, ứng dụng, nguồn lịch, thống kê 7 ngày, đổi PIN, chẩn đoán quyền, bản xem thử |

Múi giờ của ngày và hạn mức là `Asia/Ho_Chi_Minh`. Số liệu sử dụng cũ hơn 30 ngày tự xóa. Sao lưu dữ liệu ứng dụng bị tắt.

## Môi trường build

| Thành phần | Phiên bản |
|---|---|
| JDK | 17 |
| Gradle (wrapper) | 8.11.1 |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.0.21 |
| compileSdk / targetSdk / minSdk | 35 / 35 / 29 |

Cần Android SDK có Platform 35 và Build-Tools 34.0.0. Tạo file `local.properties` ở thư mục gốc (file này không đưa vào git):

```properties
sdk.dir=/duong/dan/toi/Android/sdk
```

## Lệnh build và kiểm thử

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

| Kết quả | Vị trí |
|---|---|
| APK debug (đã ký bằng khóa debug) | `app/build/outputs/apk/debug/app-debug.apk` |
| Báo cáo unit test | `app/build/reports/tests/testDebugUnitTest/index.html` |
| Báo cáo lint | `app/build/reports/lint-results-debug.html` |

Bản debug có chế độ hạn mức ngắn: trong phần Quản trị, các nút cộng trừ đổi từng 1 phút (bản release đổi từng 5 phút), để thử mốc nhắc và hết giờ mà không phải chờ 2 giờ.

Unit test dùng Robolectric ở chế độ không cần mạng lúc chạy: Gradle tải hai bộ Android cho Robolectric (Android 10 để chạy test, Android 15 để đọc resource) vào `app/build/robolectric-runtime` ở lần chạy đầu.

Repo chưa có instrumentation test. Việc thử cài đặt, điều hướng D-pad và màn hình che trên emulator được làm bằng tay theo danh sách trong báo cáo nghiệm thu.

## Chạy trên emulator Android TV API 29

Image Android TV API 29 chỉ có cho máy chip Intel (x86), nên cần chạy trên máy Intel:

```bash
sdkmanager "system-images;android-29;android-tv;x86"
avdmanager create avd -n timecue_tv_29 -k "system-images;android-29;android-tv;x86" -d tv_1080p
emulator -avd timecue_tv_29
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Cài lên TV (sideload)

1. Trên TV: Cài đặt → Tùy chọn thiết bị → Giới thiệu → bấm "Bản dựng" 7 lần để bật Tùy chọn nhà phát triển, rồi bật "Gỡ lỗi USB" (gỡ lỗi qua mạng).
2. Trên máy tính cùng mạng: `adb connect <địa-chỉ-IP-của-TV>:5555`, chấp nhận hộp thoại trên TV.
3. Cài hoặc nâng cấp:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Sau khi cài, ô "Nhắc giờ xem TV" xuất hiện trong hàng ứng dụng của TV.

## Cấp quyền

Màn hình thiết lập lần đầu giải thích từng quyền trước khi mở Cài đặt của TV.

| Quyền | Dùng để | Cách cấp |
|---|---|---|
| Trợ năng | Biết ứng dụng nào đang mở, hiện lời nhắc và màn hình hết giờ | Cài đặt → Trợ năng → Nhắc giờ xem TV → bật |
| Truy cập dữ liệu sử dụng | Đối chiếu ứng dụng đang mở, khôi phục sau khi TV bật lại | Cài đặt → Ứng dụng → Quyền đặc biệt → Truy cập dữ liệu sử dụng |

Nếu TV không có màn hình cấp quyền Truy cập dữ liệu sử dụng, cấp từ máy tính:

```bash
adb shell appops set com.timecue.tv GET_USAGE_STATS allow
```

Dịch vụ Trợ năng chỉ nhận sự kiện đổi cửa sổ (tên ứng dụng đang mở). Ứng dụng không đọc nội dung màn hình và không đọc nội dung gõ phím. Thiếu quyền Truy cập dữ liệu sử dụng thì ứng dụng vẫn đo, nhưng ở mức hạn chế và ghi rõ điều đó trên màn hình chính.

### Buộc dừng (force-stop)

Khi ứng dụng bị Buộc dừng trong Cài đặt, Android tắt quyền Trợ năng của ứng dụng. Từ lúc đó ứng dụng không đo và không giới hạn giờ. Mở lại ứng dụng, màn hình chính sẽ báo "Giám sát đang gián đoạn"; bấm "Kiểm tra quyền" để bật lại quyền. Số liệu đã lưu trước đó được giữ nguyên.

### Quên PIN

Vào Cài đặt của TV → Ứng dụng → Nhắc giờ xem TV → Xóa dữ liệu. Việc này xóa PIN, mọi cấu hình, lịch đã lưu và số liệu sử dụng. Sau đó phải thiết lập lại từ đầu và cấp lại quyền.

## Nguồn lịch học

Lịch nằm ở một repo GitHub công khai riêng của phụ huynh. Trong phần Quản trị → Nguồn lịch học, dán URL Raw của file, ví dụ:

```text
https://raw.githubusercontent.com/OWNER/REPO/main/schedule.json
```

URL phải là `https`, đúng máy chủ `raw.githubusercontent.com`, không có cổng riêng, tên đăng nhập, dấu `?` hay dấu `#`. Địa chỉ trang `github.com/.../blob/...` bị từ chối kèm hướng dẫn bấm nút Raw.

Hai file mẫu chứa cùng một lịch:

| File | Định dạng |
|---|---|
| [samples/schedule.json](samples/schedule.json) | JSON chuẩn (nên dùng) |
| [samples/schedule.csv](samples/schedule.csv) | CSV, cột `date,period,subjects,note`, các môn ngăn bằng dấu gạch đứng |

Quy tắc chung: ngày dạng `YYYY-MM-DD`; buổi là `Sáng`, `Chiều`, `Tối`; tối đa 366 ngày, 12 môn mỗi buổi, tên môn 80 ký tự, ghi chú 200 ký tự; file tối đa 512 KiB, mã hóa UTF-8. Ngày có trong file nhưng không có môn nào được hiện là "Nghỉ học". Ngày không có trong file được hiện là "Chưa có lịch ngày mai".

### Cập nhật lịch

1. Sửa file lịch trong repo lịch (trên web GitHub hoặc bằng git) rồi commit vào nhánh mà URL đang trỏ tới.
2. TV tự tải lại trong khoảng 6 giờ. Muốn có ngay: Quản trị → Nguồn lịch học → "Đồng bộ ngay".
3. "Kiểm tra nguồn" chỉ tải thử và báo kết quả, không thay đổi lịch đang dùng.

Khi tải lỗi (mất mạng, 404, 429, file sai định dạng), TV giữ lịch hợp lệ gần nhất và ghi "(Lịch đã lưu)" cùng lỗi gần nhất trong phần quản trị. GitHub Raw có thể trả bản cũ trong vài phút sau khi commit.

## Tạo APK release

Khóa ký phải nằm ngoài repo. Tạo khóa một lần:

```bash
keytool -genkeypair -v -keystore ~/keys/timecue-release.jks -alias timecue -keyalg RSA -keysize 4096 -validity 10000
```

Tạo file `keystore.properties` ở thư mục gốc của repo (file này và mọi file `*.jks` đã nằm trong `.gitignore`):

```properties
storeFile=/duong/dan/tuyet/doi/timecue-release.jks
storePassword=...
keyAlias=timecue
keyPassword=...
```

Build:

```bash
./gradlew :app:assembleRelease
```

APK nằm ở `app/build/outputs/apk/release/app-release.apk`. Khi không có `keystore.properties`, lệnh trên tạo APK chưa ký (`app-release-unsigned.apk`), không cài được.

### Nâng cấp cùng chữ ký

`adb install -r` chỉ nâng cấp được khi APK mới ký cùng khóa với bản đang cài và `versionCode` không nhỏ hơn. Mỗi lần phát hành, tăng `versionCode` trong `app/build.gradle.kts`. Bản debug và bản release ký khác khóa: muốn đổi giữa hai bản phải gỡ bản cũ (`adb uninstall com.timecue.tv`), và việc gỡ xóa toàn bộ dữ liệu, PIN và quyền đã cấp. Khóa debug khác nhau trên mỗi máy tính, nên APK debug build ở máy khác cũng không nâng cấp đè được. Giữ file khóa release và mật khẩu ở nơi an toàn; mất khóa thì không nâng cấp được bản đã cài.

## Cấu trúc mã nguồn

| Thư mục (`app/src/main/java/com/timecue/tv/`) | Nội dung |
|---|---|
| `ui/` | Thiết lập lần đầu, màn hình chính, quản trị, thống kê, PIN, bản xem thử, view của lời nhắc và hết giờ |
| `usage/` | Nguồn sự kiện Android, suy luận ứng dụng đang mở, đồng hồ giả lập được, reducer đo thời gian, màn hình che |
| `schedule/` | Kiểm tra URL, tải HTTP, đọc JSON/CSV, kho lịch và cache, worker đồng bộ |
| `storage/` | Room (số liệu, cấp thêm giờ, cache lịch), DataStore (cấu hình, PIN) |
| `parent/` | PIN và phiên quản trị |

Mọi chữ hiển thị nằm trong `app/src/main/res/values/strings.xml` (tiếng Việt). Thêm ngôn ngữ khác bằng cách tạo `values-<mã>/strings.xml`. Các từ `Sáng`, `Chiều`, `Tối` trong file lịch là quy ước của file, không đổi theo ngôn ngữ giao diện.
