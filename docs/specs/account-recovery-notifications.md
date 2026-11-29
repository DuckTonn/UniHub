# Khôi phục tài khoản và thông báo đa kênh

## Vận hành bản đầu

- Flyway V19 thêm hàng đợi email reset, phiên bản refresh của tài khoản và tùy chọn kênh nhắc lịch. React dùng `/forgot-password`, `/reset-password`, mục nhắc lịch trong hồ sơ và màn `/admin/email`. Màn ADMIN phân trang theo trạng thái và mã bản ghi, không hiển thị địa chỉ nhận, token hoặc nội dung email. Báo cáo cho email workshop cũ ánh xạ các lỗi gửi về kết quả chưa xác định khi thiếu dữ liệu phân loại.
- Để bật reset, đặt `PASSWORD_RESET_ENABLED=true`, `PASSWORD_RESET_SECRET` là bí mật ngẫu nhiên riêng tối thiểu 32 ký tự và cấu hình SMTP. `FRONTEND_URL` phải là origin HTTPS được tin cậy hoặc HTTP loopback khi test local. Token nằm trong fragment và DB chỉ lưu hash. Giữ nguyên secret khi còn thư đang chờ.
- Worker gửi sau commit và ghi `SUBMITTED` khi SMTP chấp nhận. Nếu SMTP từ chối xác thực thì ghi `FAILED`. Nếu chưa biết SMTP đã nhận hay worker bị gián đoạn, giữ `DELIVERY_UNKNOWN` để tránh gửi lặp. Người dùng có thể yêu cầu link mới sau thời gian chờ 5 phút.
- Sau reset, refresh token cũ bị thu hồi. Access token đã cấp tiếp tục hết hạn theo TTL hiện hành. JWT giữ payload cũ của access token và thêm trường phiên bản vào refresh token. Bản chưa reset vẫn chấp nhận refresh token cũ thiếu trường này. Quay lui cần giữ kiểm tra phiên bản refresh hoặc đổi khóa refresh nếu bản trước không có kiểm tra.
- Tùy chọn kênh áp dụng cho nhắc lịch workshop, mặc định giữ hành vi hiện tại. Cấu hình cho danh sách chờ, webhook giao thư và nút gửi lại do ADMIN thuộc các bước tiếp theo.

## Luồng người dùng

- Trang đăng nhập có liên kết “Quên mật khẩu”. Người dùng nhập email và thấy cùng một thông báo kết quả cho mọi địa chỉ. Email chứa liên kết dùng một lần, dẫn đến trang đặt mật khẩu mới.
- Trong hồ sơ, sinh viên chọn nhận email hoặc Telegram cho nhắc lịch và lời mời danh sách chờ. Thông báo hủy workshop và khôi phục tài khoản dùng chính sách của hệ thống. Inbox tiếp tục hiển thị thông báo nghiệp vụ theo quyền.
- ADMIN tra tình trạng gửi theo mã sự kiện, workshop, loại thông báo và kênh. Hiển thị lỗi đã chuẩn hóa như lỗi cấu hình, từ chối của SMTP hoặc chờ thử lại.

## API và dữ liệu đề xuất

- `POST /api/v1/auth/password-reset/request` nhận email, trả `202` với cùng schema cho tài khoản tồn tại hoặc không tồn tại. Áp dụng giới hạn theo địa chỉ mạng và định danh email đã băm. Gửi thư bất đồng bộ và kiểm tra không để lộ khác biệt rõ rệt về thời gian.
- `POST /api/v1/auth/password-reset/confirm` nhận token và mật khẩu mới. Lưu hash của token ngẫu nhiên, có TTL 30 phút mặc định và đánh dấu đã dùng cùng giao dịch cập nhật mật khẩu. Vô hiệu hóa các token reset cũ và phiên refresh theo cơ chế thu hồi phù hợp với hợp đồng JWT hiện có. Kiểm tra cách client web và Android xử lý yêu cầu đăng nhập lại. [OWASP Forgot Password](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html)
- `GET/PUT /api/v1/me/notification-preferences` lưu lựa chọn theo tài khoản, loại thông báo và kênh. Mặc định giữ hành vi hiện tại cho dữ liệu cũ đến khi người dùng thay đổi lựa chọn.
- Mở rộng mô hình outbox Phase 2 bằng bản ghi gửi theo sự kiện, người nhận và kênh. Dùng ràng buộc duy nhất để lần chạy lại dùng cùng bản ghi. Trạng thái tách `QUEUED`, `SUBMITTED`, `RETRYABLE`, `FAILED` và `DELIVERY_UNKNOWN`. SMTP chấp nhận thư chỉ đưa bản ghi sang `SUBMITTED`. Với timeout sau khi gửi dữ liệu thư, giữ trạng thái chưa xác định để ADMIN xem trước khi gửi lại. [Outbox Phase 2](../microservices-phase-2.md)

## Nghiệm thu và triển khai

- Yêu cầu reset cho email lạ có cùng mã trả về. Dùng lại token, token hết hạn và hai lần đổi đồng thời đều chỉ cho phép tối đa một lần đổi mật khẩu với mỗi token. Kiểm tra thu hồi phiên sau khi đổi.
- Replay cùng sự kiện tạo đúng một bản ghi theo kênh. Mất SMTP và mất RabbitMQ giữ dữ liệu đã nhận. Test giới hạn tốc độ, thao tác gửi lại có audit và lỗi mạng ở giai đoạn kết quả chưa xác định.
- CI dùng SMTP sink nội bộ. Staging gửi tới hộp thư QA được phép và ghi riêng kết quả SMTP chấp nhận, người nhận nhìn thấy thư và liên kết hoạt động. Email, token, nội dung thư và App Password nằm ngoài log.
- Bật tính năng theo thứ tự reset, trang vận hành, tùy chọn kênh. Khi quay lui, tắt tạo yêu cầu mới và bảo toàn hàng đợi để đối soát. Thời gian giữ token, log gửi và quyền truy cập cần được chốt trước phát hành.
