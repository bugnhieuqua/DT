# `DT Studio` Android (nền dự án `G:\AudioDT` — Kotlin · Jetpack Compose Material 3)

Hướng dẫn cài đặt môi trường trên máy mới, chạy test, mở Emulator, build APK và bản thiết kế chốt để hợp nhất toàn bộ 10 công cụ vào **1 ứng dụng Android duy nhất (`DT Studio`)** trên nền dự án `G:\AudioDT` *(giữ nguyên tên thư mục `G:\AudioDT`, đổi tên sau)*.

---

## 1. Dự án hiện đang có gì?

```text
G:\AudioDT\
├── app\build.gradle.kts        # applicationId: com.audiodt.app | compileSdk 37.0 | minSdk 24 | ABI split arm64-v8a & x86_64
├── gradle\libs.versions.toml   # Compose BOM, Material 3, Coroutines, OkHttp, Coil, DataStore, CameraX, Navigation, youtubedl-android + ffmpeg
├── gradle\wrapper\             # Gradle 9.3.1 (tự tải khi chạy .\gradlew.bat)
├── debug.keystore              # Keystore ký bản Debug (pass: android, alias: androiddebugkey)
├── my-upload-key.jks           # Keystore ký bản Release (dùng qua biến môi trường)
├── Chay_MayAo_AudioDT.bat      # Mở nhanh máy ảo medium_phone & cài APK
└── app\src\main\java\com\example\
    ├── MainActivity.kt, NhacApplication.kt
    ├── core\                   # ĐÃ CÓ SẴN: YoutubeDlEngine (có locateFfmpegBinary!), YouTubeFastApi, TikTokFallback,
    │                           #            SunoHandler, GoogleDriveHandler, WebMediaHandler, MediaStoreSaver, UrlParser
    ├── service\                # ĐÃ CÓ SẴN: DownloadForegroundService, DownloadSessionHolder
    ├── data\                   # ĐÃ CÓ SẴN: PreferencesRepository (DataStore, không lưu lịch sử)
    └── ui\                     # ĐÃ CÓ SẴN: NhacScreen, NhacViewModel, theme\, components\
```

---

## 2. Cài đặt môi trường trên máy Windows mới

| Thành phần | Phiên bản yêu cầu | Ghi chú |
| :--- | :--- | :--- |
| **JDK** | **JDK 17** ([Eclipse Temurin 17](https://adoptium.net/)) | Đã test trên `17.0.21`. Robolectric ghim `sdk = 34` tương thích JDK 17 *(hoặc dùng JDK 21)*. |
| **Android Studio / Android SDK** | `platforms;android-34`, `platforms;android-37.0`, `build-tools;34.0.0`, `build-tools;36.0.0`, `platform-tools`, `emulator` | Tạo 1 máy ảo AVD (`x86_64`, ví dụ `medium_phone`) trong Device Manager để test trực tiếp. |
| **Gradle** | `9.3.1` | Dùng `.\gradlew.bat` sẵn trong dự án, không cần cài Gradle rời. |

### Bước 2.1 — Kiểm tra JDK & cấu hình Android SDK (PowerShell)

```powershell
# 1) Kiểm tra Java
java -version

# 2) Đặt biến môi trường Android SDK (đổi đường dẫn đúng với máy mới)
$env:ANDROID_HOME = "C:\Users\$env:USERNAME\AppData\Local\Android\Sdk"   # Máy cũ đang để ở G:\Sdk
$env:PATH = "$env:ANDROID_HOME\platform-tools;$env:ANDROID_HOME\emulator;$env:PATH"
adb version
emulator -list-avds
```

Tạo tệp `local.properties` ở thư mục gốc `AudioDT\` (trỏ đúng thư mục SDK trên máy mới):
```properties
sdk.dir=C\:\\Users\\<TenBan>\\AppData\\Local\\Android\\Sdk
```

### Bước 2.2 — Khôi phục `debug.keystore` (chỉ chạy nếu không copy file này từ máy cũ)

```powershell
keytool -genkey -v -keystore .\debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
```

---

## 3. Chạy test, Build APK & Chạy trên Emulator / Điện thoại

Mở PowerShell tại thư mục `AudioDT\`:

```powershell
# 1) Chạy toàn bộ Unit Test (hiện có 30/30 NhacCoreUnitTest + Robolectric)
.\gradlew.bat testDebugUnitTest

# 2) Build APK Debug (xuất 2 bản tách ABI)
.\gradlew.bat assembleDebug
```

**Đầu ra APK Debug:**
- **Điện thoại Android thật (64-bit):** `app\build\outputs\apk\debug\AudioDT-arm64-v8a-debug.apk`
- **Máy ảo PC (Emulator):** `app\build\outputs\apk\debug\AudioDT-x86_64-debug.apk`

```powershell
# 3A) Chạy trên máy ảo Emulator (đổi tên AVD đúng theo emulator -list-avds)
Start-Process emulator -ArgumentList "-avd", "medium_phone", "-no-metrics"
adb wait-for-device
adb install -r -g ".\app\build\outputs\apk\debug\AudioDT-x86_64-debug.apk"
adb shell am start -n "com.audiodt.app/com.example.MainActivity"

# 3B) Hoặc cài trực tiếp lên điện thoại thật (bật USB Debugging trước)
adb devices
adb install -r -g ".\app\build\outputs\apk\debug\AudioDT-arm64-v8a-debug.apk"
adb shell am start -n "com.audiodt.app/com.example.MainActivity"
```

**Build bản Release (ký bằng `my-upload-key.jks`):**
```powershell
$env:KEYSTORE_PATH = "$PWD\my-upload-key.jks"
$env:STORE_PASSWORD = "<mat-khau-keystore>"
$env:KEY_PASSWORD = "<mat-khau-key>"
.\gradlew.bat assembleRelease
# Đầu ra: app\build\outputs\apk\release\AudioDT-arm64-v8a-release.apk
```

---

## 4. Bản thiết kế chốt **`DT Studio` Android** (dùng để tiếp tục dựng trên máy mới)

### 4.1. Nguyên tắc giao diện (`ui-ux-pro-max` + `DaiThangUX` + `ponytail`)
- **100% Jetpack Compose Material 3 native** trên nền `G:\AudioDT` (đổi tên thư mục sau).
- **Nhận diện:** Tên hiển thị **`DT Studio`**, logo 3D mới chữ **`DT`** tông xanh Cobalt `#2563eb`.
- **Bảng màu 60–30–10:** Mặc định **Dark mode** (`#0d1117` nền, `#161b22` thẻ, viền hairline `rgba(255,255,255,0.08)`), nút đổi Sáng/Tối 1 chạm, duy nhất 1 màu nhấn `#2563eb`, `tabular-nums`, icon vector đồng nhất (không emoji làm icon), **không lưu lịch sử**.
- **Thanh điều hướng Icon-Only + Nhãn chữ hiện nổi rồi tự biến mất (Floating Tooltip), tối ưu cả Điện thoại lẫn Tablet/Màn hình lớn:**
  - **Không hiện chữ cố định** trên thanh điều hướng — kích thước icon luôn cố định (không xô lệch), tab đang mở chỉ **sáng nổi bật** để nhận biết vị trí.
  - **Nhãn chữ hiện nổi lơ lửng (floating pill `Popup`/`TooltipBox`) rồi tự ẩn:** khi **hover chuột** (tablet/PC/Emulator) thì hiện nổi ngay cạnh icon và ẩn khi rê ra; trên **điện thoại cảm ứng** khi chạm chuyển tab hoặc nhấn giữ thì hiện nổi thoáng ~1,2 giây rồi tự biến mất mượt.
  - **Responsive:** `< 600dp` (điện thoại) dùng thanh đáy `NavigationBar` + bố cục 1 cột tối ưu 1 tay (`≥ 48dp`); `≥ 600dp` (tablet/ngang/PC) dùng Top Bar ngang + bố cục 2 cột Master–Detail + phím tắt `Ctrl+K` tìm nhanh công cụ.
  - Mặc định 3 icon ghim (**Tải nhạc**, **Nén video**, **QR**) + **`Xem thêm`**; tự ghim thêm tối đa 2 công cụ yêu thích từ `Xem thêm` (nhớ tab cuối, lần đầu vào thẳng **Tải nhạc**).
  - Chuyển tab không hủy tác vụ đang chạy (`ForegroundService` chạy nền + chấm Cobalt & `%` trên icon tab).

### 4.2. Danh sách 10 công cụ (9 màn hình, 3 nhóm trong `Xem thêm`) & tái sử dụng lõi sẵn có
1. **Nhóm Tải về:**
   - `Tải nhạc & Video` — dùng ngay `NhacScreen` + `YoutubeDlEngine` + `SunoHandler` + `WebMediaHandler` có sẵn.
   - `Tải tệp Drive` — tái dùng `GoogleDriveHandler.kt` có sẵn, mở rộng lọc `Tất cả / Ảnh / Video / Tài liệu` + tick chọn.
2. **Nhóm Video & Âm thanh** *(tái dùng chung binary FFmpeg nhúng sẵn trong `youtubedl-android-ffmpeg` qua `FfmpegRunner.kt` → **+0 MB APK**)*:
   - `Nén video` — port cố vấn chống vỡ hình `analyze_compression` từ `G:\Python\NenVideo\videodt.py` (cảnh báo đỏ + nút `Áp dụng`, chọn mức nhanh/MB, cắt đoạn, tắt tiếng, tổng kết tiết kiệm + xem nhanh).
   - `Tách MP3 từ video` (`128 / 192 / 320 kbps`).
   - `Cắt & Ghép video` (`-c copy` siêu tốc không giảm nét).
   - `Tạo ảnh động GIF` (`palettegen` / `paletteuse`).
3. **Nhóm Ảnh, QR & PDF:**
   - `Tạo & Quét QR` (2 tab con: Tạo PNG `1024×1024` kèm logo giữa & Quét từ ảnh/CameraX bằng `com.google.zxing:core` ~500 KB).
   - `Nén & Đổi đuôi ảnh` (`JPG/PNG/WEBP` bằng `Bitmap.compress` sẵn có, **+0 MB APK**).
   - `Ảnh → PDF` (`android.graphics.pdf.PdfDocument` sẵn có, **+0 MB APK**).
   - `Gộp & Tách PDF` (`com.tom-roush:pdfbox-android`).
4. **Cuối `Xem thêm`:** 1 thẻ gọn `Xóa nền ảnh AI` gắn nhãn `Sắp có`.

### 4.3. Lộ trình 2 Chặng
- **Chặng 1:** Nâng cấp `G:\AudioDT` thành khung **`DT Studio`** (logo 3D mới, `StudioShell` responsive phone/tablet + thanh điều hướng icon-only sáng nổi + nhãn chữ hiện nổi lơ lửng khi hover/chạm rồi tự biến mất, Tìm nhanh, `Xem thêm` có nút Ghim, 3 công cụ lõi: `Tải nhạc` sẵn có + `Nén video` dùng `FfmpegRunner` + `Tạo & Quét QR`). Build & cài lên Emulator `medium_phone`, chụp ảnh dọc/ngang Dark/Light để duyệt giao diện.
- **Chặng 2:** Thêm nốt 6 công cụ mới (`Tải tệp Drive`, `Tách MP3`, `Cắt & Ghép video`, `Tạo GIF`, `Nén & Đổi đuôi ảnh`, `Ảnh → PDF`, `Gộp & Tách PDF`), chạy full `testDebugUnitTest assembleDebug` và kiểm chứng thực tế trên Emulator.

### 4.4. Prompt chuyển giao nhanh sang máy mới
Khi mở thư mục `AudioDT\` trên máy mới, dán nguyên câu sau cho AI:

> Đọc `README.md` (mục 4) và triển khai **Chặng 1 của `DT Studio` Android** ngay trên dự án `AudioDT` này (Kotlin + Jetpack Compose Material 3, giữ nguyên tên thư mục đổi sau). Thanh điều hướng chỉ hiện icon sáng nổi khi chọn (không hiện chữ cố định, không xô lệch), nhãn chữ dạng hiện nổi lơ lửng (floating tooltip) khi hover hoặc chạm/nhấn giữ rồi tự biến mất mượt, tối ưu cả điện thoại (<600dp) lẫn màn hình lớn (>=600dp), tái dùng `YoutubeDlEngine`/FFmpeg sẵn có cho `Nén video` (có cố vấn chống vỡ hình) + thêm `Tạo & Quét QR` (`ZXing`) + trang `Xem thêm` 3 nhóm có nút Ghim. Xong Chặng 1 chạy `testDebugUnitTest assembleDebug`, cài lên Emulator và chụp ảnh Dark/Light cho tôi duyệt trước khi sang Chặng 2.

---

## 5. Tệp nên copy khi chuyển máy & Lỗi thường gặp

- **Nên copy:** `app\src\`, `app\build.gradle.kts`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle\`, `gradlew`, `gradlew.bat`, `debug.keystore`, `my-upload-key.jks` *(giữ kín mật khẩu)*, `README.md`. *(Nên copy kèm `G:\Python\NenVideo\videodt.py` nếu muốn đối chiếu thuật toán cố vấn nén video khi port sang Kotlin.)*
- **Bỏ qua cho nhẹ copy:** `.gradle\`, `build\`, `app\build\`, `.kotlin\`, các file `.apk` cũ.
- *Lưu ý:* `Chay_MayAo_AudioDT.bat` đang ghi cứng `G:\Sdk` và tên APK release cũ — chỉnh lại đường dẫn SDK và đổi tên thành `AudioDT-x86_64-debug.apk` trước khi chạy trên máy mới.

| Lỗi thường gặp | Cách xử lý |
| :--- | :--- |
| `Android SDK 36 requires Java 21` khi chạy test | Giữ `sdk=34` trong `app\src\test\resources\robolectric.properties` khi máy cài JDK 17, hoặc cài JDK 21. |
| `SDK location not found` | Tạo `local.properties` hoặc đặt biến `ANDROID_HOME` trỏ đúng thư mục SDK máy mới. |
| `INSTALL_FAILED_NO_MATCHING_ABIS` | Điện thoại thật cài `AudioDT-arm64-v8a-debug.apk`; máy ảo PC cài `AudioDT-x86_64-debug.apk`. |
