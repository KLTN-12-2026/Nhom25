# Trợ lý AI dựa trên ghi chú (RAG)

Luồng: câu hỏi → phân loại ý định/phạm vi tại backend → truy xuất ghi chú MySQL của người đăng nhập → chọn đoạn phù hợp → Gemini tổng hợp → câu trả lời kèm nguồn. Không huấn luyện lại trọng số AI. Ghi chú mới sửa được đọc lại ở yêu cầu tiếp theo.

## Phạm vi và dữ liệu

Mặc định dùng cuộc họp hiện tại. Có thể yêu cầu hôm nay, hôm qua, tuần này, tuần trước, lịch sử các cuộc họp, cuộc họp trước hoặc khoảng từ dd/MM/yyyy đến dd/MM/yyyy. Phân biệt tra cứu, tóm tắt, phân tích, đề xuất kế hoạch và hướng dẫn sử dụng. Ngày/giờ hiện tại lấy từ đồng hồ backend, mặc định Asia/Ho_Chi_Minh, không lấy từ ghi chú.

Lọc thời gian theo lúc bắt đầu cuộc họp, hoặc lúc tạo nếu thiếu; không theo ngày sửa hoặc ngày viết trong nội dung. Phạm vi tháng cần làm rõ khoảng ngày. Chưa có bộ chọn cuộc họp theo tên. Câu tiếp nối có thể kế thừa phạm vi; đổi phạm vi thì không dùng hội thoại cũ làm dữ kiện.

Đọc bảng `meeting_note`, theo authorId của danh tính đăng nhập. Không đọc ghi chú cá nhân người khác; loại cuộc họp mà người hỏi đã bị xóa khỏi danh sách tham gia. API vẫn kiểm tra quyền và trạng thái tham gia phòng hiện tại. Không nghe âm thanh hoặc tự động đọc chat cuộc họp.

Nguồn gồm N1..., số ghi chú, cuộc họp, thời gian bắt đầu, thời gian sửa và đoạn trích. Giao diện cho xem nguồn dưới câu trả lời. Chỉ dẫn yêu cầu phân biệt dữ kiện, suy luận, đề xuất và giả định; không tự đặt người phụ trách/deadline như dữ kiện đã thống nhất. Backend từ chối mã nguồn không tồn tại trong ngữ cảnh. Vẫn cần đối chiếu đoạn trích vì kiểm tra này không bảo đảm mọi nhận định của mô hình đều đúng.

## Tài nguyên và chi phí

Không thêm embedding, vector database hoặc mô hình trên laptop. Tối đa 200 ghi chú ứng viên/yêu cầu, đoạn 1.400 ký tự, tổng nguồn 14.000 ký tự. Tra cứu tối đa 8 đoạn; tổng hợp tối đa 24 đoạn nhưng vẫn chịu giới hạn tổng ký tự. Tìm từ khóa tiếng Việt chuẩn hóa có thể bỏ sót từ đồng nghĩa. Nếu không thể tổng hợp đầy đủ vì vượt giới hạn, yêu cầu thu hẹp phạm vi, không giả vờ đã đọc toàn bộ lịch sử.

Bộ nhớ hội thoại tạm theo tài khoản + phòng: 8 tin nhắn, tối đa 1.500 ký tự/tin. Trạng thái có cấu trúc giữ chủ đề, phạm vi, ý định gần nhất, yêu cầu gần nhất (2.000 ký tự), bản nháp trả lời gần nhất (4.500 ký tự) và số ghi chú đang tham chiếu. Hết hạn sau 30 phút không hoạt động, tối đa 1.000 phiên/backend instance. Không lưu chat vào database. Tải lại trang xóa bong bóng nhưng ngữ cảnh server có thể còn đến lúc hết hạn; restart backend xóa ngữ cảnh tạm.

Câu tiếp nối như “Việc nào cần ưu tiên?”, “Lập kế hoạch cho những việc đó”, “Tiếp tục” kế thừa phạm vi đang bàn. Một chủ đề độc lập hoặc phạm vi mới không nhận bản nháp/hội thoại cũ. Mỗi lượt đều đọc lại nguồn theo quyền hiện tại; nếu tập nguồn hoặc nội dung thay đổi thì bỏ bản nháp và các tin cũ trước khi gửi Gemini. Bản nháp chỉ giúp hiểu ngữ cảnh, không phải dữ kiện hay công việc đã được lưu. Yêu cầu lỗi hoặc không có nguồn không thay thế trạng thái thành công gần nhất. Bộ nhớ này chưa trích xuất hay theo dõi trạng thái công việc trong database (bước tiếp theo).

Tối đa 1 yêu cầu đang xử lý/tài khoản và 4 yêu cầu đồng thời/backend instance. Mỗi câu hỏi sinh nội dung gọi Gemini tối đa một lần; ngày giờ, thiếu nguồn hoặc cần làm rõ không gọi mô hình. Không tự retry. Dùng `GEMINI_API_KEY` tại backend, `GEMINI_CHAT_MODEL` mặc định `gemini-3.5-flash-lite`; timeout backend mặc định 30 giây, frontend 40 giây. Hạn mức miễn phí phụ thuộc nhà cung cấp, không bảo đảm luôn miễn phí hoặc luôn sẵn sàng. Log ghi model, trạng thái upstream, thời gian và token usage; không ghi key/nội dung ghi chú.

## API và kiểm tra

`POST /api/meeting/rooms/{code}/ai-chat`, JWT, body `question` tối đa 2.000 ký tự. `previousQuestion` còn nhận để tương thích nhưng server quản lý ngữ cảnh. Response gồm `answer`, `sources`, `scope`, `coverage`, `generated`.

AI chỉ sẵn sàng sau khi máy chủ xác nhận người dùng trong kết nối phòng hiện tại. Mất WebSocket thì vô hiệu hóa gửi AI, giữ câu hỏi và cho kết nối lại phòng bằng vé mới; không dùng API thêm participant để bật cờ sẵn sàng. Nếu HTTP đến lúc registry chưa có kết nối, backend trả 409 với code `MEETING_CONNECTION_REQUIRED`, không truy xuất ghi chú hoặc gọi Gemini. Khách đóng socket cũ và kết nối lại; người dùng gửi lại câu hỏi sau xác nhận, không tự phát lại yêu cầu. Tài khoản không hợp lệ/người chưa tham gia/đã rời/bị xóa/phòng kết thúc vẫn bị chặn theo quyền. Các API tài nguyên khác giữ nguyên kiểm tra quyền.

“Hiện tại … hôm qua có sự kiện gì?” được hiểu là tra ngày hôm qua; chỉ cụm rõ “cuộc họp hiện tại/phòng hiện tại” mới cố định phạm vi phòng đang họp. Câu hỏi sự kiện chung dùng chế độ tổng hợp thay vì buộc ghi chú chứa đúng từ khóa “sự kiện”.

Khởi động lại backend/frontend, lưu ghi chú rồi thử:

- Tóm tắt cuộc họp hiện tại.
- Tổng hợp công việc trong các cuộc họp tuần này.
- Ai phụ trách kiểm thử theo lịch sử ghi chú của tôi?
- Phân tích rủi ro trong cuộc họp hiện tại.
- Đề xuất kế hoạch tuần tới dựa trên ghi chú cuộc họp hiện tại.
- Hôm nay ngày mấy?

Kiểm thử chuỗi hội thoại: “Tổng hợp công việc tuần này” → “Việc nào cần ưu tiên?” → “Lập kế hoạch cho những việc đó”. Kiểm tra nguồn và phạm vi vẫn đúng tuần đang bàn; sửa ghi chú rồi hỏi tiếp để xác nhận không sử dụng bản nháp cũ. Tiếp tục bằng một chủ đề độc lập để kiểm tra không mang danh sách cũ sang.

Đối chiếu nguồn; thử tài khoản khác, phòng không có ghi chú, đổi phạm vi, sửa ghi chú rồi hỏi lại, lỗi 429/503/timeout. Kiểm thử tự động dùng Gemini giả lập để kiểm tra payload, lỗi và phân quyền; không thay thế đánh giá chất lượng với Gemini thật.

## Bước 2 — bản thử công việc ngay trong chat

Không thêm màn hình, không thêm bảng database. Hỏi “Trích xuất công việc từ ghi chú cuộc họp này” hoặc “Liệt kê các công việc tuần này”. Backend đọc các ghi chú cá nhân trong phạm vi, gọi Gemini một lần để nhận JSON công việc, kiểm tra nguồn rồi tự định dạng câu trả lời bằng văn bản trong chat.

Mỗi việc có mã T1, T2…, tên, người phụ trách (chuỗi tên, chưa gán tài khoản), hạn hoàn thành (nguyên văn), trạng thái và trích dẫn. Trường thiếu hiển thị “Chưa xác định”. Bằng chứng phải tồn tại trong đoạn nguồn; người phụ trách/deadline phải xuất hiện trong bằng chứng. Các trạng thái đã hoàn thành/đang làm/bị chặn cần dấu hiệu tường minh; giao việc không đồng nghĩa đang làm. Tối đa 20 việc/lượt, 5 đoạn bằng chứng/việc, 600 ký tự/đoạn và 10.000 ký tự bằng chứng tổng. Nếu model trả sai cấu trúc/nguồn, báo lỗi thay vì hiển thị bản nháp không hợp lệ. Các kiểm tra này chưa thay thế việc người dùng kiểm tra ý nghĩa công việc.

Thử tiếp “Đổi deadline T1 sang 15/12/2026”, “Đổi người phụ trách T1 sang Bình”, rồi “Lập kế hoạch cho những việc đó”. Các sửa đổi có nhãn “bạn chỉnh trong bản nháp”, được giữ trong bộ nhớ phiên, không biến thành thông tin của ghi chú gốc. Hạn chế thử nghiệm: yêu cầu sửa chỉ hỗ trợ người phụ trách, deadline nguyên văn và trạng thái; chưa hỗ trợ thêm/xóa/đổi tên công việc. Ngày tương đối chưa được chuyển tự động thành ngày cụ thể. Nguồn thay đổi thì yêu cầu trích xuất lại; đổi phạm vi/tài khoản/phòng không mang bản nháp cũ sang. Không dùng bản nháp khi không còn nguồn.

Nói “Xác nhận lưu danh sách này” sẽ nhận thông báo chưa hỗ trợ lưu, không gọi Gemini, không ghi dữ liệu. Bản nháp hết hạn cùng bộ nhớ hội thoại. Chưa theo dõi tiến độ qua nhiều cuộc họp hay tự hợp nhất các công việc trùng tên.

Đã chạy thử Gemini thật với ghi chú giả lập (không dùng ghi chú database) ngày 08/12/2026: trích xuất 2 công việc, phân biệt việc được giao với đang viết tài liệu, để trống hạn còn thiếu; chỉnh deadline đúng nhãn bản nháp; trả kế hoạch tiếp nối. Một lượt đầu bỏ sót công việc đang làm, chỉ dẫn đã được chỉnh và chạy lại đạt. Phép thử ít mẫu không bảo đảm mọi ghi chú đều được trích xuất đầy đủ. Phản hồi trích xuất/chỉnh sửa thật được lưu thành fixture tổng hợp không có dữ liệu cá nhân để kiểm tra bằng bộ giải mã backend.
