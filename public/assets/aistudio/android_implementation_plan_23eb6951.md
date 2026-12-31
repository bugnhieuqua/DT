# Kế hoạch triển khai: Ứng dụng Android Native `Nhac` (.apk)

## Mục tiêu & Tổng quan

Xây dựng ứng dụng Android độc lập tại `g:\Python\NhacAndroid` bằng **Kotlin + Jetpack Compose (Material 3)**, nhúng trực tiếp bộ lõi **`youtubedl-android 0.18.1` (`yt-dlp` + `ffmpeg`)**, hỗ trợ tải **MP3** và **MP4 không dính logo** từ YouTube, TikTok, Facebook, Suno, Instagram, SoundCloud, ZingMP3 và hơn 1.000 trang **chạy hoàn toàn trên điện thoại** (không cần bật máy tính, không cần server).

Giao diện áp dụng tiêu chuẩn **DaiThangUX** (1 màn hình gọn, không lưu lịch sử, chuyển Sáng/Tối, 1 màu nhấn duy nhất, nút chạm ≥ 48dp, đủ nút `Dán & Thay thế` / `Xóa trắng` / `Hủy tải` / `×` gỡ tệp).

> [!NOTE]
> **Môi trường đã xác minh trên máy Windows:** Đã có sẵn **JDK 17**, **Android SDK (`G:\Sdk` với `android-34`, `build-tools 34.0.0`)**, **`adb`** và **Google `android` CLI**. Có thể biên dịch trực tiếp ra tệp `.apk` ngay tại máy.

> [!IMPORTANT]
> **Lưu ý về Cookies trên Android:** Khác với PC, Android khóa hộp cát (sandbox) dữ liệu của Chrome/Edge nên app không thể tự đọc cookies trình duyệt hệ thống nếu máy không root. Bản Android sẽ hỗ trợ chọn tệp **`cookies.txt`** (kèm nút `×` gỡ tệp ngay bên cạnh) khi cần tải video riêng tư/giới hạn tuổi.

---

## Kiến trúc hệ thống

```mermaid
flowchart TD
    SHARE["Android Share Sheet\n(Chia sẻ từ TikTok / YT / FB / Suno)"] --> ACT
    ACT["MainActivity (singleTop)\nJetpack Compose UI (DaiThangUX)"]
    VM["NhacViewModel\nStateFlow · Tùy chọn nhẹ (SharedPrefs)"]
    SVC["DownloadForegroundService\n(Tải chạy nền + Thanh thông báo + Nút Hủy)"]

    ROUTER{"Nhận diện nền tảng\nUrlParser.detectPlatform()"}
    SUNO["SunoHandler (OkHttp)\nGiải /s/ → /song/, tải thẳng MP3/MP4 gốc"]
    TIKTOK["TikTok No-Watermark\nyt-dlp lọc bỏ watermark → fallback TikWM API"]
    YTDLP["youtubedl-android 0.18.1\n(yt-dlp + FFmpeg nhúng sẵn)"]

    MS["MediaStoreSaver\nMusic/Nhac/*.mp3 · Movies/Nhac/*.mp4\n(Tự hiện trong Thư viện & Trình nghe nhạc)"]

    ACT <--> VM
    VM --> SVC
    SVC --> ROUTER
    ROUTER -->|suno.com / suno.ai| SUNO
    ROUTER -->|tiktok.com / vm / vt| TIKTOK
    ROUTER -->|Các nền tảng khác| YTDLP
    SUNO --> MS
    TIKTOK --> MS
    YTDLP --> MS
```

---

## Cấu hình Gradle & Đóng gói APK tối ưu (`arm64-v8a`)

| Hạng mục | Cấu hình |
| :--- | :--- |
| **Thư mục dự án** | `g:\Python\NhacAndroid` |
| **Package / App ID** | `com.nhac.downloader` (Tên hiển thị: `Nhac`) |
| **SDK** | `compileSdk = 34`, `targetSdk = 34`, `minSdk = 26` (Android 8.0+) |
| **Kiến trúc ABI** | `abiFilters += listOf("arm64-v8a")` (tối ưu dung lượng ~45–50 MB cho mọi điện thoại 64-bit hiện nay) |
| **Đóng gói native** | `packaging { jniLibs { useLegacyPackaging = true } }` + `android:extractNativeLibs="true"` (bắt buộc để `youtubedl-android` giải nén Python + FFmpeg không lỗi trên Android 10–15) |
| **Thư mục lưu trên máy** | MP3 → `Music/Nhac/` · MP4 → `Movies/Nhac/` qua `MediaStore` (không cần xin quyền "Truy cập tất cả tệp" phức tạp trên Android 10+) |
| **Quyền Android** | `INTERNET`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS` (Android 13+), `WRITE_EXTERNAL_STORAGE` (chỉ áp dụng Android 8–9 với `maxSdkVersion="28"`) |

---

## Các thay đổi dự kiến

### 1. Cấu hình dự án Gradle & Manifest

#### [NEW] [settings.gradle.kts](file:///g:/Python/NhacAndroid/settings.gradle.kts) & [build.gradle.kts](file:///g:/Python/NhacAndroid/build.gradle.kts)
- Khai báo Google Maven + Maven Central, AGP 8.7.x, Kotlin 2.0.x, Compose Compiler plugin.

#### [NEW] [app/build.gradle.kts](file:///g:/Python/NhacAndroid/app/build.gradle.kts)
- Khai báo `abiFilters("arm64-v8a")`, `useLegacyPackaging = true`, Jetpack Compose Material 3, `kotlinx-coroutines-android`, `okhttp:4.12.0`, `io.github.junkfood02.youtubedl-android:library:0.18.1` và `ffmpeg:0.18.1`.

#### [NEW] [app/src/main/AndroidManifest.xml](file:///g:/Python/NhacAndroid/app/src/main/AndroidManifest.xml)
- Khai báo `NhacApplication`, `DownloadForegroundService` (`foregroundServiceType="dataSync"`), và `intent-filter` nhận `ACTION_SEND` (`text/plain`) để xuất hiện trong menu **Chia sẻ** của Android.

---

### 2. Lớp Khởi tạo & Xử lý tải (Data / Engine Layer)

#### [NEW] [NhacApplication.kt](file:///g:/Python/NhacAndroid/app/src/main/java/com/nhac/downloader/NhacApplication.kt)
- Khởi tạo bất đồng bộ `YoutubeDL.getInstance().init(this)` và `FFmpeg.getInstance().init(this)` trên `Dispatchers.IO` ngay khi mở app (không làm đơ giao diện lúc khởi động), phát trạng thái sẵn sàng qua `StateFlow`.

#### [NEW] [UrlParser.kt](file:///g:/Python/NhacAndroid/app/src/main/java/com/nhac/downloader/core/UrlParser.kt)
- Tách URL hợp lệ từ văn bản nhiều dòng (tự lọc chữ thừa khi bấm Chia sẻ từ TikTok/Facebook/Zalo).
- Nhận diện nền tảng (`YouTube`, `TikTok`, `Facebook`, `Suno`, `Instagram`, `SoundCloud`, `Douyin`, `ZingMP3`, `X`, `Web`), phát hiện Playlist, lọc ký tự cấm tên tệp, kiểm tra định dạng thời gian cắt đoạn `MM:SS` / `HH:MM:SS`.

#### [NEW] [SunoHandler.kt](file:///g:/Python/NhacAndroid/app/src/main/java/com/nhac/downloader/core/SunoHandler.kt)
- Giải redirect `suno.com/s/<id>` → `suno.com/song/<uuid>`, đọc metadata từ HTML/JSON nhúng (`og:title`, `og:audio`, `og:video`, `og:image`).
- Chế độ MP3: tải trực tiếp MP3 gốc (chuyển bitrate / cắt đoạn qua FFmpeg nếu cần).
- Chế độ MP4: tải trực tiếp MP4 gốc của Suno (**không ghép ảnh thành MP4**; báo lỗi rõ nếu bài không có MP4 gốc).

#### [NEW] [TikTokFallback.kt](file:///g:/Python/NhacAndroid/app/src/main/java/com/nhac/downloader/core/TikTokFallback.kt)
- Khi tải TikTok qua `yt-dlp`, lọc bỏ định dạng dính `watermark`. Nếu bị chặn hoặc không có luồng sạch, tự động chuyển sang gọi TikWM API (HD không logo) qua OkHttp và tải luồng trực tiếp có tiến độ + hỗ trợ hủy.

#### [NEW] [MediaStoreSaver.kt](file:///g:/Python/NhacAndroid/app/src/main/java/com/nhac/downloader/core/MediaStoreSaver.kt)
- Kiểm tra tệp trùng trong `Music/Nhac` hoặc `Movies/Nhac`, hỗ trợ 3 chế độ `Bỏ qua` / `Tự đánh số (1)` / `Ghi đè`.
- Ghi tệp hoàn chỉnh từ thư mục tạm của app sang `MediaStore` (Android 10+) hoặc `Environment.getExternalStoragePublicDirectory` + `MediaScannerConnection` (Android 8–9) để hiện ngay trong Thư viện & trình phát nhạc.

#### [NEW] [DownloadForegroundService.kt](file:///g:/Python/NhacAndroid/app/src/main/java/com/nhac/downloader/service/DownloadForegroundService.kt)
- Chạy hàng đợi tải trên nền, cập nhật tiến trình (`%`, tốc độ, mục `X/Y`) đồng thời lên UI và thanh thông báo Android.
- Nút **`Hủy tải`** (cả trong app lẫn ngay trên thanh thông báo) gọi `YoutubeDL.getInstance().destroyProcessById(processId)` + hủy OkHttp call và xóa sạch thư mục tạm ngay lập tức.

---

### 3. Lớp Giao diện chuẩn DaiThangUX (Jetpack Compose)

#### [NEW] [Theme.kt](file:///g:/Python/NhacAndroid/app/src/main/java/com/nhac/downloader/ui/Theme.kt)
- Bảng màu 60–30–10 với 1 màu nhấn duy nhất (`#3B82F6` Tối / `#2563EB` Sáng), viền hairline `1.dp`, chữ dễ đọc ≥ 12sp, số liệu `fontFeatureSettings = "tnum"`.

#### [NEW] [NhacScreen.kt](file:///g:/Python/NhacAndroid/app/src/main/java/com/nhac/downloader/ui/NhacScreen.kt) & [MainActivity.kt](file:///g:/Python/NhacAndroid/app/src/main/java/com/nhac/downloader/MainActivity.kt)
- **Thanh đỉnh:** Tên `Nhac`, badge nền tảng nhận diện tự động, nút **`Cập nhật yt-dlp`** 1 chạm và nút chuyển **Sáng / Tối**.
- **Khối nhập liên kết:** Ô nhập hỗ trợ 1 hoặc nhiều dòng + 3 nút gọn 1 chạm: **`Dán & Thay thế`**, **`Xóa trắng`**, **`Kiểm tra`** + thẻ xem trước nhỏ gọn có nút `×`.
- **Khối tùy chọn tải:** Nút chọn **`MP3` | `MP4`**, chọn chất lượng (`320/192/128 kbps` hoặc `Cao nhất/1080p/720p/480p`), công tắc **`Cắt đoạn`** (`Từ` – `Đến`), chọn **`cookies.txt`** (kèm nút `×` gỡ tệp).
- **Hành động & Hàng đợi phiên:** Nút **`Tải xuống`** / **`Hủy tải`**, thanh tiến trình + thông số trực tiếp, danh sách hàng đợi trong phiên hiện tại (chạm vào mục `Xong` để mở thẳng tệp phát ngay), không lưu lịch sử xuống đĩa.
- **Hộp thoại tùy biến:** Chỉ hiện khi gặp Playlist (`Chỉ tải bài này` / `Tải cả danh sách`) hoặc tệp trùng (`Bỏ qua` / `Tự đánh số (1)` / `Ghi đè` + checkbox `Áp dụng cho cả hàng đợi`).

---

## Kế hoạch kiểm chứng (Verification Plan)

### 1. Kiểm thử tự động & Biên dịch APK
- Chạy unit test JVM trên Windows:
  ```powershell
  cd g:\Python\NhacAndroid; .\gradlew.bat testDebugUnitTest
  ```
  Xác minh `UrlParser`, `SunoHandler` parser, bộ tạo tên tệp không trùng và kiểm tra mốc thời gian `Trim`.
- Biên dịch ra tệp APK thật:
  ```powershell
  cd g:\Python\NhacAndroid; .\gradlew.bat assembleDebug
  ```
- Kiểm tra tệp đầu ra `g:\Python\NhacAndroid\app\build\outputs\apk\debug\app-debug.apk`:
  - Xác minh tồn tại, dung lượng tối ưu (chỉ chứa `lib/arm64-v8a`), có đầy đủ thư viện `libpython.zip.so` & `libffmpeg.zip.so`, và rà soát microcopy chuẩn DaiThangUX.

### 2. Kiểm thử cài đặt trên thiết bị / giả lập (nếu có)
- Nếu bạn cắm điện thoại Android qua USB (bật USB Debugging) hoặc bật máy ảo Android, có thể cài thẳng qua `adb install` / `android install` hoặc copy tệp `app-debug.apk` vào điện thoại để cài trực tiếp và thử luồng **Chia sẻ từ TikTok/YouTube → Nhac**.
