# J2ME-Loader APK (bản cũ 1.5.6) — hướng dẫn build bằng GitHub Actions

Nguồn: github.com/nikita36078/J2ME-Loader, tag **1.5.6** (Apache-2.0).

## Điểm quan trọng: thư mục ngoài

Bản 1.5.6 dùng thư mục ngoài của máy:

```
/sdcard/J2ME-Loader/
  converted/<tên game>/
    converted.dex      <- file đã convert (bytecode game)
    res.jar            <- tài nguyên đóng gói
    icon.png
    converted.dex.conf <- manifest đã convert
    config.xml         <- cấu hình game
  fs/  data/  configs/ ...
```

Nhờ vậy bạn dán/sửa trực tiếp các file trong `converted/<game>/` bằng
trình quản lý file, **không cần root**, rồi mở lại game trong app.

Manifest của bản này đã có `android:requestLegacyExternalStorage="true"`
và `WRITE_EXTERNAL_STORAGE` nên thư mục trên vẫn dùng được nhờ targetSdk 29.

## Build APK trên GitHub (không cần cài gì ở máy bạn)

1. Tạo repo public mới trên GitHub (ví dụ tên `J2ME-Loader-APK`).
2. Upload toàn bộ thư mục này lên repo (giữ cả thư mục `.github/`).
3. Vào tab **Actions** → workflow **Build APK (J2ME-Loader 1.5.6)** → chờ chạy xong.
4. Tải artifact **`J2ME-Loader-APK`** → bên trong có file `.apk`.
5. Cài APK lên điện thoại, cho phép quyền bộ nhớ khi app hỏi.

Workflow dùng JDK 17 cho sdkmanager rồi chuyển JDK 8 cho Gradle 5.2.1/AGP 3.3.2,
cài `platforms;android-29`, `build-tools;29.0.2`, NDK r20 và build flavor `open`.

## Sau khi cài

1. Mở app, chọn file `.jar` (hoặc `.jad`) của game → app convert và tạo mục game.
2. Kiểm tra thư mục `/sdcard/J2ME-Loader/converted/<game>/`.
3. Muốn sửa file đã convert: dán đè file vào đúng thư mục trên rồi mở lại game.

## Ghi chú

- Đây là bản cũ (2019): giao diện/build cũ nhưng giữ đúng cơ chế thư mục ngoài.
- Android rất mới có thể siết quyền thư mục; nếu `/sdcard/J2ME-Loader` bị chặn
  thì chuyển sang thư mục theo cấu hình như bản master (`Android/data/<package>/files`).
