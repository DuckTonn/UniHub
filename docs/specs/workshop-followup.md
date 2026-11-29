# Phản hồi và chứng nhận sau workshop

## Luồng nghiệp vụ

- Sau giờ kết thúc, sinh viên có đăng ký `SUCCESS` và bản ghi check-in được backend chấp nhận có thể gửi hoặc chỉnh sửa một phản hồi. Bộ câu hỏi phiên bản 1 gồm điểm hài lòng, điểm hữu ích từ 1–5 và góp ý tối đa 1.000 ký tự. Báo cáo ADMIN chỉ hiển thị điểm trung bình khi workshop có ít nhất năm phản hồi và không hiển thị nội dung góp ý.
- ADMIN phát hành chứng nhận sau cửa sổ đối soát. Sinh viên vào **Booking history → Feedback and certificate** để tải PDF. Tài liệu có phông Noto Sans nhúng, mã xác minh ngẫu nhiên và link đến trang xác minh. Trang công khai hiển thị hiệu lực, tên workshop, đơn vị cấp và ngày cấp.
- Backend dùng cùng khóa workshop với đồng bộ check-in Android. ADMIN có thể chạy lại để cấp cho check-in đến muộn. Tác vụ lỗi có thể chạy lại với cùng ID. Ràng buộc PostgreSQL bảo đảm mỗi lượt đăng ký chỉ có một chứng nhận, kể cả khi hai worker xử lý đồng thời.

## API và dữ liệu

- `PUT /api/v1/me/registrations/{id}/feedback` tối đa một phản hồi cho mỗi đăng ký. Kiểm tra quyền sở hữu, workshop đã kết thúc, cửa sổ phản hồi và check-in hợp lệ. Lưu phiên bản câu hỏi để không làm lệch báo cáo cũ.
- `POST /api/v1/admin/workshops/{id}/certificates/issue` tạo tác vụ có thể tiếp tục khi lỗi. Ràng buộc một chứng nhận trên mỗi đăng ký. Lưu snapshot tên workshop, người tham dự, ngày cấp và phiên bản mẫu. Lưu ID tác vụ và ADMIN khởi tạo.
- `GET /api/v1/me/registrations/{id}/certificate` tải tài liệu theo quyền. `GET /api/v1/certificates/verify/{code}` dùng định danh ngẫu nhiên riêng, giới hạn tốc độ và phản hồi không chứa mã QR check-in. Thu hồi chứng nhận phải có lý do và nhật ký.
- `GET /api/v1/me/registrations/{id}/followup` trả biểu mẫu đã lưu và trạng thái chứng nhận của người đăng nhập. `GET /api/v1/admin/workshops/{id}/feedback-summary` trả số liệu đã áp dụng ngưỡng riêng tư. `GET /api/v1/admin/workshops/{id}/certificates` trả tiến độ tác vụ và danh sách chứng nhận theo trang.
- `POST /api/v1/admin/workshops/{id}/certificates/{registrationId}/revoke` ghi người thu hồi, thời điểm và lý do từ yêu cầu đầu tiên. Các lần gửi lại giữ nguyên bản ghi này. Link công khai tiếp tục hiển thị `REVOKED`. Khi workshop đã cấp chứng nhận bị hủy, PDF không tải được và link công khai cũng báo đã thu hồi.
- V22 thêm bảng phản hồi, tác vụ và chứng nhận. PDF được tạo theo yêu cầu từ snapshot. Bản xác minh công khai dùng giới hạn riêng 30 yêu cầu/phút và không gửi tên sinh viên, lý do thu hồi hay định danh đăng ký.

## Cấu hình và thử staging

- `WORKSHOP_FEEDBACK_WINDOW=14d` và `WORKSHOP_CERTIFICATE_RECONCILIATION_WINDOW=24h` tính từ giờ kết thúc theo quy ước múi giờ JVM của backend. Dùng múi giờ thống nhất cho mọi replica.
- Đặt `WORKSHOP_CERTIFICATE_ISSUER` thành tên đơn vị cấp đã thống nhất, tối đa 100 ký tự. Giá trị mặc định là `UniHub`. Đặt `FRONTEND_URL` là URL web công khai để PDF trỏ về đúng trang xác minh. Với Compose, truyền các biến backend qua file `UNIHUB_ENV_FILE`.
- Trên staging, dùng workshop đã kết thúc và hai tài khoản thử. Đồng bộ check-in tài khoản A, để B đồng bộ sau lượt cấp đầu tiên. Kiểm tra tải PDF từ A, tải bằng B, xác minh công khai, phát hành lại sau khi B đồng bộ và thu hồi với lý do. Nếu cần kiểm tra nhanh thì đặt cửa sổ đối soát ngắn hơn trên staging.

## Nghiệm thu và quay lui

- Sinh viên chưa check-in hoặc thuộc workshop đã hủy không thể gửi phản hồi hoặc nhận chứng nhận. Hai lần phát hành giữ một chứng nhận. Check-in đồng bộ muộn đủ điều kiện ở lần chạy tiếp theo.
- PDF đọc được tiếng Việt, có URL xác minh và được tải bằng tài khoản chủ sở hữu. Sau khi thu hồi, URL vẫn cho kết quả đã thu hồi. Staging kiểm tra mã ngẫu nhiên, mã đã thu hồi và tải tài liệu của tài khoản khác.
- Có thể đặt `WORKSHOP_FEEDBACK_ENABLED=false` và `WORKSHOP_CERTIFICATE_ISSUANCE_ENABLED=false` để dừng ghi phản hồi và dừng cấp mới. Giữ V22 cùng tuyến xác minh và tải tài liệu hiện có trong thời gian hỗ trợ. Quay về bản trước V22 sẽ làm mất tuyến xác minh, nên ưu tiên quay lui bằng các cờ cấu hình sau khi đã cấp chứng nhận.
