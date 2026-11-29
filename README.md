# UniHub Workshop

UniHub quản lý workshop đại học từ mở đăng ký, giữ chỗ và cấp vé QR đến điểm danh, đối soát thanh toán và cấp chứng nhận. Sinh viên và ADMIN dùng web React. STAFF có thể điểm danh trên web hoặc dùng ứng dụng Android để quét khi mất mạng.

## Tính năng hiện có

- **Sinh viên.** Tạo tài khoản, đăng nhập, tìm workshop theo tên hoặc diễn giả và lọc theo ngày, phí hoặc chỗ còn. Web lưu bộ lọc trên URL. Sinh viên có thể lưu workshop, xem lịch sử và mục **Sắp tham dự**, tải lịch `.ics`, mở vé QR và xem hoặc đánh dấu thông báo đã đọc. Thanh điều hướng hiển thị số thông báo chưa đọc.
- **Danh sách chờ.** Workshop miễn phí đã hết chỗ có thể nhận danh sách chờ. Khi có chỗ, hệ thống gửi lời mời có hạn. Sinh viên xác nhận trong thời hạn để giữ đăng ký. PostgreSQL khóa theo workshop khi cấp chỗ để tránh vượt sức chứa.
- **Sau workshop.** Sinh viên đáp ứng điều kiện điểm danh có thể gửi phản hồi và nhận chứng nhận do ADMIN phát hành. Mã xác minh có trang công khai. ADMIN có thể thu hồi chứng nhận.
- **Quản trị.** ADMIN quản lý phòng và workshop, xem người tham dự, xuất CSV điểm danh, tra nhật ký hoạt động, theo dõi hàng đợi email, đối soát thanh toán và xem dashboard, báo cáo thống kê. ADMIN có thể gửi PDF để hệ thống tóm tắt nội dung và gợi ý tên diễn giả.
- **Điểm danh.** Web dùng chung trang đăng nhập, xác thực vai trò ở backend và đưa STAFF đến `/check-in`. Android hỗ trợ tải danh sách vé vào Room, quét QR bằng camera hoặc từ ảnh, rồi đồng bộ theo batch bằng WorkManager. Khi workshop bật yêu cầu phân công, ADMIN quản lý quyền theo workshop. Batch offline của STAFF bị thu hồi quyền có thể chuyển cho ADMIN duyệt. Gửi lại cùng batch sau khi duyệt không tạo thêm lượt check-in.
- **Thông báo và khôi phục tài khoản.** Có hộp thư in-app, tùy chọn email và Telegram, cùng luồng gửi link đặt lại mật khẩu qua email khi được bật. Luồng thông báo đăng ký hỗ trợ transactional outbox và RabbitMQ khi triển khai profile messaging.
- **Thanh toán thử.** Mặc định môi trường phát triển dùng `MOCK`. Stripe Checkout chỉ hỗ trợ test mode, với xác minh chữ ký webhook, xử lý gửi lặp và đối soát phiên. Xác nhận hoàn tiền sandbox nội bộ áp dụng cho giao dịch `MOCK`. Profile `prod` chưa có adapter thu tiền thật.

## Kiến trúc

```mermaid
flowchart LR
    Web["Web sinh viên, ADMIN và STAFF"] --> Edge["Nginx + React"]
    Mobile["Android · Room + WorkManager"] --> Edge
    Edge -->|"/api/**"| Gateway["Spring Cloud Gateway"]
    Gateway --> Backend["Spring Boot Core · JWT + nghiệp vụ"]
    Backend --> Postgres[("PostgreSQL · Flyway")]
    Backend --> Redis[("Redis · rate limit")]
    Backend --> FastAPI["FastAPI · xử lý PDF"]
    Backend <-->|"Outbox khi bật messaging"| RabbitMQ["RabbitMQ"]
    FastAPI --> LLM["Gemini hoặc Groq khi cấu hình"]
    Backend --> Providers["SMTP, Telegram, Cloudinary hoặc Stripe test khi cấu hình"]
```

- `frontend/` chứa React 19, Vite, Tailwind CSS, Playwright và bộ đo hiệu năng.
- `gateway/` và `backend/` dùng Spring Boot 4 và JDK 25. Gateway chuyển tiếp API. Backend sở hữu nghiệp vụ, xác thực và phân quyền. Flyway quản lý schema qua V24, gồm phân công STAFF và bàn giao batch offline.
- `ai-service/` cung cấp API FastAPI cho xử lý PDF. Docker và CI dùng Python 3.11.
- `mobile/` là ứng dụng check-in Android viết bằng Java, chạy từ Android 10 (API 29) và build với Android SDK 36.
- `ops/` chứa cấu hình Prometheus và công cụ triển khai release theo digest.

## Chạy local bằng Docker

Cần Docker đang chạy và Docker Compose 2.24.4 trở lên. Base Compose cấu hình PostgreSQL qua `DB_URL`. Ví dụ bên dưới dùng overlay CI để tạo một PostgreSQL riêng trong Docker. Có thể chạy bằng Bash hoặc Git Bash từ thư mục gốc.

Tạo file `.env.local` theo mẫu sau. Thay các chuỗi `replace-...` bằng giá trị ngẫu nhiên và dùng hai khóa JWT khác nhau, mỗi khóa ít nhất 32 ký tự. File này được Git bỏ qua. [Mẫu biến môi trường đầy đủ](.env.example)

```dotenv
DB_URL=jdbc:postgresql://postgres:5432/unihub
DB_USERNAME=unihub
DB_PASSWORD=replace-with-a-local-db-password
JWT_ACCESS_SECRET=replace-with-a-random-access-secret-at-least-32-characters
JWT_REFRESH_SECRET=replace-with-a-different-refresh-secret-at-least-32-characters
FRONTEND_PORT=127.0.0.1:80
FRONTEND_URL=http://localhost
PAYMENT_PROVIDER=MOCK
NOTIFICATION_EMAIL_ENABLED=false
NOTIFICATION_TELEGRAM_ENABLED=false
LLM_PROVIDER=mock
```

```sh
export UNIHUB_ENV_FILE=.env.local
docker compose -p unihub-local --env-file "$UNIHUB_ENV_FILE" \
  -f docker-compose.yml -f .github/ci/compose.yml up -d --build --wait
docker compose -p unihub-local --env-file "$UNIHUB_ENV_FILE" \
  -f docker-compose.yml -f .github/ci/compose.yml ps
curl -f http://localhost/api/test
```

Mở [UniHub local](http://localhost). Docker chạy Nginx/React, Gateway, Backend, FastAPI, Redis và PostgreSQL của overlay. Overlay này cũng bật xác nhận hoàn tiền sandbox. Nếu cổng 80 đã được dùng, đổi `FRONTEND_PORT` thành `127.0.0.1:18080`, cập nhật `FRONTEND_URL` tương ứng và mở web tại cổng mới. `UNIHUB_ENV_FILE` chỉ định file backend nhận vào container. `--env-file` cung cấp giá trị nội suy cho Compose.

Nếu Docker báo dải IP bị trùng khi chạy song song nhiều stack, đặt cả ba biến `EDGE_SUBNET`, `EDGE_IP_RANGE` và `NGINX_EDGE_IP` theo một subnet còn trống. Dùng `docker network ls` và `docker network inspect` để xem các subnet đã cấp. Ví dụ dùng `172.29.99.0/24`, `172.29.99.128/25` và `172.29.99.2` tương ứng. Giữ IP Nginx trong subnet và ngoài dải cấp phát động.

### Chạy theo từng module

- **Backend và Gateway.** Dùng JDK 25, PostgreSQL và Redis local. Đặt biến môi trường hoặc tạo `backend/.env` với địa chỉ DB, Redis, khóa JWT và origin web. Chạy `./mvnw spring-boot:run` trong `backend/` hoặc `.\mvnw.cmd spring-boot:run` trên Windows. Gateway là module riêng, có thể chạy `mvn -f gateway/pom.xml spring-boot:run` từ thư mục gốc. Mặc định backend nghe ở 8080 và gateway ở 8081.
- **Web.** Dùng Node.js từ 22.19.0 và npm từ 11.6.3. Trong `frontend/`, chạy `npm ci` rồi `npm run dev`. Vite mặc định dùng cổng 5173. Web dev mặc định gọi `http://localhost:8080/api/v1`. Nếu chạy qua gateway, đặt `VITE_API_BASE_URL=http://localhost:8081/api/v1` trong `frontend/.env.local`. Bản Docker dùng `/api/v1` cùng origin.
- **FastAPI.** Dùng Python 3.11. Trong `ai-service/`, cài `python -m pip install -r requirements.txt` rồi chạy `uvicorn main:app --reload --port 8000`. Đặt `AI_SERVICE_URL=http://localhost:8000` khi backend cũng chạy trực tiếp trên host. Xem [API xử lý PDF](ai-service/README.md).
- **Android.** Mở `mobile/` trong Android Studio, đặt Gradle JDK 21 và cài Android SDK 36. Chọn flavor `dockerLocal` để kết nối emulator tới Nginx qua `http://10.0.2.2/`, hoặc `manualDev` để gọi backend ở `http://10.0.2.2:8080/`. Với cổng Docker khác hoặc thiết bị thật, kiểm tra `BASE_URL` của flavor trong [Gradle](mobile/app/build.gradle.kts) và dùng địa chỉ thiết bị có thể truy cập.

### Cấu hình theo tính năng

- **RabbitMQ.** Bật `NOTIFICATION_OUTBOX_ENABLED=true` và chạy Compose với `--profile messaging`. Đặt `RABBITMQ_USER` và `RABBITMQ_PASSWORD` cùng giá trị cho broker và backend.
- **Email và Telegram.** Bật kênh cần dùng, cấu hình SMTP qua `MAIL_*` hoặc Telegram qua `TELEGRAM_BOT_TOKEN` và `TELEGRAM_WEBHOOK_TOKEN`. `VITE_TELEGRAM_BOT` là tên bot công khai đi vào bản build web. Luồng đặt lại mật khẩu cần SMTP, `PASSWORD_RESET_ENABLED=true`, `PASSWORD_RESET_SECRET` và `FRONTEND_URL` đúng để tạo link. [Thiết lập và kiểm thử email](docs/specs/account-recovery-notifications.md)
- **AI và dữ liệu ngoài.** Cấu hình `LLM_PROVIDER`, `LLM_API_KEY`, `LLM_MODEL` để chạy với nhà cung cấp LLM. Cloudinary dùng `CLOUDINARY_*`. Tác vụ nhập sinh viên đọc CSV từ `SYNC_STUDENTS_URL` với các cột `student_code,full_name,email,phone_number`. Cột `phone_number` có thể để trống.
- **Stripe.** Trên staging cô lập, chọn `PAYMENT_PROVIDER=STRIPE_SANDBOX`, bật `STRIPE_CHECKOUT_ENABLED` và cấp khóa test, webhook secret tương ứng. [Hướng dẫn checkout, webhook và đối soát](docs/specs/payment-provider-rollout.md)

## Kiểm thử

Chạy các lệnh trong từng khối từ thư mục được ghi trên tiêu đề. Playwright và bộ đo hiệu năng dùng API fixture, nên không cần file env local, PostgreSQL thật hoặc khóa dịch vụ. Job Compose kiểm tra API thật qua Gateway với một PostgreSQL tạm và cấu hình được tạo riêng.

**Web · `frontend/`**

```sh
npm ci
npx playwright install chromium
npm run test:read-cache
npm run test:e2e
npm run test:performance
```

**Gateway và backend · thư mục gốc**

```sh
mvn -B -ntp -f gateway/pom.xml verify
mvn -B -ntp -f backend/pom.xml verify
```

Các bài tích hợp backend dùng PostgreSQL và Redis. Để bật bộ tích hợp outbox, cấu hình thêm RabbitMQ, đặt `RUN_NOTIFICATION_OUTBOX_IT=true` và dùng DB thử riêng. [Cấu hình dịch vụ và test tương ứng trong CI](.github/workflows/ci.yml)

**FastAPI · `ai-service/`**

```sh
python -m pip install -r requirements-test.txt
python -m unittest discover -s tests -v
```

**Android · `mobile/`**

```sh
./gradlew testDockerLocalDebugUnitTest assembleDockerLocalDebug
```

Trên Windows, thay `./gradlew` bằng `.\gradlew.bat`. Để kiểm tra trên Android 15, tải roster, ngắt mạng, quét QR, thu hồi phân công trước khi bật mạng lại, rồi duyệt batch bằng tài khoản ADMIN. Chạm **Sync** hai lần. Lần đầu xác nhận lượt quét, lần hai hết bản ghi chờ và PostgreSQL vẫn có đúng một lượt check-in cho vé thử.

## Triển khai và tài liệu

GitHub Actions kiểm tra web E2E, ngân sách hiệu năng, FastAPI, Spring, Android, Compose và phụ thuộc. Job audit chặn advisory mức high hoặc critical ở cây phụ thuộc frontend và lưu báo cáo npm cùng Python. Workflow phát hành chạy thủ công trên `main` sau khi CI của commit tương ứng thành công, push image lên GHCR và xuất manifest theo digest. Triển khai lên host là bước riêng.

Production dùng runtime file ngoài Git, HTTPS ở reverse proxy và PostgreSQL có backup đã kiểm tra khôi phục. Prometheus thu số liệu trên mạng nội bộ. Nếu schema còn tương thích, triển khai lại bằng manifest chứa digest của bản trước. Nếu migration không tương thích, dừng ghi và xác minh bản khôi phục trên DB riêng trước khi chuyển kết nối. [Runbook triển khai, monitoring và rollback](docs/microservices-phase-6.md)

- [Gateway và hợp đồng API](docs/microservices-phase-1.md) · [Identity, RabbitMQ và outbox](docs/microservices-phase-2.md)
- [Workshop, đăng ký và giữ chỗ](docs/microservices-phase-3.md) · [Thanh toán và điểm danh](docs/microservices-phase-4.md) · [AI và analytics](docs/microservices-phase-5.md)
- [Lộ trình web](docs/web-development-roadmap.md) · [Spec phát triển](docs/specs/README.md) · [Vận hành workshop và pilot STAFF](docs/specs/admin-workshop-operations.md) · [Kiểm chứng staging](docs/specs/staging-release-verification.md)
