# DT Studio Android - Design System (Berry Rose Gradient, Zalo-Clean)

## 1. Brand Color & Gradient

- **Signature Linear Gradient:** Berry Rose -> Coral Pink (`#E11D48` -> `#FB7185` on Light; `#9F1239` -> `#E11D48` on Dark).
- **Where gradient is used:** Edge-to-edge Top Header bar (bleeding under status bar), primary CTA button, and Adaptive Launcher icon background ONLY.
- **Flat Clean Surfaces (zero border soup):**
  - **Light:** Pure `#FFFFFF` canvas & surface, `#F2F0F2` thin `7dp` section divider bands, `#EBE6E8` `1dp` hairline dividers, `#111113` primary text.
  - **Dark:** `#0F0E11` canvas, `#16141A` surface, `#09080B` `7dp` section divider bands, `#292430` `1dp` hairline dividers, `#FAFAFC` primary text.
- **Restrained Semantics:** Green (`#059669`/`#34D399`) for Done, Red (`#DC2626`/`#EF4444`) for Cancel/Error/Pixelation Risk.

## 2. Standalone 3D Logo

- `res/drawable/ic_dtstudio_logo_3d.png`: Transparent-background cutout of the original 3D glass `DT` sculpture.
- **NO box, NO background fill, NO border, NO `clip(RoundedCornerShape)`** - floats directly on the header gradient and launcher background, preserving its original 3D color in both Light and Dark mode.

## 3. Navigation & Extensible UX

- **4 Consolidated Hubs** on the bottom navigation bar (icon-only + floating pill tooltip on hover/tap, `0px` layout shift):
  1. `Tải về` (auto-detects Media links and Google Drive files/folders)
  2. `Video` (mode Dropdown: Nén video / Tách MP3 / Cắt nhanh / Ghép video / Tạo GIF)
  3. `Ảnh & PDF` (mode Dropdown: Nén ảnh / Ảnh -> PDF / Gộp PDF / Tách PDF)
  4. `QR` (Tạo / Quét từ ảnh)
- **Extensible Dropdowns:** Replace horizontal chip walls with `StudioDropdownField` so future options never wrap or overflow.
- **Smart URL Input:** Clear `x` sits inside the text box (`trailingIcon`), auto-checks link with debounce (no manual Check button), Paste button appears only when clipboard has a new link.
- **No History:** Never persist download/compression/QR history to disk.
