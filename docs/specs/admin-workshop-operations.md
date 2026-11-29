# Phân công STAFF, nhật ký và báo cáo workshop

## Đợt 1 · Nhật ký và báo cáo

- Trong dashboard ADMIN, mở **Activity log** để xem lịch sử theo từng workshop. V23 ghi thay đổi phòng và lịch, xuất bản, hủy, yêu cầu và kết quả hoàn tiền sandbox, thu hồi chứng nhận và tải CSV. Thay đổi và mục nhật ký commit trong cùng giao dịch. Các tác vụ nền hiển thị là **System**. Request ID có ở sự kiện phát sinh qua HTTP.
- Nhật ký chỉ giữ ID đối tượng cùng trường cần cho đối soát, chẳng hạn giờ trước/sau, số dòng xuất và trạng thái. Nội dung tìm kiếm, tên sinh viên trong báo cáo, QR, khóa idempotency, mã giao dịch của nhà cung cấp và lý do thu hồi dạng tự do không được ghi vào nhật ký.
- Trong **View Attendances**, áp dụng bộ lọc rồi chọn **Download filtered CSV**. Tệp chứa toàn bộ kết quả lọc, tối đa 5.000 dòng, với mã sinh viên, tên, trạng thái và giờ check-in theo giờ backend. CSV dùng UTF-8 có BOM và giữ dấu tiếng Việt, dấu ngoặc kép và xuống dòng. Các giá trị có nguy cơ bị bảng tính đọc thành công thức mang tiền tố hiển thị `[text] ` để khi mở lại vẫn bắt đầu bằng văn bản.
- `GET /api/v1/admin/workshops/{id}/audit-log` dùng con trỏ `before`. Gửi giá trị `nextBefore` để lấy trang cũ hơn. Tuyến CSV nhận đúng hai bộ lọc của màn hình là `q` và `checkedIn`. Nếu vượt 5.000 dòng, thu hẹp bộ lọc trước khi xuất.
- Khi thử staging, lọc danh sách dài hơn một trang, tải CSV và so tổng dòng với UI. Kiểm tra cột tiếng Việt trong ứng dụng bảng tính và đối chiếu Request ID trên mục xuất báo cáo. Giữ bảng V23 và lịch sử Flyway khi quay lui ứng dụng. Chức năng phân công và chính sách đồng bộ offline nằm ở đợt pilot tiếp theo.

## Phạm vi

- ADMIN phân công STAFF theo từng workshop và thấy trạng thái hiệu lực. STAFF thấy những buổi được phân công trên web và Android khi tính năng được bật cho workshop.
- ADMIN xem nhật ký cho thay đổi giờ/phòng, mở và hủy workshop, phân công STAFF, xử lý đối soát và thu hồi chứng nhận. Mỗi mục hiển thị người thực hiện, thời điểm, loại thao tác, đối tượng và Request ID.
- ADMIN tải báo cáo danh sách tham dự theo bộ lọc hiện có. MVP xuất mã sinh viên, tên, trạng thái và thời điểm check-in. Chỉ thêm trường khác khi có nhu cầu nghiệp vụ và quyền tương ứng.

## API và dữ liệu cho toàn mốc

- `PUT/DELETE /api/v1/admin/workshops/{id}/staff/{userId}` quản lý phân công. Backend kiểm tra vai trò hiện tại của người nhận. Lưu lịch sử hiệu lực để đối soát đợt check-in offline. `GET /api/v1/staff/workshops` trả danh sách theo JWT và kỳ thời gian.
- Áp dụng phân công ở backend cho API tải danh sách và đồng bộ check-in. Triển khai theo cờ theo từng workshop để workshop cũ giữ chính sách vai trò đến lúc chuyển đổi. Khi quyền đã bị thu hồi, chặn đồng bộ và cho STAFF chuyển giao batch đang tồn tới ADMIN theo quy trình có nhật ký, thay vì dựa vào thời điểm do thiết bị khai báo.
- `GET /api/v1/admin/workshops/{id}/audit-log` phân trang nhật ký chỉ ghi thêm. Ghi mục audit cùng giao dịch thay đổi khi cùng database. Dùng danh sách trường được phép, tránh lưu mật khẩu, token, QR và nội dung webhook.
- `GET /api/v1/admin/workshops/{id}/attendances/export.csv` kiểm tra quyền phía server và dùng cùng truy vấn lọc với màn điểm danh. Đặt giới hạn số dòng cho MVP và ghi sự kiện xuất. Bảo vệ ô chứa văn bản để ứng dụng bảng tính không diễn giải dữ liệu người dùng thành công thức. [OWASP CSV Injection](https://owasp.org/www-community/attacks/CSV_Injection)

## Nghiệm thu và triển khai

- STAFF ngoài phân công không thể tải roster hoặc ghi check-in của workshop đã bật cờ. Đối chiếu web online và hàng đợi Android offline, gồm tình huống mất quyền trước khi đồng bộ. Batch hiện tại vẫn giữ format và quy tắc chống trùng.
- Tổng dòng CSV khớp bộ lọc toàn bộ danh sách, gồm trường hợp vượt một trang. Kiểm tra tiếng Việt, ký tự xuống dòng và ô có thể kích hoạt công thức. ADMIN xem được audit tương ứng với thao tác xuất, chỉnh lịch và phân công.
- Triển khai audit và báo cáo trước. Bật phân công cho một workshop pilot, đối chiếu thiết bị Android cũ rồi mới mở rộng. Khi quay lui, dừng mở rộng cờ theo workshop, xác định chính sách quyền áp dụng cho các workshop đang chạy và lưu nhật ký cùng phân công đã ghi.
