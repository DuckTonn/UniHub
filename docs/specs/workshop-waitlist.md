# Danh sách chờ khi workshop hết chỗ

## Phạm vi

MVP dành cho workshop miễn phí. Khi workshop hết chỗ và còn mở đăng ký, sinh viên có thể vào danh sách chờ theo thứ tự tham gia. Khi có chỗ trống, hệ thống mời người đầu tiên còn đủ điều kiện và giữ chỗ trong một khoảng cấu hình. Sinh viên nhận hoặc bỏ qua lời mời trong mục đăng ký. Lời mời hết hạn tự chuyển cho người tiếp theo nếu vẫn còn chỗ.

## Trạng thái và quy tắc sức chứa

- Bảng `workshop_waitlist_entries` lưu người dùng, workshop, trạng thái `WAITING`, `OFFERED`, `ACCEPTED`, `EXPIRED`, `LEFT` hoặc `CANCELLED`. Chặn nhiều mục đang hoạt động cho cùng người dùng và workshop. Xếp thứ tự bằng thời điểm tham gia và ID làm khóa phụ.
- Dùng cùng khóa workshop trong PostgreSQL mà luồng đăng ký đang sử dụng. Tính sức chứa bằng đăng ký giữ chỗ, đăng ký thành công và lời mời còn hiệu lực. Điều chỉnh mọi đường ghi sức chứa liên quan, gồm cập nhật tổng số chỗ và hủy workshop. Khi còn hàng chờ, ưu tiên phân chỗ cho hàng chờ trước khi mở lại đăng ký trực tiếp.
- Ghi lời mời và thông báo trong ứng dụng trong cùng giao dịch PostgreSQL. Link thông báo mở danh sách chờ. Khi sinh viên nhận lời mời, chuyển phần giữ chỗ thành đăng ký miễn phí và cấp QR trong một giao dịch. Gửi lại yêu cầu trả cùng QR khi vé còn hợp lệ. Backend kiểm tra thời hạn dù worker chưa chạy.
- Dừng phát lời mời khi hết kỳ đăng ký hoặc workshop bị hủy. Lưu trạng thái kết thúc cho các mục chờ và lời mời. Mỗi lời mời hết hạn muộn nhất tại lúc đóng đăng ký.
- Từ trang Upcoming, chủ vé có thể hủy đặt chỗ miễn phí trước khi đóng đăng ký và trước giờ workshop. Vé đã check-in không thể hủy. Giao dịch hủy vô hiệu hóa QR, giải phóng chỗ và mời người tiếp theo. Hủy vé trả phí và check-in giữ nguyên API hiện tại.

## API

- `PUT/DELETE /api/v1/workshops/{id}/waitlist/me` tham gia hoặc rời hàng chờ. `GET` cùng đường dẫn trả trạng thái và thời hạn lời mời của tài khoản hiện tại.
- `POST /api/v1/workshops/{id}/waitlist/offers/{offerId}/accept` kiểm tra chủ sở hữu và trả mã đăng ký. Client không truyền giá, trạng thái giữ chỗ hoặc số lượng chỗ.
- `GET /api/v1/me/workshop-waitlist` trả danh sách phân trang theo tài khoản đăng nhập. `DELETE /api/v1/me/registrations/{registrationId}/free-booking` huỷ vé miễn phí của chính tài khoản đó.
- API đăng ký trực tiếp vẫn trả HTTP 409 khi không còn chỗ và bổ sung trường `code: SEAT_UNAVAILABLE` để React hiển thị lối vào danh sách chờ. Các tuyến mới yêu cầu JWT có vai trò STUDENT. Màn hình số liệu cho ADMIN dành cho giai đoạn sau.

## Cấu hình và pilot

- Flyway áp dụng V21 trước khi backend nhận yêu cầu. Triển khai đồng nhất backend trên mọi replica vì phiên bản cũ không tính lời mời vào sức chứa.
- `WAITLIST_JOIN_ENABLED` mặc định `true` và có thể đặt `false` để ngừng nhận lượt chờ mới. `WAITLIST_OFFER_DURATION` mặc định `15m`, dùng giá trị dương. `WAITLIST_POLL_DELAY_MS` mặc định `5000`. Giữ `SCHEDULED_MAINTENANCE_ENABLED=true` để worker tiếp tục kiểm tra hết hạn. Với Compose, đặt biến trong file `UNIHUB_ENV_FILE` dùng cho backend.
- Dùng cùng múi giờ JVM cho các backend vì giờ mở và đóng trong mô hình workshop hiện tại là giờ địa phương. Thời hạn lời mời lưu dưới dạng `TIMESTAMPTZ` và trình duyệt hiển thị theo giờ của người dùng.
- Pilot với một workshop miễn phí một ghế. A đăng ký, B rồi C vào chờ. A hủy vé trong Upcoming, B nhận thông báo, C tiếp tục chờ. B bỏ qua hoặc để hết hạn để C nhận lời mời. C nhận chỗ và mở QR trong Upcoming.

## Nghiệm thu và quay lui

- Test PostgreSQL chạy đăng ký trực tiếp, hai worker và hai lần nhận lời mời cùng lúc. Test bao phủ FIFO, chủ sở hữu, lời mời hết hạn trước lượt worker tiếp theo, từ chối lời mời, hủy workshop và từ chối tham gia workshop có phí. Playwright kiểm tra tham gia, nhận chỗ, hiển thị QR và hủy vé trên các viewport cấu hình.
- Trước khi quay lui ứng dụng, đặt `WAITLIST_JOIN_ENABLED=false` trên mọi replica và tiếp tục chạy worker của bản V21 cho đến khi toàn bộ hàng chờ và lời mời được xử lý hoặc đóng kỳ đăng ký. Xác nhận không còn hàng `WAITING` hoặc `OFFERED` rồi triển khai lại bản trước V21. Giữ nguyên bảng, lịch sử Flyway và các đăng ký đã xác nhận. Chỉ mở cho workshop có phí sau khi kiểm chứng chuyển giữ chỗ sang checkout, webhook đến trễ và hoàn tiền. [Spec Stripe sandbox](payment-provider-rollout.md)
