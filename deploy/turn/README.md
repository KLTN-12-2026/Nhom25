# Triển khai TURN cho DTU MEET

Public port 4200 qua Dev Tunnels không chuyển tiếp media WebRTC. Các file này chuẩn bị Coturn; chúng không tạo VPS hoặc biến laptop sau CGNAT thành máy chủ public.

## Hạ tầng

- Cần Linux host/VPS hoặc Linux VM có IP public trực tiếp hoặc được router NAT/map cổng đầy đủ. Windows Server có thể chạy Linux VM; Docker Desktop không hỗ trợ Windows Server. Không cần cài Docker lên laptop chỉ để tiếp tục chạy frontend/backend.
- Với Windows 10/11, Docker Linux containers/WSL2 cần cấu hình mạng, NAT và firewall riêng; không coi việc mở port 4200 là đã mở TURN. Hướng dẫn này dùng Docker host networking **trên Linux** để tránh nhầm lớp NAT của Docker Desktop.
- Cần inbound **3478 UDP/TCP** và **49160–49260 UDP** ở cả máy chủ và security group/router. Cổng relay phải được map giữ nguyên số cổng. Cần outbound UDP tới peer Internet và đồng bộ đồng hồ máy chủ/backend.
- Dùng 3 tài khoản khác nhau, cùng một backend/signaling. Coturn là máy chủ riêng chuyển tiếp media, không phải host của cuộc họp.

## Chuẩn bị cấu hình trên Windows

Chỉ chạy sau khi có địa chỉ thật của máy chủ TURN:

```powershell
# PublicIp: IPv4 public; RelayIp: IPv4 thực tế của card mạng Linux chạy Coturn.
# Nếu Linux gắn IP public trực tiếp, hai giá trị giống nhau.
.\deploy\turn\prepare-turn.ps1 -PublicIp <IP_PUBLIC> -RelayIp <IP_LINUX> -Realm <TEN_MIEN_TURN>
```

Script sinh secret ngẫu nhiên và hai file trong `runtime/` (đã gitignore), không ghi đè secret có sẵn, không tự mở cổng hay chạy server. Domain trong Realm phải trỏ đúng IP public; cũng có thể dùng IP public làm Realm trong bản thử chưa có TLS. Bảo vệ cả hai file vì cùng chứa shared secret. Không gửi secret lên chat/Git.

Mẫu đặt `user-quota=12`, `total-quota=120` để giới hạn allocation khi thử nghiệm nhóm nhỏ. Cần tính lại quota/băng thông trước khi dùng nhiều người; phân trang camera không làm giảm số kết nối mesh.

## Chạy trên Linux

Chuyển thư mục `deploy/turn` gồm `compose.yaml` và file `runtime/turnserver.conf` sang Linux host. Giữ `runtime/backend.env` ở máy chạy backend; không cần đưa file này vào container. Dùng Docker Engine và Compose đã cài trên Linux:

```sh
cd /duong-dan/turn
docker compose config --quiet
docker compose up -d
docker compose logs --tail=50 coturn
```

Image được ghim `coturn/coturn:4.19.2-r0` theo danh sách tag chính thức được kiểm tra ngày 04/12/2026. Kiểm tra bản cập nhật/security trước khi vận hành lâu dài. Nếu không dùng Docker, có thể cài gói Coturn trên Linux và dùng nội dung `runtime/turnserver.conf` làm cấu hình dịch vụ tương ứng.

Đặt `TURN_URLS` và `TURN_SHARED_SECRET` từ `runtime/backend.env` vào Environment variables của cấu hình Run backend trong IntelliJ, rồi khởi động lại backend. Không ghi đè `application.properties` chứa cấu hình riêng của máy.

## TCP/TLS cho mạng hạn chế

Bản sinh tự động hỗ trợ UDP/TCP cổng 3478, **chưa bật TLS**. Một số mạng chỉ cho TLS/443 sẽ vẫn cần cấu hình thêm:

1. Có domain và certificate hợp lệ cho TURN, key đọc được bởi dịch vụ Coturn.
2. Bỏ `no-tls`; thêm `tls-listening-port=5349`, `cert=/duong-dan/fullchain.pem`, `pkey=/duong-dan/privkey.pem`. Nếu dùng container, mount certificate/key chỉ đọc.
3. Mở 5349 TCP và thêm `turns:DOMAIN:5349?transport=tcp` vào `TURN_URLS`. Chỉ dùng cổng 443 khi listener/NAT thật sự cấu hình và không tranh cổng với dịch vụ khác. `no-dtls` có thể giữ nếu không triển khai DTLS.
4. Khởi động lại Coturn/backend. Không thêm URL `turns:` khi chưa có listener/chứng chỉ hoạt động.

Không tự động mở firewall trong bộ script này. Mỗi môi trường cần mở cổng trên đúng máy, router và security group; TCP test thành công không chứng minh UDP/relay hoạt động.

## Kiểm chứng trong ứng dụng

1. `GET /api/meeting/ice-config` phải có `turnConfigured: true` và `turn:`/`turns:` kèm credential tạm thời. Secret không được trả về. Cấu hình này chưa chứng minh server truy cập được.
2. Mở **Kết nối video → Kiểm tra TURN**: ứng dụng tạo kết nối kiểm tra tạm thời, không lấy camera/micro, tối đa 12 giây cho ICE gathering. Có relay chỉ chứng minh máy đó cấp phát được relay.
3. Vào họp từ 3 máy, có ít nhất một máy ở mạng khác/hotspot. Nhãn **Qua chuyển tiếp** nghĩa là candidate pair được chọn có relay; **Trực tiếp** là kết nối không dùng relay. Chưa xác định được route thì không hiển thị nhãn.
4. Xác nhận nhìn thấy video hai chiều và nghe được tiếng. Kiểm tra `chrome://webrtc-internals`: ICE connected/completed, selected candidate pair, `bytesReceived`/`framesDecoded` tăng khi camera bên kia bật. Không chia sẻ dump thô vì có thông tin mạng.
5. Thử bật camera sau khi vào phòng, đổi thứ tự vào, tạm ngắt mạng rồi kết nối lại. **Thử lại** tải credential mới, giữ thành viên và gửi ICE restart theo bên được chỉ định; không bảo đảm thành công khi mạng/TURN không hoạt động.

## Nguồn chính thức

- [Coturn Docker và tag](https://github.com/coturn/coturn/blob/master/docker/coturn/README.md)
- [Coturn cấu hình đầy đủ](https://github.com/coturn/coturn/blob/master/examples/etc/turnserver.conf)
- [Docker host networking](https://docs.docker.com/engine/network/drivers/host/)
- [Docker Desktop và Windows Server](https://docs.docker.com/desktop/troubleshoot-and-support/faqs/windowsfaqs/)
