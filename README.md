# DT Studio

Bộ công cụ đa năng 100% offline-first cho **Android (`DT`)** và **Windows (`DT.exe`)**, tự động cập nhật trực tiếp từ GitHub Releases (`bugnhieuqua/DT`).

- **Phiên bản Android hiện tại:** `v1.4.3` (`versionCode = 8`, `applicationId = com.audiodt.app`)
- **Bản APK khuyến nghị:** `DT-arm64-v8a-slim.apk` (`56.87 MB`, R8 + rút gọn tài nguyên, ký chung `debug.keystore` để cài đè từ `v1.4.2`)
- **Phiên bản Windows hiện tại:** `DT.exe` (`34.67 MB`, `v1.4.2`, FFmpeg tách rời tự tải 1 lần khi máy chưa có)
- **Giấy phép dự án:** [GNU General Public License v3.0 (GPL-3.0)](./LICENSE)

---

## 1. Tính năng chính

### Android (`E:\DT`)
- **Tải về (MP3 / MP4 / Drive / TikTok):**
  - Hỗ trợ YouTube (InnerTube fast path), TikTok (ưu tiên tải trực tiếp không logo qua TikWM HTTP), Suno, Google Drive (tải video, nhạc, ảnh và tệp thường), liên kết web trực tiếp.
  - MP3 **không tải và không nhúng ảnh bìa/logo**; bỏ qua bước re-encode FFmpeg khi tệp gốc đã là MP3 và không cắt đoạn.
  - Cắt đoạn thời gian, phát hiện link tự động khi dán, tự nhận diện nguồn và chống tải trùng.
- **Xử lý Video:** Nén video (có cố vấn chống vỡ hình), cắt đoạn, tách MP3, gộp video (tự chuẩn hóa độ phân giải và âm thanh im lặng).
- **Ảnh, PDF & Tài liệu chuyển đổi:** Nén/đổi định dạng ảnh (`JPG/PNG/WEBP`), `Ảnh -> PDF`, gộp/tách PDF, `DOCX <-> PDF`.
- **Mã QR:** Tạo QR `1024 x 1024 PNG` (có logo giữa), nút sao chép ảnh QR trực tiếp vào Clipboard, quét từ ảnh và CameraX trực tiếp.
- **Quét tệp trùng & Thùng rác:** Quét SHA-256 2 lớp, đề xuất giữ tệp gốc (người dùng tự chọn xóa), xem và dọn sạch thùng rác.
- **Trình duyệt Tài liệu & Xem Office 100% Offline:**
  - Quét `Tất cả / DOC / Excel / PPT / TXT / PDF` từ `MediaStore` và thư mục SAF đã cấp quyền.
  - Xem trực tiếp trong app không cần mạng: `PDF` (native `PdfRenderer`), `DOCX` (`docx-preview`), `XLSX / XLS / CSV / ODS` (`SheetJS`), `PPTX` (trình dựng slide OOXML cục bộ), `TXT / MD / LOG / JSON / XML` (có tìm chữ & highlight).
  - Tệp cũ `.doc / .ppt` mở bằng ứng dụng ngoài qua menu `Mở bằng app khác`.
  - WebView xem Office khóa hoàn toàn mạng (`blockNetworkLoads = true`, chặn mọi host ngoài `office.dt.local`, chặn path traversal `..`).
- **Bong bóng nổi:** Mặc định tắt, bật trong mục `Xem thêm` (chạy nền, giữ trạng thái đồng bộ, kéo lên đầu kiểu Messenger).
- **Tự cập nhật:** Kiểm tra `https://api.github.com/repos/bugnhieuqua/DT/releases/latest` và cài đè trong app.

### Windows (`DTDesktop`)
- Gồm 7 tab đồng bộ giao diện Berry Rose + Zalo-PC: `Tải về`, `Video`, `Ảnh-PDF`, `QR`, `Trùng`, `Rác`, `Tài liệu` (xóa 1 / xóa nhiều vào Thùng rác Windows, tự đồng bộ khi xóa ngoài Explorer, phân trang 30 dòng).

---

## 2. Cấu trúc & Build nhanh

### Android (`E:\DT`)
Yêu cầu: **JDK 17**, Android SDK (`platforms;android-34`, `platforms;android-37.0`, `build-tools;34.0.0`, `build-tools;36.0.0`).

```powershell
# Chạy toàn bộ unit test (JUnit + Robolectric)
.\gradlew.bat testDebugUnitTest

# Build bản slim khuyến nghị để phát hành (R8 + shrink, ký debug.keystore tương thích cập nhật tại chỗ từ v1.4.2)
.\gradlew.bat assembleSlim

# Build bản debug để lập trình / chạy máy ảo
.\gradlew.bat assembleDebug
```

Đầu ra APK:
- Phát hành gọn nhẹ (điện thoại thật 64-bit): `app\build\outputs\apk\slim\DT-arm64-v8a-slim.apk`
- Phát hành gọn nhẹ (máy ảo `x86_64`): `app\build\outputs\apk\slim\DT-x86_64-slim.apk`
- Debug: `app\build\outputs\apk\debug\DT-arm64-v8a-debug.apk` / `DT-x86_64-debug.apk`

### Windows (`DTDesktop`)
```powershell
cd E:\Python\DTDesktop
.\.venv\Scripts\python.exe -m unittest test_core.py -v
cmd /c "build_dt_exe.bat"
```

---

## 3. Giấy phép dự án (GPL-3.0)

Dự án **DT Studio** được phát hành theo giấy phép **GNU General Public License v3.0 (`GPL-3.0`)**. Xem toàn văn chính thức tại tệp [LICENSE](./LICENSE).

### Quyền và nghĩa vụ chính theo GPL-3.0
- Bạn **được phép** xem, sao chép, sửa đổi và phân phối lại mã nguồn hoặc bản build.
- Nếu bạn phân phối lại bản đã sửa đổi hoặc tích hợp mã nguồn của dự án vào phần mềm khác, bạn **bắt buộc** phải:
  1. Giữ nguyên thông báo bản quyền gốc và toàn văn tệp `LICENSE`.
  2. Ghi rõ các thay đổi đã thực hiện.
  3. Cung cấp toàn bộ mã nguồn tương ứng dưới cùng giấy phép **GPL-3.0**.
- Phần mềm được cung cấp nguyên trạng (**AS IS**), không đi kèm bất kỳ bảo hành nào.

---

## 4. Thư viện mã nguồn mở đang sử dụng (tương thích GPL-3.0)

| Thư viện | Mục đích | Giấy phép |
| :--- | :--- | :--- |
| `youtubedl-android` (`library`, `ffmpeg`) | Tải media và xử lý video/audio trên Android | **GPL-3.0** |
| `yt-dlp` | Trình trích xuất liên kết media | **Unlicense** |
| `FFmpeg` (bản build đi kèm / tải ngoài trên Windows) | Nén, cắt, gộp video và chuyển đổi âm thanh | **GPL / LGPL** |
| `AndroidX` / `Jetpack Compose` / `CameraX` / `DataStore` | Giao diện, lưu cấu hình, quét camera | **Apache-2.0** |
| `OkHttp` / `Coil` / `ZXing` / `PdfBox-Android` | HTTP, hiển thị ảnh, QR, xử lý PDF | **Apache-2.0** |
| `SheetJS` Community (`xlsx.mini.min.js` `0.20.3`) | Xem tệp `XLSX / XLS / CSV / ODS` offline | **Apache-2.0** |
| `JSZip` (`3.10.1`) | Giải nén OOXML (`DOCX`, `PPTX`) trong WebView | **MIT** |
| `docx-preview` (`0.3.3`) | Hiển thị tệp `DOCX` offline trong WebView | **MIT** |
| `pptx-viewer.js` | Bộ dựng slide `PPTX` thuần DOM của DT Studio | **GPL-3.0** |

Chi tiết bản quyền các thư viện JS offline nằm tại [app/src/main/assets/office/THIRD_PARTY_NOTICES.txt](./app/src/main/assets/office/THIRD_PARTY_NOTICES.txt).

---

## 5. Các giấy phép và hành vi KHÔNG được phép sử dụng

### A. Giấy phép KHÔNG được phép tích hợp vào DT Studio
Khi đóng góp code hoặc thêm thư viện mới vào dự án này, **NGHIÊM CẤM** sử dụng các giấy phép/nguồn sau:

| Loại giấy phép | Lý do không được dùng |
| :--- | :--- |
| **GPL-2.0-only** (không có mệnh đề `or later`) | Không tương thích pháp lý với **GPL-3.0**. |
| **AGPL-3.0** | Không phù hợp nếu không chấp nhận nghĩa vụ mở toàn bộ mã nguồn phía máy chủ liên quan. |
| **SSPL / BSL / Commons Clause / Elastic License** | Không phải phần mềm tự do/mã nguồn mở thuần túy (giới hạn mục đích sử dụng thương mại/dịch vụ). |
| **CC-BY-NC / CC-BY-ND** | Hạn chế thương mại (`NC`) hoặc cấm tạo bản phái sinh (`ND`), xung đột với **GPL-3.0**. |
| **Độc quyền / đóng mã nguồn (`Proprietary`, `All Rights Reserved`)** | Không được phép sao chép, phân phối lại hay trộn vào bản build GPL-3.0. |
| **Mã nguồn không có tệp `LICENSE` rõ ràng** | Mặc định thuộc bản quyền đầy đủ của tác giả gốc; không được tự ý đưa vào dự án. |
| **SDK quảng cáo / tracking / thu thập dữ liệu trái phép** | Đi ngược định hướng offline-first và không lưu lịch sử người dùng của DT Studio. |

### B. Hành vi KHÔNG được phép khi sử dụng / phân phối lại
- Gỡ bỏ thông báo bản quyền, tệp `LICENSE` hoặc `THIRD_PARTY_NOTICES.txt`.
- Đóng gói lại dự án thành phần mềm đóng mã nguồn mà không công khai mã nguồn theo **GPL-3.0**.
- Đưa mật khẩu keystore (`*.jks`), khóa ký cá nhân, API key hoặc dữ liệu người dùng vào Git.
- Sử dụng ứng dụng để tải hoặc tái phân phối trái phép nội dung có bản quyền.

---

## 6. Quyền riêng tư & Lưu ý
- Ứng dụng **không lưu lịch sử** liên kết tải về hay tệp đã xem.
- Trình xem Office trong app hoạt động **100% offline** (không gửi tài liệu ra bất kỳ máy chủ nào).
- Nếu phát hiện lỗi hoặc muốn kiểm tra giấy phép trước khi thêm thư viện mới, vui lòng mở Issue trên repository này.
