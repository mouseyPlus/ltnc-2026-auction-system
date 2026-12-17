# Backend–Network Integration Contract

**Phiên bản:** 1.0\
**Trạng thái:** Quy ước kỹ thuật áp dụng cho giai đoạn tích hợp Backend–Network\
**Phạm vi:** Java 25, Maven, SQLite, TCP Socket, Gson\
**Mục tiêu:** Backend và Network phát triển độc lập nhưng kết nối được với nhau mà không trùng lặp business logic.

---

## 1. Quyết định kiến trúc

Nhóm thống nhất sử dụng các quy tắc sau:

1. **Network protocol:** TCP + UTF-8 + NDJSON + Gson.
2. **Backend là nơi duy nhất xử lý nghiệp vụ đấu giá.** Network không tự tính giá hiện tại, bước giá tối thiểu, người thắng hoặc trạng thái auction.
3. **Backend là nơi duy nhất truy cập DAO.** Network không gọi `AuctionDAO`, `BidDAO`, `ItemDAO` hoặc `UserDAO` trực tiếp.
4. **Mỗi bid phải được database commit thành công trước khi cập nhật trạng thái trong memory và phát sự kiện realtime.**
5. **Danh tính người dùng lấy từ session do Server xác thực.** Không tin `bidderId`, `sellerId` hoặc role do Client gửi trong request.
6. Domain model (`Auction`, `Bid`, `User`, `Item`) không được serialize trực tiếp qua Socket. Network dùng message/DTO riêng.
7. Mọi thay đổi source code phải nằm trong feature branch tạo từ integration branch mới nhất và được review trước khi merge.

### 1.1. Luồng phụ thuộc

```text
JavaFX UI
   │
   ▼
AuctionClient API
   │  TCP / UTF-8 / NDJSON
   ▼
AuctionServer ── ClientHandler
   │
   ▼
AuctionService
   │
   ├── Domain: Auction, Bid, User, Item
   │
   └── DAO: AuctionDAO, BidDAO, UserDAO, ItemDAO

AuctionService events
   │
   ▼
Network event broadcaster
   │
   ▼
Các Client đang subscribe auction tương ứng
```

---

## 2. Backend contract

**Package gốc:** `com.auction.service`\
**Trách nhiệm:** điều phối domain model, DAO, validation, transaction, lifecycle và sự kiện nghiệp vụ.

### 2.1. API tối thiểu

Backend cung cấp một `AuctionService` (interface hoặc class triển khai đều được, nhưng public API phải thống nhất):

```java
public interface AuctionService {
    AuctionSnapshot createAuction(
        CreateAuctionCommand command,
        long authenticatedSellerId
    );

    AuctionSnapshot getAuction(long auctionId);

    PlaceBidResult placeBid(
        long auctionId,
        long authenticatedBidderId,
        long amount
    );

    AuctionSnapshot startAuction(long auctionId);

    AuctionCloseResult closeAuction(long auctionId);

    void addListener(long auctionId, AuctionEventListener listener);

    void removeListener(long auctionId, AuctionEventListener listener);
}
```

Các method có thể khai báo checked exception hoặc dùng exception nghiệp vụ thống nhất. Không trả `null` để biểu thị lỗi; dùng result/exception có ý nghĩa rõ ràng.

### 2.2. DTO cần có

Các DTO trong Service là dữ liệu nội bộ giữa Backend và Network adapter. Nên dùng immutable class hoặc Java `record`.

| DTO | Trường tối thiểu |
|---|---|
| `CreateAuctionCommand` | `itemId`, `startingPrice`, `startTimeUtc`, `endTimeUtc` |
| `AuctionSnapshot` | `auctionId`, `itemId`, `sellerId`, `startingPrice`, `currentPrice`, `status`, `startTimeUtc`, `endTimeUtc`, `bidCount`, `highestBidderId` (nullable) |
| `PlaceBidResult` | `accepted`, `auctionId`, `bidId` (nullable nếu bị từ chối), `amount`, `currentPrice`, `reasonCode` (nullable nếu thành công) |
| `AuctionCloseResult` | `auctionId`, `status`, `winnerId` (nullable), `winningBidId` (nullable), `winningAmount` (nullable) |
| `AuctionEvent` | `eventType`, `auctionId`, `auctionSnapshot` hoặc `bidSnapshot` liên quan |
| `BidSnapshot` | `bidId`, `auctionId`, `bidderId`, `amount`, `timestampUtc` |

Không để Network phụ thuộc trực tiếp vào implementation của DAO. Network chỉ làm việc với Service API và chuyển kết quả thành wire message.

### 2.3. Quy tắc nghiệp vụ đấu giá

Các quy tắc sau là chuẩn chung cho Backend và Network:

| Điều kiện | Quy định |
|---|---|
| `OPEN` | Đang chờ đến thời điểm bắt đầu; **không nhận bid** |
| `RUNNING` | Đang diễn ra; nhận bid nếu còn trong thời gian đấu giá |
| `FINISHED` | Đã kết thúc; không nhận bid |
| `CANCELED` | Đã hủy; không nhận bid |
| Thời gian nhận bid | `startTimeUtc <= now < endTimeUtc` và status phải là `RUNNING` |
| Bidder | Không được là Seller của chính auction |
| Amount | Số nguyên dương `long`, đơn vị VND |
| Bước giá tối thiểu | `max(1, ceil(currentPrice * 1%))` |
| Giá bid hợp lệ | `amount >= currentPrice + minimumIncrement`, có kiểm tra tràn `long` |
| Current price | Giá bid được chấp nhận gần nhất; nếu chưa có bid thì bằng `startingPrice` |
| Winner | Bid hợp lệ có amount cao nhất tại thời điểm đóng auction; nếu không có bid thì không có winner |

`OPEN → RUNNING → FINISHED` là luồng thông thường. Auction hết hạn trước khi Scheduler kịp chuyển sang `RUNNING` vẫn phải được đóng và không có winner. Việc hủy chỉ được thực hiện qua nghiệp vụ Backend có kiểm tra quyền; không cho Network tự đổi status.

**Lưu ý tương thích code hiện tại:** `Auction.placeBid()` đang cho phép cả `OPEN` và `RUNNING`. Cần điều chỉnh để chỉ `RUNNING` được đặt giá. Phép tính bước giá cần dùng integer arithmetic và kiểm tra overflow, không dùng phép tính `double` cho tiền.

### 2.4. Quy trình xử lý bid bắt buộc

Một server process là writer duy nhất của SQLite database trong phạm vi ứng dụng này. Backend phải serialize các thao tác trên cùng một `auctionId` bằng lock theo auction (hoặc cơ chế tương đương).

```text
Nhận request đã xác thực
        │
        ▼
Acquire lock theo auctionId
        │
        ▼
Đọc trạng thái và giá hiện tại nhất quán
        │
        ▼
Validate status, time, seller, amount và minimum increment
        │
        ├── Không hợp lệ ──► Trả PlaceBidResult rejected; không ghi DB, không notify
        │
        ▼
INSERT bid và COMMIT database
        │
        ├── DB failure ──► Trả lỗi; không đổi memory, không notify
        │
        ▼
Cập nhật Auction in-memory với bid đã persist
        │
        ▼
Enqueue AuctionEvent theo thứ tự bid được chấp nhận
        │
        ▼
Release lock
        │
        ├── Trả PlaceBidResult cho request
        └── Event dispatcher notify listeners ngoài lock
```

Yêu cầu bổ sung:

- Mọi request đặt giá cho cùng auction phải đi qua cùng cơ chế lock của Service.
- Không gọi socket write hoặc chạy callback Network khi đang giữ lock nghiệp vụ.
- Event phải được enqueue theo thứ tự bid commit thành công. Listener chậm hoặc lỗi không được làm hỏng bid đã lưu hay chặn các listener khác.
- Khi Service khởi động, phải load các auction cần phục vụ và khôi phục bid history từ database trước khi nhận request đặt giá.
- Nếu process dừng sau DB commit nhưng trước broadcast, database vẫn là nguồn dữ liệu chuẩn. Client có thể lấy lại trạng thái bằng `GET_AUCTION`/`JOIN_AUCTION`.
- Không được để hai đường code khác nhau cùng cập nhật `currentPrice` hoặc bid history.

**Điểm cần sửa trong domain hiện tại:** tách bước validate bid khỏi bước ghi nhận bid đã persist. `Auction.placeBid()` không được tự notify Observer trước khi Service xác nhận database commit thành công. Có thể bổ sung API nội bộ như `validateBid(...)` và `recordPersistedBid(...)`; tên cụ thể do implementation quyết định nhưng phải giữ đúng semantics trên.

### 2.5. Auction order và thanh toán (MVP)

- Khi auction kết thúc và có người thắng, Service tạo đúng một `AuctionOrder` cho auction,
  với `PaymentStatus.PENDING`. Auction không có người thắng thì không tạo order.
- `paymentDueAt` là `endTimeUtc` cộng 24 giờ. Thanh toán thành công chỉ hợp lệ khi thời điểm
  hiện tại còn trước deadline và chỉ chuyển `PENDING → PAID`.
- Nếu hiện tại lớn hơn hoặc bằng `paymentDueAt` mà order chưa thanh toán, order chuyển
  `PENDING → EXPIRED`. `PAID` và `EXPIRED` là trạng thái cuối; order `EXPIRED` không được
  thanh toán muộn.
- Auction luôn giữ `FINISHED` sau khi kết thúc, bất kể order đang `PENDING`, `PAID` hay
  `EXPIRED`. Trạng thái thanh toán không thay đổi `AuctionStatus`.
- Mỗi auction có tối đa một order. MVP không có refund, trạng thái `FAILED`, hoặc tự động
  trao sản phẩm cho bidder xếp thứ hai.
- Sau khi order `EXPIRED`, seller có thể tự tạo auction mới cho sản phẩm; hệ thống không tự
  tạo auction mới.
- Chưa tích hợp payment gateway hoặc UI cart. Các quy tắc này là hợp đồng chuẩn bị cho
  `AuctionService`, không yêu cầu xây payment subsystem trong giai đoạn này.

### 2.6. Lifecycle và Scheduler

- Backend Service sở hữu logic `startAuction` và `closeAuction`.
- Scheduler chỉ làm nhiệm vụ tìm các auction đến hạn rồi gọi Service; không tự sửa `Auction.status` và không truy cập DAO để tự xử lý nghiệp vụ.
- `startAuction`: chỉ chuyển `OPEN → RUNNING` khi `now >= startTimeUtc` và `now < endTimeUtc`.
- `closeAuction`: khi `now >= endTimeUtc`, chuyển auction đang hoạt động/chờ sang `FINISHED`, xác định winner từ bid đã persist và phát `AUCTION_CLOSED`.
- Các thao tác start/close phải idempotent: Scheduler gọi lặp không được tạo trạng thái sai hoặc phát nhiều event kết thúc.
- Khoảng polling mặc định 1 giây, có thể cấu hình. Dùng `Clock` có thể inject để unit test thời gian ổn định.
- Nếu cần truy vấn auction đến hạn, bổ sung method phù hợp trong DAO thay vì load toàn bộ dữ liệu ở mỗi tick.

### 2.7. Observer / event

Backend phát các event tối thiểu:

- `BID_ACCEPTED`
- `AUCTION_STARTED`
- `AUCTION_CLOSED`

Event chỉ được phát sau khi thay đổi tương ứng đã được persist và phản ánh vào state trong memory. Network đăng ký listener theo `auctionId`; khi client rời auction hoặc disconnect phải gỡ listener tương ứng.

---

## 3. Network contract

**Package gốc:** `com.auction.network`\
**Trách nhiệm:** TCP connection, protocol parsing/encoding, session, request routing, subscriptions và broadcast. Network không chứa business rules đấu giá và không truy cập DAO.

### 3.1. Protocol chính thức

**TCP + UTF-8 + NDJSON (Newline-Delimited JSON) + Gson.**

- Một message tương ứng đúng một JSON object trên một dòng.
- Mỗi message kết thúc bằng `\n`.
- UTF-8 cho cả hai chiều.
- Gửi bằng `BufferedWriter`; ghi JSON, ghi `\n`, rồi `flush()`.
- Nhận theo từng dòng; không dùng Java Object Serialization, `ObjectInputStream`/`ObjectOutputStream`, `writeUTF()`/`readUTF()`.
- Giới hạn phần JSON của một message tối đa **65.536 bytes (64 KiB)**, không tính byte kết thúc dòng `\n` (và `\r` nếu dùng CRLF).
- Receiver phải giới hạn dữ liệu **ngay trong lúc đọc**: đọc byte theo byte hoặc dùng bounded line reader với buffer tối đa 65.536 bytes; nếu vượt giới hạn thì dừng đọc, từ chối message và đóng connection. Không dùng `BufferedReader.readLine()` không giới hạn rồi mới kiểm tra độ dài, vì khi đó dữ liệu quá lớn đã có thể được buffer vào memory. Sau khi nhận đủ một dòng, decode UTF-8 nghiêm ngặt rồi mới parse JSON.
- JSON không hợp lệ, thiếu trường bắt buộc hoặc `version` không hỗ trợ phải nhận `ERROR` phù hợp; không làm sập server.
- Mỗi socket connection chỉ có một luồng ghi logic. Nếu nhiều thread cùng gửi tới một client, phải serialize write bằng queue hoặc lock riêng cho connection.

### 3.2. Envelope thống nhất

Mọi message dùng chung cấu trúc:

```json
{
  "version": 1,
  "type": "PLACE_BID",
  "requestId": "req-001",
  "payload": {
    "auctionId": 42,
    "amount": 1200000
  }
}
```

- `version`: số nguyên protocol version; hiện tại là `1`.
- `type`: message type viết hoa `UPPER_SNAKE_CASE`.
- `requestId`: bắt buộc với request từ Client; response phải echo lại đúng ID. Server-push event không gắn với request dùng `null`.
- `payload`: JSON object. Không nhét toàn bộ message vào một chuỗi JSON bên trong JSON.

### 3.3. Client → Server message types

| Type | Payload tối thiểu | Yêu cầu |
|---|---|---|
| `AUTHENTICATE` | `username`, `password` | Xác thực và tạo session cho connection |
| `GET_CURRENT_USER_PROFILE` | Có thể rỗng | Lấy hồ sơ của user trong session |
| `UPDATE_CURRENT_USER_PROFILE` | `displayName` | Cập nhật tên hiển thị user trong session; avatar hiện chỉ đọc |
| `CHANGE_PASSWORD` | `currentPassword`, `newPassword` | Xác minh mật khẩu hiện tại và đổi mật khẩu |
| `CREATE_LISTING` | `submissionId`, item fields, `mediaIds`, `coverMediaId`, auction fields | Tạo item, gallery và auction trong cùng transaction; submission ID UUID ổn định qua retry |
| `CREATE_ITEM` | Item fields | Endpoint cũ, giữ tương thích |
| `CREATE_AUCTION` | `itemId`, `startingPrice`, `startTimeUtc`, `endTimeUtc` | Tạo auction; seller ID lấy từ session, Backend phải kiểm tra quyền sở hữu item |
| `GET_AUCTION` | `auctionId` | Lấy trạng thái auction |
| `JOIN_AUCTION` | `auctionId` | Subscribe nhận event và trả snapshot hiện tại |
| `LEAVE_AUCTION` | `auctionId` | Unsubscribe |
| `PLACE_BID` | `auctionId`, `amount` | Đặt giá; identity lấy từ session |
| `DISCONNECT` | Có thể rỗng | Đóng session/connection sạch sẽ |

`PLACE_BID` **không được có `bidderId`, `sellerId` hoặc `role`**. Nếu Client gửi các trường này, Server phải bỏ qua hoặc từ chối request; tuyệt đối không dùng chúng làm danh tính.

`UPDATE_CURRENT_USER_PROFILE` lấy `userId` duy nhất từ session và chỉ cho phép sửa `displayName` (1–100 ký tự sau khi trim); không cho phép sửa username, roles, password hoặc avatar. Các trường thừa như `userId` hay `avatarMediaId` trong payload không thay đổi danh tính hoặc avatar. Password payloads và hashes không được ghi log.

`CREATE_LISTING` lấy chủ sở hữu duy nhất từ session, không nhận `ownerId`/`sellerId` hoặc `imagePath`. `mediaIds` giữ thứ tự gallery; mọi media phải ở trạng thái `READY` và thuộc user trong session. `submissionId` là UUID do Client giữ ổn định qua các lần retry, độc lập với `requestId`: cùng key và cùng payload trả lại các ID ban đầu; cùng key với payload khác trả `ERROR` code `CONFLICT`. Item, gallery, auction và idempotency result được commit hoặc rollback cùng nhau. `CREATE_ITEM` và `CREATE_AUCTION` tiếp tục được hỗ trợ riêng cho client cũ.

### 3.4. Server → Client message types

| Type | Ý nghĩa |
|---|---|
| `AUTH_RESULT` | Kết quả xác thực; thành công có `userId`, `role`, `displayName` |
| `USER_PROFILE` | Hồ sơ hiện tại/đã cập nhật gồm `userId`, `username`, `displayName`, `email`, `phone`, nullable `avatarMediaId`, và `roles` |
| `CHANGE_PASSWORD_RESULT` | Xác nhận đổi mật khẩu thành công; concurrent update trả `ERROR` code `CONFLICT` |
| `LISTING_CREATED` | `submissionId`, `itemId`, `auctionId`, item snapshot và auction snapshot |
| `AUCTION_CREATED` | Snapshot của auction vừa tạo; echo `requestId` |
| `AUCTION_STATE` | Snapshot auction trả lời `GET_AUCTION` |
| `JOIN_RESULT` | Xác nhận join và gửi snapshot hiện tại |
| `LEAVE_RESULT` | Xác nhận leave |
| `BID_RESULT` | Kết quả riêng cho request đặt giá; echo `requestId` |
| `BID_UPDATE` | Event broadcast cho các client đang theo dõi auction |
| `AUCTION_STARTED` | Server thông báo auction bắt đầu |
| `AUCTION_CLOSED` | Server thông báo kết thúc và winner/no-winner |
| `ERROR` | Protocol, authentication, authorization hoặc server error |

### 3.5. Ví dụ message

**Request tạo listing nguyên tử:**

```json
{
  "version": 1,
  "type": "CREATE_LISTING",
  "requestId": "req-create-listing-001",
  "payload": {
    "submissionId": "b6c4a99e-6da4-4ad5-8813-27bc7179c674",
    "name": "Painting",
    "description": "Oil on canvas",
    "category": "ART",
    "location": "Hanoi",
    "mediaIds": [31, 32, 33],
    "coverMediaId": 32,
    "startingPrice": 1000000,
    "startTimeUtc": "2027-05-01T10:00:00Z",
    "endTimeUtc": "2027-05-01T12:00:00Z",
    "sessionId": null
  }
}
```

Client phải giữ nguyên `submissionId` và các effective payload fields khi retry sau timeout; tạo request mới với requestId khác là an toàn. `LISTING_CREATED` echo cùng submissionId và trả item/auction snapshots cùng hai ID.

**Request tạo auction:**

```json
{
  "version": 1,
  "type": "CREATE_AUCTION",
  "requestId": "req-create-001",
  "payload": {
    "itemId": 15,
    "startingPrice": 1000000,
    "startTimeUtc": "2026-11-30T02:00:00Z",
    "endTimeUtc": "2026-11-30T04:00:00Z"
  }
}
```

Server lấy seller ID từ session đã xác thực; không nhận `sellerId` từ payload. Khi tạo thành công, trả `AUCTION_CREATED` với `requestId` tương ứng và payload là `AuctionSnapshot`.

**Request đặt giá:**

```json
{
  "version": 1,
  "type": "PLACE_BID",
  "requestId": "req-001",
  "payload": {
    "auctionId": 42,
    "amount": 1200000
  }
}
```

**Response đặt giá thành công (chỉ gửi cho client tạo request):**

```json
{
  "version": 1,
  "type": "BID_RESULT",
  "requestId": "req-001",
  "payload": {
    "accepted": true,
    "auctionId": 42,
    "bidId": 78,
    "amount": 1200000,
    "currentPrice": 1200000,
    "reasonCode": null
  }
}
```

**Response đặt giá bị từ chối:**

```json
{
  "version": 1,
  "type": "BID_RESULT",
  "requestId": "req-002",
  "payload": {
    "accepted": false,
    "auctionId": 42,
    "bidId": null,
    "amount": 1100000,
    "currentPrice": 1200000,
    "reasonCode": "MINIMUM_INCREMENT_NOT_MET"
  }
}
```

**Broadcast update (gửi tới tất cả client đang subscribe auction, bao gồm cả người vừa bid):**

```json
{
  "version": 1,
  "type": "BID_UPDATE",
  "requestId": null,
  "payload": {
    "auctionId": 42,
    "bidId": 78,
    "bidderId": 14,
    "amount": 1200000,
    "currentPrice": 1200000,
    "timestampUtc": "2026-11-29T10:00:00Z"
  }
}
```

Các ví dụ trên là wire format; field mapping sang DTO phải được thống nhất trong `MessageCodec` và test.

### 3.6. Error codes

Dùng mã ổn định để UI xử lý; message text chỉ để hiển thị/debug.

- `INVALID_REQUEST`
- `UNSUPPORTED_VERSION`
- `UNAUTHENTICATED`
- `FORBIDDEN`
- `CONFLICT`
- `NOT_FOUND`
- `AUCTION_NOT_OPEN`
- `AUCTION_NOT_RUNNING`
- `AUCTION_EXPIRED`
- `INVALID_BID`
- `MINIMUM_INCREMENT_NOT_MET`
- `SERVER_BUSY`
- `INTERNAL_ERROR`

Lỗi nghiệp vụ đặt giá nên trả `BID_RESULT` với `accepted=false` và `reasonCode`. Lỗi protocol/authentication hoặc request không thể thực thi trả `ERROR`.

### 3.7. Session và authentication

- Session gắn với một socket connection sau khi `AUTHENTICATE` thành công.
- Server lưu `authenticatedUserId` và role trong session phía server.
- Mọi thao tác cần danh tính phải lấy user ID từ session này.
- Chưa xác thực thì chỉ được gọi `AUTHENTICATE` hoặc `DISCONNECT`.
- Role/ownership phải được Backend kiểm tra; Network không tự suy luận quyền từ payload Client.
- Không ghi password, token hoặc credential vào log.
- Với phạm vi demo qua TCP thường, credential không được xem là bảo vệ an toàn trên mạng công cộng; không dùng triển khai này cho production nếu chưa bổ sung TLS và hardening phù hợp.

### 3.8. Cấu trúc package đề xuất

```text
src/main/java/com/auction/
├── service/
│   ├── AuctionService.java
│   ├── dto/
│   ├── event/
│   └── scheduler/
└── network/
    ├── AuctionServer.java
    ├── AuctionClient.java
    ├── ClientHandler.java
    ├── ClientSession.java
    ├── AuctionMessage.java
    ├── MessageType.java
    ├── MessageCodec.java
    └── ConnectionWriter.java
```

Scheduler thuộc Backend/service vì nó điều phối lifecycle nghiệp vụ. Network/Server chỉ khởi động và dừng Scheduler theo vòng đời ứng dụng; không nhúng logic đóng/mở auction vào `ClientHandler`.

---

## 4. Phân chia trách nhiệm

### Backend

- Implement `AuctionService` và DTO/event contract ở mục 2.
- Kết nối `AuctionDAO`, `BidDAO` và các DAO liên quan.
- Xử lý validation, concurrency, persistence, lifecycle, winner determination.
- Đảm bảo bid database commit trước state update và event notification.
- Implement Scheduler hoặc service scheduler theo mục 2.5.
- Viết unit test và integration test cho Service/DAO.

### Network

- Implement TCP server/client, session và connection lifecycle.
- Implement `AuctionMessage`, `MessageType`, `MessageCodec` theo protocol mục 3.
- Route request tới `AuctionService`; không tự xử lý business logic.
- Quản lý subscription và chuyển Service events thành broadcast.
- Đảm bảo ghi message theo từng connection không bị interleave.
- Xử lý disconnect, malformed message, oversized message và lỗi kết nối.
- Viết JUnit test trong Maven test source tree.

### UI

- Giao tiếp qua `AuctionClient` API.
- Không truy cập DAO hoặc domain persistence trực tiếp.
- Hiển thị `BID_RESULT` cho request hiện tại và `BID_UPDATE` cho realtime view.
- Không tự quyết định bid hợp lệ; hiển thị kết quả do Server trả về.

### Integration

- Quản lý integration branch và review PR.
- Giữ wire protocol/API contract nhất quán.
- Chạy toàn bộ `mvn clean verify` trước khi merge.
- Kiểm thử end-to-end với ít nhất hai client cùng theo dõi và đặt giá trong một auction.

---

## 5. Test và tiêu chí nghiệm thu

### 5.1. Backend tests

- `OPEN` không nhận bid; `RUNNING` mới nhận bid.
- Kiểm tra start/end boundary bằng `Clock` có thể kiểm soát.
- Seller không được bid vào auction của mình.
- Kiểm tra minimum increment: giá thấp hơn, bằng ngưỡng và vượt ngưỡng; kiểm tra overflow.
- Bid persist thất bại thì Auction memory không đổi và không có Observer event.
- Concurrent bids cùng auction phải được xử lý tuần tự; kết quả trả về, DB history, memory history và event order phải nhất quán.
- Khôi phục auction và bid history từ DB không phát event bid giả.
- Đóng auction có bid phải xác định đúng winner; không có bid thì winner là `null`.
- Scheduler gọi lặp không gây transition/event trùng.

### 5.2. Network tests

- Encode/decode JSON round-trip cho mọi message type.
- Từ chối JSON sai, thiếu field, version không hỗ trợ và message vượt 64 KiB; kiểm thử xác nhận giới hạn được áp dụng trong lúc đọc, không phải sau khi buffer cả dòng.
- Request/response giữ đúng `requestId`.
- Client chưa xác thực không được đặt giá hoặc subscribe.
- Client không thể giả mạo bidder ID/role qua payload.
- Nhiều client kết nối đồng thời; một client disconnect không làm server dừng.
- Chỉ client đang subscribe auction mới nhận event của auction đó.
- Broadcast không bị trộn dòng khi nhiều event đến gần nhau.
- Database failure hoặc bid rejected không tạo `BID_UPDATE`.
- Client disconnect phải được unsubscribe và giải phóng resource.

### 5.3. Acceptance criteria tích hợp

Chỉ xem Backend–Network integration hoàn thành khi:

1. Client đăng nhập và nhận session hợp lệ.
2. Client lấy được auction state và subscribe auction.
3. Client gửi `PLACE_BID`; Server gọi Service, không tự tính giá.
4. Bid hợp lệ được lưu vào SQLite, sau đó cập nhật state và broadcast.
5. Bid không hợp lệ hoặc DB lỗi không làm thay đổi current price và không broadcast.
6. Hai client đặt giá đồng thời không gây lost update hoặc sai thứ tự history/event.
7. Auction tự start/close theo thời gian và thông báo winner chính xác.
8. `mvn clean verify` chạy thành công; JUnit tests được Maven tự động phát hiện.

---

## 6. Git workflow và quy tắc tích hợp

1. Trước khi tạo branch, fetch và cập nhật từ `integration/auction-persistence` mới nhất.
2. Mỗi phần việc tiếp tục phát triển trong feature branch riêng.
3. Branch Socket prototype cũ không được merge nguyên trạng. Chỉ port phần code phù hợp sang branch mới dựa trên integration mới nhất.
4. Không commit file `.class`, file build `target/`, file ZIP demo hoặc IDE-specific generated files vào source branch.
5. Test đặt trong `src/test/java/...`; không dùng file test nằm ở repository root hoặc chỉ có `main()` thay cho JUnit.
6. Không push trực tiếp vào `main`, `dev` hoặc integration branch.
7. Mỗi PR phải nêu: mục đích, file thay đổi, test đã chạy, kết quả `mvn clean verify`, và ảnh hưởng tới API/protocol.
8. Chỉ merge khi code review xong, test pass và không làm vỡ contract này.

---

## 7. Các điều không được làm

- Không dùng Java Object Serialization cho giao tiếp Client–Server.
- Không duy trì song song protocol `readUTF/writeUTF` và Object Serialization.
- Không để Server giữ một `currentPrice`/`highestBidder` độc lập với Backend.
- Không cho Network gọi DAO trực tiếp.
- Không nhận bidder identity từ payload để quyết định quyền đặt giá.
- Không broadcast trước database commit.
- Không thực hiện socket I/O trong khi giữ lock nghiệp vụ của auction.
- Không serialize trực tiếp domain entities qua Socket.
- Không merge nguyên Socket prototype branch vào integration.

---

**Kết luận:** Backend chịu trách nhiệm về nghiệp vụ và dữ liệu; Network chịu trách nhiệm về giao tiếp và kết nối; UI chỉ gọi API Client. Mọi bid phải đi qua `AuctionService`, được persist thành công rồi mới phát realtime event. Đây là contract chung để các module phát triển song song và tích hợp nhất quán.
