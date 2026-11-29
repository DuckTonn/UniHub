# Lưu workshop, lịch và chuẩn bị tham dự

## Phạm vi bản đầu

- Danh mục có nút lưu trong thẻ và chi tiết cùng tab **Saved workshops**. Flyway V20 bổ sung bảng lưu theo tài khoản. Các lượt lưu hoặc bỏ lưu có thể gửi lại. Workshop hủy vẫn hiện trạng thái trong mục đã lưu.
- **Upcoming** nằm trong mục đăng ký. API phân trang theo thời gian bắt đầu, đọc giờ/phòng hiện tại và trả mốc thời gian có độ lệch múi giờ. Workshop sắp tới đã hủy vẫn hiện nhãn hủy. Vé và lịch của workshop đã hủy bị vô hiệu.
- Tải tệp `.ics` chỉ dành cho chủ đăng ký đã xác nhận. Tệp dùng thời gian UTC quy đổi từ múi giờ campus, định danh ổn định theo workshop và đường dẫn chi tiết trong UniHub. Link chi tiết có dạng `/workshops?workshop={id}`. Tệp đã nhập vào ứng dụng lịch cần tải lại khi lịch thay đổi. [RFC 5545](https://www.rfc-editor.org/rfc/rfc5545)
- Sự kiện đổi lịch/phòng và tự động gửi thông báo vẫn là phần mở rộng. Bản đầu đọc lịch và phòng mới nhất khi mở mục Upcoming.

## Luồng sinh viên

1. Từ danh mục hoặc chi tiết, sinh viên lưu workshop để xem sau. Mục “Đã lưu” hiển thị lịch, mức phí và trạng thái còn chỗ từ dữ liệu mới nhất. Lưu workshop là trạng thái riêng, không chiếm chỗ.
2. Với đăng ký đã xác nhận, mục “Sắp tham dự” hiển thị thời gian, phòng, sơ đồ nếu có và nút mở vé. Workshop đổi lịch hoặc phòng hiển thị nội dung mới và thông báo thay đổi. Workshop hủy được đánh dấu rõ và nút vé bị vô hiệu.
3. Sinh viên tải file iCalendar cho đăng ký. File chứa tên, thời gian, phòng, URL chi tiết và định danh lịch ổn định. Trang giải thích rằng file tải một lần cần tải lại nếu lịch đổi. [RFC 5545](https://www.rfc-editor.org/rfc/rfc5545)

## API và dữ liệu

- `PUT/DELETE /api/v1/me/saved-workshops/{workshopId}` tạo hoặc xóa mục lưu theo chủ JWT. Bảng lưu dùng cặp `user_id`, `workshop_id` duy nhất. `GET /api/v1/me/saved-workshops` dùng phân trang hiện có. UI cập nhật cache danh mục và mục đã lưu sau phản hồi.
- `GET /api/v1/me/registrations/upcoming` đọc các lượt tham dự còn sắp tới, sắp xếp theo thời điểm bắt đầu và ID đăng ký. API lịch sử cũ và các endpoint check-in vẫn dùng hợp đồng hiện có.
- `GET /api/v1/me/registrations/{id}/calendar.ics` kiểm tra chủ đăng ký và trạng thái đã xác nhận. Kết xuất ngày giờ từ múi giờ campus `Asia/Ho_Chi_Minh`, kiểm thử khi thiết bị mở lịch ở múi giờ khác. File không chứa mã QR, email, thông tin thanh toán hoặc link mang token.
- Phát sự kiện đổi lịch hoặc phòng từ luồng cập nhật workshop sau khi commit, nếu trường liên quan thực sự thay đổi. Đưa phiên bản thay đổi vào khóa gửi để cập nhật lại cùng request không làm gửi hai lần.

## Nghiệm thu và chia PR

- PR đầu triển khai lưu và bỏ lưu, đọc đa thiết bị và kiểm thử retry khi mạng chậm. Người dùng khác không thể truy cập danh sách. Workshop đã hủy thể hiện đúng trạng thái.
- PR tiếp theo triển khai “Sắp tham dự” và xuất lịch. Kiểm tra thêm lịch trên thiết bị dùng hai múi giờ, hiển thị phòng thiếu sơ đồ, quyền tải file và vé hết hiệu lực sau hủy.
- PR cuối nối sự kiện đổi lịch/phòng vào thông báo. Kiểm tra bàn phím, màn hình rộng 320 px, tải chậm và dữ liệu được làm mới khi quay lại trang.
