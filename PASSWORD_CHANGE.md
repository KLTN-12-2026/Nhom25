# Đổi mật khẩu bằng mật khẩu hiện tại và OTP

Admin/User mở menu tài khoản → **Đổi mật khẩu**, hoặc **Thông tin cá nhân → Bảo mật — Đổi mật khẩu**. Route mới: `/pages/components/account-password`, có kiểm tra đăng nhập và vai trò. Route `/auth/change-password` cũ vẫn dành cho quên mật khẩu qua reset token.

1. Nhập mật khẩu hiện tại, mật khẩu mới và xác nhận. Mật khẩu mới cần 8–64 ký tự, tối đa 72 byte UTF-8, khác mật khẩu hiện tại; giữ nguyên khoảng trắng và cho phép ký tự đặc biệt.
2. Backend xác định tài khoản từ JWT, kiểm tra mật khẩu bằng BCrypt và gửi OTP **6 chữ số** đến email đang lưu. Frontend chỉ hiện email che một phần. Không nhận email/tài khoản đích từ trình duyệt.
3. OTP có hiệu lực **5 phút**, tối đa **5 lần nhập sai**, chỉ dùng một lần và ràng buộc với chính JWT của yêu cầu, tài khoản và mật khẩu dự định đổi. OTP và reset token quên mật khẩu là hai luồng độc lập. Mật khẩu mới chỉ lưu dạng BCrypt hash trong challenge phía server trước khi xác nhận; không ghi vào local/session storage hoặc log.
4. Chờ **60 giây** trước khi gửi lại. Mã gửi lại thay thế request/mã cũ. Hết hạn hoặc nhập sai 5 lần: bắt đầu lại. Sai mật khẩu hiện tại 5 lần sẽ chặn yêu cầu tiếp trong 5 phút.
5. Xác nhận thành công: cập nhật password hash và tăng `User.tokenVersion` trong cùng transaction; xóa challenge, báo **Đổi mật khẩu thành công** và đăng xuất trình duyệt. JWT cũ bị từ chối; kết nối signaling/STOMP cũ được kiểm tra và đóng định kỳ tối đa khoảng 5 giây khi backend hoạt động bình thường.

Tài khoản Google nhận hướng dẫn đổi mật khẩu tại Google. Thay đổi email/password/tokenVersion trong lúc chờ sẽ làm challenge không dùng được. Không gửi email thật trong kiểm thử.

## Tài khoản bị khóa

`User.status = true` có nghĩa là tài khoản bị khóa. Đặt lại mật khẩu bằng OTP không tự mở khóa tài khoản; cần thao tác mở khóa của Admin trong quản lý người dùng. Đăng nhập đúng mật khẩu của tài khoản khóa trả HTTP 403 và hướng dẫn liên hệ Admin; sai mật khẩu vẫn trả thông báo chung HTTP 401, không tiết lộ trạng thái khóa. JWT cũ của tài khoản khóa luôn bị từ chối.

## Cấu hình và vận hành

- Khởi động lại backend/frontend sau cập nhật. Cần SMTP của backend hoạt động như luồng quên mật khẩu.
- Cột mới: `user.token_version`, số nguyên `BIGINT NOT NULL DEFAULT 0`. Với cấu hình Hibernate `ddl-auto=update`, Hibernate bổ sung khi khởi động. Nếu môi trường quản lý schema thủ công, tạo cột trước khi chạy phiên bản mới: `ALTER TABLE user ADD COLUMN token_version BIGINT NOT NULL DEFAULT 0;` (chỉ chạy nếu cột chưa tồn tại).
- JWT cũ chưa có claim phiên bản được coi là phiên bản 0; sau lần đổi mật khẩu đầu tiên sẽ bị thu hồi. JWT mới có `jti` riêng cho từng lần đăng nhập.
- Challenge, cooldown và bộ đếm sai nằm trong bộ nhớ backend, giới hạn dung lượng. Khởi động lại backend làm mất yêu cầu đang chờ; người dùng cần yêu cầu mã mới. Nếu triển khai nhiều instance cần kho OTP/rate limit dùng chung, chẳng hạn Redis, trước khi mở rộng.
- Gửi email lỗi sẽ không đổi mật khẩu; thông báo người dùng thử lại sau. Không bật log HTTP request body cho ba endpoint này.

## API

- `POST /api/user/change-password/otp`: JWT + `currentPassword`, `newPassword`, `confirmPassword`. Trả `requestId`, `maskedEmail`, `expiresInSeconds`, `retryAfterSeconds`.
- `POST /api/user/change-password/resend`: cùng JWT + `requestId`. Trả requestId mới; requestId cũ mất hiệu lực.
- `POST /api/user/change-password/confirm`: cùng JWT + `requestId`, `otp`. Không gửi lại mật khẩu. Thành công trả `message` rồi người dùng đăng nhập lại.

Kiểm tra thủ công: hai vai trò, sai mật khẩu hiện tại, xác nhận không khớp, OTP sai/hết hạn/gửi lại, tài khoản Google, SMTP không hoạt động, mật khẩu cũ/mới và phiên trên máy khác. Không chia sẻ OTP hoặc JWT trong ảnh/log.
