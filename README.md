# 📱 ESP32 TFT Image Sender (Android App)

Ứng dụng Android được xây dựng bằng **Kotlin** và **Jetpack Compose**, đóng vai trò là trạm điều khiển và gửi dữ liệu hình ảnh cho thiết bị ESP32-S3 qua kết nối **Bluetooth Low Energy (BLE)**.

## ✨ Tính năng chính
- **Tự động kết nối:** Quét và kết nối nhanh với thiết bị có tên `ESP32_Display`.
- **Xử lý ảnh thông minh:**
    - **Auto-Crop:** Tự động cắt ảnh thành hình vuông (1:1) từ tâm để phù hợp với màn hình TFT.
    - **Smart Scaling:** Tự động resize ảnh về chuẩn 240x240 pixels.
    - **RGB565 Conversion:** Chuyển đổi định dạng ảnh Android sang chuẩn dữ liệu nhị phân 16-bit (RGB565) cho vi điều khiển.
- **Tối ưu truyền tải:** - Sử dụng cơ chế cắt nhỏ dữ liệu (Chunking) để truyền ổn định qua BLE.
    - Tùy chỉnh **MTU (517 bytes)** để tăng tốc độ gửi ảnh.
- **Giao diện hiện đại:** - Thanh tiến trình (Progress Bar) hiển thị thời gian thực.
    - Điều khiển bật/tắt đèn nền màn hình từ xa.
    - Chụp ảnh trực tiếp từ Camera hoặc chọn từ Thư viện.

## 🛠 Yêu cầu hệ thống
- **Android:** API 21 (Lollipop) trở lên.
- **Quyền hạn (Permissions):** - Bluetooth Scan & Connect (Android 12+).
    - Fine Location (Android 11 trở xuống).
    - Camera (để chụp ảnh trực tiếp).

## 🚀 Cách hoạt động của Code
1. **BluetoothGattCallback:** Quản lý vòng đời kết nối, khám phá Service và Characteristic.
2. **processAndSend():** - Xử lý lỗi `HARDWARE Bitmap` trên các dòng Android đời mới.
    - Chuyển đổi pixel sang mảng byte chuẩn RGB565.
3. **sendNextChunk():** Gửi từng gói dữ liệu nhỏ (500 bytes) và đợi phản hồi từ ESP32 trước khi gửi gói tiếp theo để tránh tràn bộ đệm.

## 📝 Thông số kỹ thuật BLE
Dùng để đồng bộ với Code ESP32:
- **Service UUID:** `12345678-1234-1234-1234-1234567890ab`
- **Image UUID:** `abcd1234-1234-1234-1234-abcdef123456`
- **Backlight UUID:** `abcd1234-1234-1234-1234-abcdef999999`

## 📦 Cài đặt
1. Mở project bằng **Android Studio**.
2. Đảm bảo file `build.gradle` đã khai báo đủ các dependency cho **Jetpack Compose** và **Bluetooth LE**.
3. Build APK và cài đặt lên điện thoại.

---
*Lưu ý: Đảm bảo thiết bị ESP32 đã được bật và đang phát tín hiệu quảng bá (Advertising) trước khi nhấn "Tìm thiết bị".*
