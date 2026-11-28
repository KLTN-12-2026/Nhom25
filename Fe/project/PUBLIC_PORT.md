# Truy cập qua cổng public 4200

1. Chạy backend trên máy chủ tại cổng 8080.
2. Dừng frontend cũ bằng Ctrl+C, chạy lại `npm start -- --aot` từ `Fe/project`.
3. Public cổng 4200 trong VS Code và gửi URL HTTPS đó cho máy khác.
4. Máy khác tải lại bằng Ctrl+Shift+R. Trong Network, login phải gọi `https://<domain-public>/api/user/login`, không còn gọi localhost:8080.

`angular.json` nạp `proxy.conf.js` khi `ng serve`. `/api`, `/signaling` và `/ws` được chuyển tiếp về 127.0.0.1:8080. Frontend tự dùng wss trên HTTPS, ws trên HTTP. Origin gửi tới Spring qua proxy là origin phát triển được cho phép hiện có. JWT, kiểm tra phòng chờ và vé kết nối vẫn áp dụng.

Không cần public riêng 8080 cho cách chạy này. Nếu proxy báo 502/504/ECONNREFUSED thì kiểm tra backend đã chạy trên máy chủ và đúng cổng chưa. Proxy này chỉ áp dụng cho Angular dev server; khi deploy bản build cần cấu hình reverse proxy tương đương trên hosting.

Nếu Angular báo `Invalid Host header`, khởi động với domain cụ thể:

```text
npm start -- --aot --public-host=https://<domain-public> --allowed-hosts=<domain-public>
```

Không tắt host checking hoặc cho phép mọi origin. Khi domain tunnel đổi, cập nhật domain được phép nếu cần.

Google login cần thêm origin HTTPS của tunnel (không có đường dẫn `/auth/login`) vào Authorized JavaScript origins của OAuth client đang dùng trong Google Cloud. Source không thể tự cấp quyền origin cho OAuth client. Đăng nhập tài khoản/mật khẩu không phụ thuộc cấu hình Google.

Public frontend không bảo đảm WebRTC P2P đi qua mọi mạng; mạng chặn kết nối trực tiếp có thể cần TURN server.
