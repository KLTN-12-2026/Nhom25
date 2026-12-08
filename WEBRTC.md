# Video nhiều người và TURN

## Bố cục thích ứng trên điện thoại

Trên web máy tính, lưới tự giới hạn 4/6/9/12 ô mỗi trang dựa trên chiều rộng và chiều cao thực tế của vùng video. Mở chat làm vùng video hẹp lại sẽ tính lại giới hạn; phân trang giữ vùng đang xem gần vị trí cũ. Phóng lớn vẫn giữ đúng người đang được chọn. ResizeObserver được ngắt khi rời phòng.

Giới hạn ô là giới hạn giao diện, không phải giới hạn số người tham gia và không tự giảm số kết nối hoặc băng thông WebRTC mesh. Kiểm thử 28 thẻ video là kiểm thử DOM/bố cục, không phải thử tải 28 camera truyền qua Internet.

- Màn hình dọc hiển thị tối đa 4 ô/trang; 3 người được xếp 2 ô trên, 1 ô căn giữa dưới. Màn hình ngang hiển thị 3 người trên một hàng và tối đa 6 ô/trang.
- Chạm ô video hoặc nút phóng lớn để tập trung một người; nút Về lưới hoặc Escape quay lại bố cục ban đầu. Chuyển trang bằng nút hoặc vuốt ngang.
- Xoay màn hình, phóng lớn và chuyển trang chỉ thay đổi CSS; các thẻ video vẫn tồn tại, không gán lại srcObject hoặc tạo lại RTCPeerConnection. Các ô ngoài trang được ẩn khỏi bố cục.
- Menu điện thoại giữ Thành viên, Micro, Camera, Thêm và Rời phòng. Các chức năng phụ nằm trong Thêm. Chia sẻ màn hình cục bộ được mở lớn và giữ nguyên tỷ lệ hình.
- Kiểm thử DOM xác nhận giữ nguyên video/stream khi phóng lớn, chuyển trang và đổi bố cục. Ảnh QA dùng poster giả và CSS thật, không thay thế việc kiểm tra âm thanh/video trên iPhone thực tế.

Hệ thống hiện dùng mesh: 3 người tạo 3 cặp kết nối media độc lập. Máy chạy backend hoặc host cuộc họp không chuyển tiếp camera. Public port 4200 qua Dev Tunnels chỉ cung cấp web/API/signaling; không thay thế TURN.

## Thay đổi sửa lỗi

- Mỗi cặp chọn một bên tạo offer theo thứ tự username; bên còn lại gửi `request-offer` khi cần phục hồi. Backend chỉ chuyển yêu cầu trong cùng phòng đã xác thực. SDP/ICE được xử lý tuần tự theo từng peer trong `peer-negotiation.ts`. Khi hai offer đồng thời, phía có username lớn hơn rollback, phía còn lại bỏ offer va chạm. Không dùng vòng lặp chờ signalingState. ICE được giữ và lọc theo usernameFragment của SDP được chấp nhận.
- ICE đến trước SDP được giữ lại. Một lỗi không làm hỏng toàn bộ hàng đợi.
- Ô video dựa trên danh sách thành viên của server. `disconnected` không xóa thành viên và không chặn tín hiệu về sau.
- Chờ 8 giây khi gián đoạn; thử ICE restart tối đa 3 lần, cách nhau 12 giây. Kết nối chưa thiết lập có watchdog 20 giây. Sau giới hạn vẫn giữ ô và nút Thử lại. Rời/bị đưa ra hoặc danh sách server bỏ thành viên mới xóa ô.
- `GET /api/meeting/ice-config` yêu cầu JWT, trả STUN và TURN nếu đã cấu hình. Thông tin TURN HMAC có hạn 1 giờ; shared secret chỉ ở backend. Phản hồi không cache. Recovery tải lại credential.

## Cấu hình Coturn thực tế

Bộ cấu hình có thể tạo và triển khai nằm ở [`deploy/turn/README.md`](deploy/turn/README.md). Script PowerShell tạo secret/config cục bộ, không tự mở cổng hoặc khởi động server. Laptop public 4200 qua Dev Tunnels chưa phải máy chủ TURN có IP public.

Trong phòng có mục chẩn đoán kết nối: phân biệt STUN-only, đã cấu hình TURN và lỗi tải cấu hình. **Kiểm tra TURN** chỉ kiểm tra cấp relay, không mở camera/micro và không tự xác nhận video hai chiều. Nhãn cạnh tên dùng candidate pair được chọn để phân biệt **Trực tiếp**/**Qua chuyển tiếp**; không hiển thị địa chỉ IP hay credential. Yêu cầu phục hồi từ peer được bên tạo offer xử lý kể cả khi phía mình vẫn báo connected; thao tác Thử lại được chống bấm trùng và giữ giới hạn phục hồi tự động.

Cần một máy chủ có IP public và đường truyền UDP/TCP, có thể dùng VPS Linux hoặc dịch vụ TURN tương thích Coturn REST. Chưa có máy chủ thì ứng dụng vẫn chạy STUN/direct, không bảo đảm kết nối qua mọi mạng. Không dùng hostname mẫu bên dưới như máy chủ thật.

Trên VPS cài Coturn, tạo `/etc/turnserver.conf` theo mẫu:

```ini
listening-port=3478
fingerprint
use-auth-secret
static-auth-secret=THAY_BANG_CHUOI_NGAU_NHIEN_DAI
realm=turn.ten-mien-cua-ban.vn
min-port=49160
max-port=49260
no-cli
```

Cho phép inbound 3478 UDP/TCP và 49160–49260 UDP ở firewall/security group. Nếu VPS sau NAT, cấu hình `external-ip=IP_PUBLIC/IP_PRIVATE` và map đúng dải cổng relay. Khởi động Coturn bằng cấu hình đó. Đồng bộ thời gian hệ thống vì credential chứa thời gian hết hạn.

Backend cần hai biến môi trường, đặt trong cấu hình chạy IntelliJ hoặc terminal khởi động backend:

```text
TURN_URLS=turn:turn.ten-mien-cua-ban.vn:3478?transport=udp,turn:turn.ten-mien-cua-ban.vn:3478?transport=tcp
TURN_SHARED_SECRET=cùng giá trị static-auth-secret trên Coturn
```

Không đưa shared secret vào source, frontend hoặc Git. Khởi động lại backend; frontend tự lấy cấu hình qua JWT. Nếu cần đi qua mạng chặn UDP, thêm listener TLS, chứng chỉ hợp lệ và URL `turns:turn.ten-mien-cua-ban.vn:5349?transport=tcp` (hoặc cổng TLS được triển khai), mở cổng tương ứng. Cổng TLS chỉ hoạt động khi máy chủ đã cấu hình TLS thực tế.

## Kiểm chứng

1. Khởi động lại backend và frontend, tải lại cả 3 máy. Dùng 3 tài khoản khác nhau, lần lượt vào cùng phòng.
2. Cả 3 máy phải có 3 ô và nhận video của hai người còn lại. Thử đổi thứ tự vào phòng.
3. Trên một máy ngắt mạng vài giây rồi bật lại. Ô thành viên phải giữ nguyên khi server còn coi thành viên đang trong phòng; video tự phục hồi hoặc có nút Thử lại.
4. Rời phòng thật sự: ô phải biến mất trên các máy còn lại. Thử host đưa một người ra khỏi phòng.
5. Mở `chrome://webrtc-internals` trước khi test. Kiểm tra trạng thái kết nối của từng cặp và candidate pair được chọn. Với mạng phải qua TURN, candidate phải có loại `relay`; không có relay thì kiểm tra Coturn/firewall/credential. Không chia sẻ nguyên bản dump vì có thông tin mạng.
6. Test thêm một máy qua Wi-Fi khác hoặc hotspot. Test headless cùng máy không xác minh NAT, Wi-Fi isolation hoặc TURN public.

Kiểm thử tự động có mô phỏng gián đoạn, giới hạn retry, ICE trước SDP, offer va chạm và ba cặp RTCPeerConnection thật chạy Chrome headless với video canvas (không dùng camera/micro thật).

Nguồn cấu hình: [WebRTC TURN](https://webrtc.org/getting-started/turn-server), [Coturn config mẫu](https://github.com/coturn/coturn/blob/master/examples/etc/turnserver.conf), [MDN perfect negotiation](https://developer.mozilla.org/en-US/docs/Web/API/WebRTC_API/Perfect_negotiation).

## Thiết bị trước khi vào phòng và bảng thành viên

Camera/micro mặc định tắt. Trong phòng chờ, người dùng có thể bật xem trước, thử mức âm và chọn thiết bị; stream này chỉ chạy cục bộ, chưa được gửi qua WebRTC. Host hoặc người đã được duyệt bấm **Vào cuộc họp**; người gửi yêu cầu tham gia sẽ kết nối khi được duyệt. Chỉ khi backend cấp vé hợp lệ mới mở kết nối phòng. Stream xem trước được tái sử dụng; hủy, bị từ chối, hết hạn hoặc rời trang sẽ dừng thiết bị.

Khi bật camera sau lúc vào phòng, track nhận từ transceiver có thể không có `RTCTrackEvent.streams[0]`. Frontend phải gom `event.track` vào stream riêng cho từng kết nối và gắn stream đó vào video; không bỏ qua track streamless. Khi track unmute, gọi phát lại video. Nếu trình duyệt chặn autoplay có âm thanh, giao diện báo người dùng tương tác với trang. Tắt micro chỉ đổi huy hiệu cạnh tên, không phủ nền tối lên camera.

Bảng thành viên có tìm kiếm tên không dấu, ưu tiên người giơ tay, trạng thái camera/micro và menu theo quyền. Dấu `?` nghĩa là chưa nhận trạng thái thiết bị. Host/Co-Host gửi `REQUEST_VIDEO` qua API quản lý hiện có; backend kiểm tra quyền và gửi đến đúng người nhận. Camera chỉ bật khi người nhận chọn đồng ý. Thành viên thường không được điều khiển người khác; Co-Host không điều khiển Host. Khởi động lại backend và tải lại frontend sau khi cập nhật.

Kiểm tra thực tế: chọn thiết bị khi đang chờ, hủy lúc trình duyệt đang hỏi quyền, vào phòng khi tắt cả hai thiết bị rồi bật lại, gửi/đồng ý/bỏ qua yêu cầu bật camera, thử quyền trên ba tài khoản. Chức năng tắt micro tất cả và tắt micro khi vào phòng chưa nằm trong đợt này.
