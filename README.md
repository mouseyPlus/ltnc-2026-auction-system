# AuctionFlow

**Hệ thống đấu giá trực tuyến** — Bài tập lớn môn Lập trình nâng cao (LTNC).

## 1. Giới thiệu

Online Auction System là ứng dụng đấu giá trực tuyến được xây dựng theo kiến trúc **Client–Server**, cho phép nhiều người dùng kết nối tới máy chủ để theo dõi và tham gia các phiên đấu giá.

Thay vì mua bán theo giá cố định, người mua có thể cạnh tranh bằng cách đưa ra các mức giá khác nhau trong khoảng thời gian quy định. Máy chủ chịu trách nhiệm xử lý nghiệp vụ đấu giá, kiểm tra tính hợp lệ của lượt đặt giá, quản lý trạng thái phiên và lưu trữ dữ liệu tập trung.

Hệ thống được phát triển bằng Java, sử dụng JavaFX cho giao diện đồ họa, TCP Socket cho giao tiếp mạng và SQLite để lưu trữ dữ liệu.

### Phạm vi hệ thống

Hệ thống hướng tới ba nhóm vai trò:

- **Bidder:** Người tham gia đấu giá và đặt giá cho sản phẩm.
- **Seller:** Người sở hữu và đưa sản phẩm lên đấu giá.
- **Admin:** Quản trị viên hệ thống.

Các sản phẩm được chia thành ba danh mục chính: Art, Jewelry và Vehicles.

Một Auction Session có thể chứa nhiều sản phẩm đấu giá độc lập (Auction Lots), với lịch đấu giá và giới hạn số lượng sản phẩm được đăng ký chung.

## 2. Công nghệ sử dụng

| Thành phần | Công nghệ |
|---|---|
| Ngôn ngữ lập trình | Java 25 |
| Giao diện đồ họa | JavaFX 25.0.4, FXML, CSS |
| Lập trình mạng | Java TCP Socket |
| Giao thức dữ liệu | JSON (Gson), newline-delimited messages |
| Cơ sở dữ liệu | SQLite |
| Database Driver | SQLite JDBC 3.49.1.0 |
| Build Tool | Apache Maven |
| Unit Testing | JUnit 5 |
| Code Convention | Checkstyle – Google Java Style |
| CI/CD | GitHub Actions |

### Yêu cầu môi trường

Trước khi chạy dự án, cần cài đặt:

- **JDK 25** hoặc phiên bản tương thích với Java 25.
- **Apache Maven**.
- Git để tải source code.

Kiểm tra môi trường:

```bash
java -version
mvn -version
```

## 3. Cấu trúc dự án

Dự án sử dụng cấu trúc Maven tiêu chuẩn, phân chia các thành phần theo chức năng.

```text
ltnc-2026-auction-system/
│
├── .github/
│   └── workflows/
│       ├── ci.yml
│       └── maven.yml
│
├── docs/
│   ├── contracts/              # Network integration contracts
│   └── database/               # Database design and persistence contracts
│
├── src/
│   ├── main/
│   │   ├── java/com/auction/
│   │   │   ├── controller/     # JavaFX Controllers
│   │   │   ├── database/       # Database Connection and DAO
│   │   │   ├── enums/          # System enumerations
│   │   │   ├── exceptions/     # Custom Exceptions
│   │   │   ├── factory/        # Item Factory
│   │   │   ├── manager/        # Auction Manager
│   │   │   ├── model/          # Domain Models
│   │   │   ├── network/        # TCP Client, Server and Protocol
│   │   │   ├── pattern/        # Observer-related components
│   │   │   ├── service/        # Business Logic and Authentication
│   │   │   ├── ui/             # UI Models and Client Services
│   │   │   ├── Main.java       # Client Entry Point
│   │   │   └── ServerMain.java # Server Entry Point
│   │   │
│   │   └── resources/
│   │       ├── db/
│   │       │   └── schema.sql
│   │       └── com/auction/
│   │           ├── fxml/       # JavaFX Views
│   │           ├── css/        # Stylesheets
│   │           ├── fonts/      # Application Fonts
│   │           └── image/      # Application Images
│   │
│   └── test/
│       └── java/
│           ├── com/auction/    # Unit and Integration Tests
│           └── service/        # Service Tests
│
├── pom.xml
└── README.md
```

### Các module chính

- **Controller:** Tiếp nhận và xử lý tương tác từ người dùng trên giao diện JavaFX.
- **Model:** Chứa các đối tượng nghiệp vụ như User, Item, Auction, Bid và các loại sản phẩm cụ thể.
- **Network:** Triển khai giao tiếp TCP giữa Client và Server, xử lý kết nối, mã hóa/giải mã thông điệp JSON và quản lý các sự kiện gửi tới Client.
- **Service:** Chứa logic nghiệp vụ như xác thực tài khoản, kiểm tra lượt đặt giá, quản lý trạng thái và xử lý các thao tác đấu giá.
- **Database:** Quản lý kết nối SQLite và các thao tác truy xuất dữ liệu thông qua mô hình DAO.

## 4. Kiến trúc hệ thống

Hệ thống được chia thành hai tiến trình chính.

### Client

Client được xây dựng bằng JavaFX theo mô hình MVC.

Các thành phần chính:

- **FXML:** Định nghĩa giao diện.
- **Controller:** Xử lý sự kiện và tương tác.
- **UI Service:** Gửi yêu cầu tới Server và chuyển đổi dữ liệu nhận được thành dữ liệu phục vụ giao diện.

Client không truy cập trực tiếp vào cơ sở dữ liệu mà thực hiện giao tiếp thông qua TCP Socket.

### Server

Server chịu trách nhiệm quản lý toàn bộ nghiệp vụ và dữ liệu của hệ thống.

Các thành phần chính:

- **AuctionServer:** Tiếp nhận kết nối từ nhiều Client.
- **ClientHandler:** Xử lý yêu cầu của từng kết nối.
- **AuctionServiceGateway:** Trung gian giữa Network và Business Logic.
- **AuctionService:** Xử lý nghiệp vụ đấu giá.
- **AuctionScheduler:** Theo dõi thời gian và tự động cập nhật trạng thái phiên.
- **DAO:** Thực hiện truy vấn và lưu trữ dữ liệu trong SQLite.

### Giao tiếp Client–Server

Hai phía giao tiếp qua TCP Socket với các thông điệp JSON được gửi theo từng dòng.

Mỗi thông điệp bao gồm các thành phần chính:

- `version`: Phiên bản giao thức.
- `type`: Loại yêu cầu hoặc phản hồi.
- `requestId`: Định danh yêu cầu.
- `payload`: Dữ liệu đi kèm.

Server xử lý nhiều kết nối đồng thời và gửi phản hồi tương ứng với từng yêu cầu. Đối với các sự kiện đấu giá realtime, Server có thể chủ động gửi thông báo tới những Client đang theo dõi phiên đấu giá.

## 5. Cơ sở dữ liệu

Hệ thống sử dụng **SQLite** để lưu trữ dữ liệu tập trung tại phía Server.

Cơ sở dữ liệu hiện có các bảng chính:

| Bảng | Chức năng |
|---|---|
| `USERS` | Lưu thông tin tài khoản |
| `USER_ROLES` | Quản lý vai trò người dùng |
| `ITEMS` | Lưu thông tin sản phẩm |
| `AUCTION_SESSIONS` | Quản lý các phiên đấu giá và lịch đăng ký sản phẩm |
| `AUCTIONS` | Lưu các phiên đấu giá của từng sản phẩm |
| `BIDS` | Lưu lịch sử đặt giá |

### Auction Session và Auction Lot

Một Auction Session đại diện cho một đợt đấu giá có lịch trình và danh mục sản phẩm xác định.

Mỗi sản phẩm được đăng ký vào Session sẽ trở thành một Auction Lot độc lập, có giá khởi điểm, trạng thái và lịch sử đặt giá riêng.

Database áp dụng các ràng buộc nhằm đảm bảo:

- Sản phẩm chỉ được đăng ký vào Session đang mở và còn thời hạn.
- Danh mục sản phẩm phải phù hợp với Session.
- Lịch đấu giá của Lot phải đồng nhất với lịch của Session.
- Số lượng Lot không vượt quá giới hạn của Session (mặc định tối đa 15).
- Không thể tùy ý thay đổi quan hệ đăng ký sau khi đã được thiết lập.

Database được tự động khởi tạo khi Server khởi động lần đầu. File SQLite mặc định được lưu tại:

```text
data/auction.db
```

## 6. Cài đặt và chạy chương trình

Clone repository:

```bash
git clone https://github.com/mouseyPlus/ltnc-2026-auction-system.git
cd ltnc-2026-auction-system
```

### 6.1. Build và kiểm thử

Build và chạy Unit Test:

```bash
mvn clean test
```

Chạy Checkstyle riêng:

```bash
mvn checkstyle:check
```

### 6.2. Khởi động Server

Mở một Terminal tại thư mục gốc của dự án và chạy:

```bash
mvn compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java -Dexec.mainClass=com.auction.ServerMain
```

Server sẽ thực hiện lần lượt:

1. Khởi tạo và kiểm tra cấu trúc database SQLite.
2. Khởi tạo các DAO và Service cần thiết.
3. Khởi chạy Auction Scheduler.
4. Mở TCP Server tại cổng mặc định `8080`.
5. Chờ các Client kết nối.

Khi Server khởi động thành công, Terminal sẽ hiển thị thông tin cổng đang lắng nghe.

Giữ Terminal này hoạt động trong suốt quá trình sử dụng hệ thống.

### 6.3. Khởi động Client

Sau khi Server đã hoạt động, mở một Terminal khác tại thư mục dự án và chạy:

```bash
mvn javafx:run
```

Client sẽ khởi động giao diện JavaFX và kết nối tới Server tại địa chỉ mặc định:

```text
Host: 127.0.0.1
Port: 8080
```

Màn hình Home sẽ tải danh sách phiên đấu giá từ Server.

### 6.4. Chạy nhiều Client

Để mô phỏng nhiều người dùng tham gia hệ thống:

1. Khởi động một Server duy nhất.
2. Mở Terminal hoặc Run Configuration riêng cho từng Client.
3. Chạy lệnh `mvn javafx:run` cho mỗi Client.
4. Các Client sẽ cùng kết nối tới Server thông qua địa chỉ và cổng đã cấu hình.

Server quản lý các kết nối riêng biệt, cho phép nhiều người dùng gửi yêu cầu đồng thời.

Để tắt Server, sử dụng `Ctrl + C` tại Terminal chạy Server.

### 6.5. Cấu hình địa chỉ Server (LAN)

Client mặc định kết nối tới `127.0.0.1:8080`. Khi Server chạy trên một máy
khác trong mạng LAN, chỉ định địa chỉ IP của máy chạy Server qua Maven
properties (`pom.xml` đã truyền hai properties này vào JVM của client):

```bash
mvn javafx:run -Dauction.server.host=192.168.1.10
mvn javafx:run -Dauction.server.host=192.168.1.10 -Dauction.server.port=8080
```

IP `192.168.1.10` chỉ là ví dụ — thay bằng địa chỉ LAN thực của máy Server.
Không hardcode IP vào source code.

Hướng dẫn thiết lập hai máy:

1. **Máy A:** khởi động đúng **một** Auction Server (xem mục 6.2). Server lắng
   nghe trên tất cả các network interface (`new ServerSocket(port)`), nên các
   máy khác trong LAN kết nối được mà không cần thay đổi code. Máy A cũng có
   thể chạy thêm một Client kết nối tới `127.0.0.1` như bình thường.
2. **Máy A:** tìm địa chỉ LAN IPv4:
   - Windows: `ipconfig` (xem mục *IPv4 Address* của adapter đang dùng).
   - Linux/macOS: `ip addr` / `ifconfig`.
3. **Máy A:** mở inbound TCP cổng `8080` trên firewall
   (Windows Defender Firewall → Inbound Rules → New Rule → Port → TCP 8080 → Allow).
4. **Máy B:** chạy Client trỏ tới IP LAN của Máy A:
   ```bash
   mvn javafx:run -Dauction.server.host=<LAN-IP-của-Máy-A>
   ```

Lưu ý quan trọng:

- **Không khởi động Server trên Máy B.** Mỗi Server sở hữu database SQLite
  riêng; hai Server chạy song song là hai hệ thống độc lập, không chia sẻ
  session, lot hay người dùng. Máy B chỉ cần chạy Client.
- Khi một máy tạo Auction Session mới, mọi client đang kết nối sẽ nhận sự kiện
  `SESSION_LIST_UPDATED` và tự tải lại danh sách session mà không cần khởi
  động lại hay refresh thủ công.

## 7. Các chức năng hiện có

### 7.1. Giao diện người dùng

| Chức năng | Mô tả |
|---|---|
| Home | Hiển thị danh sách đấu giá lấy từ Server |
| Auction Calendar | Lọc và lựa chọn thời gian theo tháng |
| Filtering | Lọc theo trạng thái, địa điểm và danh mục |
| Sign In | Đăng nhập thông qua Server |
| Sign Up | Đăng ký tài khoản mới |
| Sell Form | Giao diện nhiều bước hỗ trợ nhập thông tin sản phẩm |

Luồng Seller hiện hỗ trợ đăng bán end-to-end: chọn danh mục, nhập thông tin sản phẩm, tải lên 3–6 ảnh (JPG/JPEG/PNG, tối đa 10 MiB mỗi ảnh), chọn Auction Session còn nhận đăng ký và cung cấp thông tin liên hệ. Client tải ảnh lên Server trước; Server kiểm tra quyền sở hữu media, trạng thái và sức chứa của Session, sau đó lưu Item, gallery, thông tin chi tiết, liên hệ và Auction trong một transaction. Khi thành công, giao diện hiển thị trang xác nhận và mục My Selling có thể tải lại listing đã lưu.

### 7.2. Backend và Network

| Chức năng | Mô tả |
|---|---|
| User Registration | Đăng ký tài khoản và lưu thông tin vào database |
| Authentication | Xác thực tài khoản thông qua Server |
| Auction Listing | Truy vấn danh sách phiên đấu giá |
| Create Auction | Tạo phiên đấu giá cho sản phẩm hợp lệ |
| Get Auction | Truy vấn thông tin một phiên đấu giá |
| Join / Leave Auction | Tham gia hoặc rời phiên đấu giá |
| Place Bid | Xử lý và kiểm tra lượt đặt giá |
| Auction Scheduler | Tự động cập nhật trạng thái theo thời gian |
| Realtime Events | Phát thông báo khi giá đấu hoặc trạng thái phiên thay đổi |

Tài khoản đăng ký mới mặc định được gán hai vai trò `BIDDER` và `SELLER`; vai trò `ADMIN` được cấp riêng, không thông qua chức năng đăng ký công khai. Server kiểm tra quyền tại phía backend đối với các thao tác yêu cầu vai trò phù hợp.

### 7.3. Các cơ chế nghiệp vụ và xử lý đồng thời

**Bid Validation**

Một lượt đặt giá được kiểm tra dựa trên trạng thái, thời gian của phiên, quyền của người đặt và mức giá hiện tại.

Mức giá mới phải đáp ứng bước giá tối thiểu của hệ thống. Người bán không được đặt giá cho phiên đấu giá của chính mình.

**Concurrent Bidding**

Nghiệp vụ đặt giá sử dụng cơ chế khóa riêng theo từng Auction ID (`ReentrantLock`) để tránh xung đột khi nhiều yêu cầu đặt giá cùng tác động tới một phiên.

Các lượt đặt giá hợp lệ được lưu trữ trước khi phát sự kiện cập nhật.

**Realtime Notification**

Server sử dụng cơ chế đăng ký theo dõi và phát sự kiện qua Socket. Các sự kiện chính bao gồm:

- `AUCTION_STARTED`
- `BID_UPDATE`
- `AUCTION_CLOSED`

**Automatic Auction Lifecycle**

Auction Scheduler định kỳ kiểm tra thời gian và tự động chuyển trạng thái:

```text
OPEN → RUNNING → FINISHED
```

Các phiên cũng có thể được chuyển sang trạng thái `CANCELED` theo nghiệp vụ.

### 7.4. Kiểm thử và chất lượng mã nguồn

Dự án sử dụng JUnit 5 để kiểm thử các thành phần quan trọng:

- Auction và Bid Models.
- Database Connection, Schema và Database Initialization.
- Các DAO quản lý User, Item, Auction và Bid.
- Authentication và Password Hashing.
- Network Protocol và xử lý kết nối nhiều Client.

GitHub Actions được thiết lập để tự động build và kiểm thử mã nguồn. Checkstyle được sử dụng để kiểm tra quy chuẩn code theo Google Java Style.

## 8. Design Patterns và nguyên tắc OOP

Các thành phần trong dự án có áp dụng những kỹ thuật và mẫu thiết kế hướng đối tượng:

- **Encapsulation:** Đóng gói dữ liệu và kiểm soát truy cập thông qua các phương thức phù hợp.
- **Inheritance:** Tổ chức các lớp sản phẩm theo danh mục cụ thể.
- **Polymorphism:** Sử dụng các kiểu dữ liệu và hành vi chung thông qua lớp cơ sở.
- **Abstraction:** Tách biệt các interface và tầng xử lý nghiệp vụ.

Các Design Patterns được thể hiện trong mã nguồn:

- **Singleton:** `AuctionManager` quản lý một instance dùng chung.
- **Factory:** `ItemFactory` hỗ trợ khởi tạo các loại sản phẩm theo danh mục.
- **Observer / Event Listener:** Cơ chế thông báo thay đổi giá và trạng thái đấu giá tới các Client đang theo dõi.

## 9. Video Demo

**Video demo hệ thống:**

https://drive.google.com/file/d/1Q4L0Vjt2EUGlFd_iYt4WkYD77ExtorIV/view?usp=sharing

Video cần thể hiện quá trình chạy thực tế của Server và nhiều Client, các chức năng chính cũng như những tình huống kỹ thuật quan trọng đã triển khai.

## 10. Hướng phát triển

Một số thành phần có thể tiếp tục được mở rộng:

- Hoàn thiện luồng đăng bán sản phẩm từ giao diện Seller tới Database.
- Kết nối giao diện lựa chọn Auction Session với dữ liệu thực từ Server.
- Hoàn thiện màn hình chi tiết sản phẩm và đấu giá trực tiếp.
- Tích hợp đầy đủ các sự kiện realtime vào giao diện Client.
- Bổ sung các tính năng nâng cao như Auto-Bidding, Anti-Sniping và biểu đồ lịch sử giá đấu.

---

*Project developed as part of the Advanced Programming course (LTNC).*
