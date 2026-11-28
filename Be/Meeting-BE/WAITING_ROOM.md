# Phòng chờ và quyền tham gia cuộc họp

## Luồng sử dụng

1. Đăng nhập rồi mở liên kết phòng. Host hiện tại vào trực tiếp.
2. Người khác xem phòng chờ, nhập mật mã nếu có rồi gửi yêu cầu.
3. Host/Co-Host mở nút phòng chờ trên thanh điều khiển, duyệt hoặc từ chối từng người.
4. Sau khi được duyệt, frontend xin vé một lần qua API có JWT. Vé được gửi trong thông điệp đầu của WebSocket, không đưa vào URL.
5. Backend tiêu thụ vé, xác minh lại JWT và quyền tham gia rồi mới tạo attendance, gửi danh sách thành viên và signaling.

Host có thể bật/tắt phòng chờ, khóa phòng, đặt hoặc gỡ mật mã. Co-Host chỉ được duyệt/từ chối. Khóa phòng chặn yêu cầu mới; yêu cầu đang chờ/đã duyệt vẫn được xử lý. Tắt phòng chờ không tự duyệt yêu cầu cũ. Mật mã thay đổi chỉ áp dụng cho yêu cầu mới.

## Chính sách đã triển khai

- Phòng chờ mặc định bật, kể cả dữ liệu phòng cũ có cột cấu hình null.
- Danh tính lấy từ JWT và database, không dùng tên/userId người gửi tự khai.
- Tài khoản bị khóa và người bị REMOVE không được xin vào/kết nối/đọc nội dung.
- Yêu cầu là duy nhất theo cặp phòng/tài khoản; gửi lại khi PENDING không gia hạn thời gian chờ.
- PENDING hết hạn sau 10 phút. APPROVED phải kết nối trong 60 giây.
- Vé ngẫu nhiên 256 bit, hiệu lực 30 giây, dùng một lần, ràng buộc phòng/tài khoản/phiên bản quyền.
- Mất kết nối được xin vé mới trong 30 giây; hết khoảng này hoặc chủ động rời thì cần xin lại.
- Sau từ chối phải chờ một phút. Giới hạn 5 lần xin vào/thử mật mã mỗi tài khoản/phòng trong 5 phút; yêu cầu trùng đang chờ không tính thêm. Tối đa 30 lần xin vé mỗi tài khoản trong 5 phút. Bộ đếm tính từ lần thử cuối.
- Mật mã BCrypt; thiết lập dài 6–64 ký tự và tối đa 72 byte UTF-8. Không trả hash cho client.
- Mỗi thông điệp signaling kiểm tra lại tài khoản, cuộc họp và quyền; danh tính/phòng người gửi được thay bằng thông tin kết nối đã xác thực.
- WebSocket chưa xác thực bị đóng sau 10 giây; thông điệp tối đa 64 KiB.
- API join cũ trả 410, không tạo membership để bỏ qua phòng chờ.
- Người chưa vào phòng không thể đọc nội dung cuộc họp đang diễn ra qua ghi chú/chat/bản ghi/tóm tắt/AI. Sau khi kết thúc, thành viên đã tham gia và không bị xóa được đọc lịch sử; ghi chú vẫn giữ phạm vi cá nhân hiện có.
- Ghi nhật ký yêu cầu/duyệt/từ chối/hủy/cập nhật cấu hình vào `meeting_access_audit`. Lịch sử REMOVE/END dùng `meeting_role_history` đã có.
- Duyệt và cập nhật trạng thái dùng khóa hàng phòng trong database; duyệt lần thứ hai trả 409.

## API

Tất cả API dưới đây cần JWT, tiền tố `/api/meetings/{code}`:

| Method | Path | Mục đích |
| --- | --- | --- |
| POST | `/join-requests` | `{ "passcode": "..." }`, gửi yêu cầu |
| GET | `/join-requests/me` | Xem trạng thái của mình |
| DELETE | `/join-requests/me` | Hủy khi chưa kết nối |
| GET | `/join-requests` | Host/Co-Host online xem người chờ |
| POST | `/join-requests/{id}/approve` | Duyệt |
| POST | `/join-requests/{id}/reject` | Từ chối |
| PATCH | `/security` | Host online cập nhật `waitingRoomEnabled`, `locked`, `passcode` |
| POST | `/connection-ticket` | Xin `{ "ticket": "..." }` |

`passcode=null`/không gửi giữ mật mã cũ; chuỗi rỗng gỡ mật mã. Trạng thái: NONE, PENDING, APPROVED, REJECTED, CANCELLED, EXPIRED. Cuộc họp kết thúc trả 409; người bị chặn trả 403.

Giao diện cập nhật trạng thái/danh sách chờ bằng polling mỗi 3 giây, không mở signaling cho người chờ.

## Chạy và kiểm tra

Khởi động lại backend để Hibernate (`ddl-auto=update` hiện có) thêm các cột cấu hình và bảng `meeting_join_request`, `meeting_access_audit`. Khởi động lại frontend; client signaling cũ không tương thích vì nay bắt buộc vé.

Kiểm tra Angular: `node node_modules/@angular/compiler-cli/src/main.js -p tsconfig.app.json --noEmit`.

Kiểm thử backend:

```text
mvn -Dtest=MeetingAdmissionServiceTest,MeetingResourceAccessTest,MeetingRolesServiceTest,WebSocketHandlerTest,MeetingAiControllerTest test
mvn -Dtest=MeetingRoomIntegrationTest test
```

Integration test tạo schema MySQL mới `nhom25_test_<uuid>` trên localhost bằng tài khoản datasource hiện tại, tạo/xóa bảng thử nghiệm, không dùng database ứng dụng. Tài khoản cần quyền tạo schema. Schema rỗng còn lại sau test có thể được dọn bằng công cụ quản trị.

Kiểm tra thủ công bằng hai trình duyệt/tài khoản: Host vào phòng; người khác gửi yêu cầu; xác nhận chưa có camera/audio/chat; duyệt rồi xác nhận kết nối; thử từ chối, hủy, khóa phòng, mật mã sai, REMOVE rồi vào lại, rời rồi xin lại và kết thúc phòng.

## Giới hạn triển khai

- Phiên WebSocket, cache vé và giới hạn số lần thử hiện ở một backend instance. Chạy nhiều instance cần sticky routing hoặc kho phiên/vé/rate limit dùng chung cùng cơ chế thu hồi liên instance.
- Các địa chỉ localhost hiện có dành cho phát triển. Triển khai thật phải cấu hình HTTPS/WSS và origin được phép theo domain, không gửi JWT qua HTTP công cộng.
- Chưa bổ sung xác minh email, MFA, danh sách chỉ người được mời hoặc xác minh danh tính ngoài đời. Các cơ chế này không phải điều kiện để luồng Host duyệt tài khoản đã đăng nhập hoạt động.
- Kết nối media dùng WebRTC P2P hiện có; frontend hợp lệ đóng peer khi người khác bị xóa. Muốn máy chủ cưỡng chế ngắt media kể cả client bị sửa cần kiến trúc SFU kiểm soát luồng media.
