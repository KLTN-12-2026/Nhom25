# DTU MEET · Nhóm 25

**Đề tài khóa luận** · Xây dựng nền tảng họp trực tuyến tích hợp AI tự động tóm tắt và quản lý biên bản cuộc họp<br>
**Giảng viên hướng dẫn** · ThS. Nguyễn Minh Nhật, Nguyễn Phan Đức Thành

DTU MEET giúp nhóm làm việc tổ chức cuộc họp ngay trên trình duyệt và tra cứu lại những gì đã ghi chú. Sau nhiều buổi họp, người dùng có thể hỏi trợ lý AI *“Tuần này nhóm đã thống nhất những việc gì? Đề xuất kế hoạch cho tuần tới.”* Trợ lý sử dụng ghi chú cá nhân đã lưu làm căn cứ trả lời.

## Chức năng chính

| Giai đoạn | Chức năng |
| --- | --- |
| Trước cuộc họp | Đăng ký, đăng nhập bằng mật khẩu hoặc Google, xác minh OTP qua email. Tạo phòng ngay hoặc lên lịch, gửi thư mời và tham gia bằng mã hoặc liên kết. |
| Trong cuộc họp | Host và Co-host duyệt phòng chờ, quản lý thành viên. Người tham gia có thể gọi video, chia sẻ màn hình, nhắn tin, giơ tay, gửi biểu cảm và ghi chú cá nhân. |
| Sau cuộc họp | Xem lịch sử, tạo bản tóm tắt từ bản ghi, tra cứu ghi chú theo phòng hoặc thời gian và đề xuất công việc tiếp theo. |
| Quản lý hệ thống | Thành viên tích điểm, đổi quà và nâng cấp VIP qua VNPay. Quản trị viên quản lý tài khoản, phần thưởng và theo dõi doanh thu. |

<details>
<summary><strong>So sánh tài khoản thường và VIP · 49.000 đồng / 30 ngày</strong></summary>

| Quyền lợi mặc định | Thường | VIP |
| --- | ---: | ---: |
| Thời lượng phòng do tài khoản tạo | 40 phút | 120 phút |
| Lượt hỏi AI mỗi ngày | 3 | 15 |
| Lượt tóm tắt trong 30 ngày | 1 | 5 |
| Xuất bản tóm tắt của cuộc họp có quyền truy cập | Không | Có |

[Chính sách VIP](Be/Meeting-BE/src/main/java/org/example/meetingbe/service/vip/VipPolicy.java) được áp dụng tại backend. Thời hạn phòng chốt theo gói của người tạo khi phòng bắt đầu. AI còn có hạn mức dùng chung toàn hệ thống.

</details>

## Kiến trúc và công nghệ

| Thành phần | Công nghệ và vai trò |
| --- | --- |
| [Frontend](Fe/project/src/app) | Angular 9.1, TypeScript và RxJS quản lý giao diện và dữ liệu bất đồng bộ. Bootstrap 5.3.2, CSS, Font Awesome và ngx-toastr phục vụ bố cục, biểu tượng và thông báo. |
| [Backend](Be/Meeting-BE/src/main/java/org/example/meetingbe) | Java 17, Spring Boot 3.4.4 và Spring Security. Controller nhận yêu cầu REST, Service kiểm tra quyền và xử lý nghiệp vụ, Repository truy cập dữ liệu qua Spring Data JPA và Hibernate. |
| [Dữ liệu](db/meeting.sql) | MySQL 8 lưu tài khoản, phòng, lịch, ghi chú cá nhân, giao dịch và quyền VIP. |
| [Trợ lý AI](Be/Meeting-BE/src/main/java/org/example/meetingbe/service/meetingAi) | Backend chọn ghi chú từ bảng `meeting_note` theo tài khoản và câu hỏi, rồi cung cấp ngữ cảnh cho Gemini. Mô hình không được huấn luyện lại mỗi khi lưu ghi chú. |

**Âm thanh và video đi theo đường nào?** Hai trình duyệt trao đổi thông tin kết nối qua WebSocket `/signaling`, sau đó truyền âm thanh và video trực tiếp bằng WebRTC. Nếu mạng chặn kết nối trực tiếp, [TURN](deploy/turn) chuyển tiếp dữ liệu. Kênh `/ws` dùng STOMP qua SockJS cho tin nhắn và sự kiện.

## Chạy thử trên máy cá nhân

Chuẩn bị **JDK 17**, **MySQL 8**, **Node.js 12.22.12** và **npm 6.14.16** theo [cấu hình dự án](Fe/project/package.json). Mở hai cửa sổ PowerShell tại thư mục gốc của kho mã.

**1. Khởi tạo dữ liệu và chạy backend** · Khởi động MySQL trên cổng 3306. Chỉ chạy lệnh nhập SQL nếu chưa có database `meeting`. Với dữ liệu có sẵn, hãy sao lưu trước khi chạy vì Hibernate có thể cập nhật cấu trúc bảng.

```powershell
# Chỉ chạy lần đầu trên máy chủ chưa có database meeting
mysql -u root -p -e "source db/meeting.sql"

Set-Location Be/Meeting-BE
$mysql = Get-Credential -Message "Tài khoản MySQL cho DTU MEET"
$env:SPRING_DATASOURCE_URL = "jdbc:mysql://127.0.0.1:3306/meeting"
$env:SPRING_DATASOURCE_USERNAME = $mysql.UserName
$env:SPRING_DATASOURCE_PASSWORD = $mysql.GetNetworkCredential().Password
.\mvnw.cmd spring-boot:run
```

**2. Chạy frontend** · Khi backend đã chạy trên cổng 8080, dùng cửa sổ thứ hai.

```powershell
Set-Location Fe/project
npm ci
npm start
```

Mở [localhost:4200](http://localhost:4200). Để thử một cuộc họp, dùng hai tài khoản ở hai trình duyệt, tạo phòng ở trình duyệt thứ nhất, mở liên kết ở trình duyệt thứ hai rồi duyệt yêu cầu vào phòng.

<details>
<summary><strong>Cấu hình dịch vụ và kiểm thử qua Forwarded Port</strong></summary>

[Angular proxy](Fe/project/proxy.conf.js) chuyển tiếp `/api`, `/signaling` và `/ws` đến backend. Khi thử qua Internet, chuyển tiếp cổng 4200 qua HTTPS. Thay `<host>` bằng tên miền hiện tại của đường hầm.

| Dịch vụ | Cấu hình |
| --- | --- |
| Xác thực và email | Đặt khóa ký `app.jwtSecret` và các thuộc tính `spring.mail.*` để gửi OTP và thư mời. |
| Google | Dùng cùng Client ID cho [đăng nhập](Fe/project/src/app/modules/auth/login/login.component.ts), [đăng ký](Fe/project/src/app/modules/auth/registration/registration.component.ts) và `google.client-id` ở backend. Đăng ký origin `https://<host>` trên Google Cloud. |
| Gemini | Đặt `GEMINI_API_KEY` ở backend. Lưu ghi chú trước khi thử tra cứu. |
| Cloudflare TURN | Đặt `CLOUDFLARE_TURN_KEY_ID` và `CLOUDFLARE_TURN_KEY_API_TOKEN`. Kiểm tra âm thanh và hình ảnh hai chiều từ hai mạng khác nhau. |
| VNPay Sandbox | Đặt `VNPAY_MODE=sandbox`, `VNPAY_TMN_CODE`, `VNPAY_HASH_SECRET` và `VNPAY_RETURN_URL=https://<host>/pages/components/result-pay`. Đăng ký IPN công khai tại `https://<host>/api/payment/ipn`. |

Sandbox mô phỏng thanh toán. Backend kiểm tra chữ ký, đơn hàng và số tiền trước khi cấp VIP. Giữ khóa bí mật ngoài Git và khởi động lại backend sau khi thay đổi cấu hình.

</details>

<details>
<summary><strong>Kiểm thử và biên dịch</strong></summary>

| Thư mục | Lệnh |
| --- | --- |
| `Be/Meeting-BE` | `.\mvnw.cmd test` với cơ sở dữ liệu thử nghiệm riêng |
| `Fe/project` | `npm test -- --watch=false --browsers=ChromeHeadless` |
| `Fe/project` | `node scripts/proxy-error.test.js` |
| `Fe/project` | `npm run build` |

</details>
