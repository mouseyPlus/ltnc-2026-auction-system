package com.auction.network;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;


/**
 * Bộ test này dùng JUnit 5 kết hợp một FakeAuctionServiceGateway
 * chạy ngay trong bộ nhớ (không cần thêm thư viện mock ngoài pom.xml)
 * để kiểm tra xuyên suốt 5 kịch bản thực tế giữa AuctionClient, AuctionServer, ClientHandler và MessageCodec:

 * 1. Chặn mọi lệnh nghiệp vụ khi chưa đăng nhập (ERR_UNAUTHENTICATED).

 * 2. Luồng chuẩn: AUTHENTICATE → CREATE_AUCTION → GET_AUCTION → JOIN_AUCTION.

 * 3. Đặt giá (PLACE_BID), từ chối giá dưới bước giá tối thiểu (MINIMUM_INCREMENT_NOT_MET),
 * và chỉ broadcast BID_UPDATE cho những client đã JOIN_AUCTION.

 * 4. Rời phòng (LEAVE_AUCTION) và broadcast kết thúc phiên (AUCTION_CLOSED).

 * 5. Từ chối sai phiên bản giao thức (UNSUPPORTED_VERSION)
 * và ngắt kết nối ngay khi gói tin vượt quá 64 KiB (65.536 bytes).


    * Gateway giả lập trong bộ nhớ bám đúng [CONTRACT v1.0] để test tầng Network độc lập.
    */

@Timeout(value = 10, unit = TimeUnit.SECONDS)
class AuctionNetworkTest {
  private FakeAuctionServiceGateway gateway;
  private AuctionServer server;
  private final List<AuctionClient> openedClients = new ArrayList<>();

  @BeforeEach
  void setUp() throws IOException {
    gateway = new FakeAuctionServiceGateway();
    server = new AuctionServer(0, gateway);
    server.start();
    assertTrue(server.isRunning());
    assertTrue(server.getLocalPort() > 0);
  }

  @AfterEach
  void tearDown() {
    for (AuctionClient client : openedClients) {
      client.close();
    }
    openedClients.clear();

    if (server != null) {
      server.stop();
    }
  }

  private AuctionClient newClient(BlockingQueue<AuctionMessage> inbox) throws IOException {
    AuctionClient client = new AuctionClient();
    openedClients.add(client);
    client.connect("127.0.0.1", server.getLocalPort(), inbox::offer);
    return client;
  }

  /**
   * Kiểm tra bảo mật cơ bản: client chưa đăng nhập mà gửi yêu cầu nghiệp vụ (GET_AUCTION)
   * thì phải nhận lại gói tin ERROR với mã lỗi ERR_UNAUTHENTICATED.
   */
  @Test
  void unauthClientsReceivesUnauthError() throws Exception {
    BlockingQueue<AuctionMessage> inbox = new LinkedBlockingQueue<>();
    AuctionClient client = newClient(inbox);

    String requestId = client.nextRequestId();
    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.getAuction(requestId, 100L), 3, TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(requestId, response.getRequestId());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED, response.getPayload().get("code").getAsString());
  }

  /**
   * Kiểm tra luồng nghiệp vụ đầy đủ của một người dùng:
   * đăng nhập sai mật khẩu -> đăng nhập thành công -> tạo phiên đấu giá -> xem thông tin phiên -> tham gia phòng.
   */
  @Test
  void authCreateGetJoinAuction() throws Exception {
    BlockingQueue<AuctionMessage> inbox = new LinkedBlockingQueue<>();
    AuctionClient seller = newClient(inbox);

    // 1. Đăng nhập thất bại khi sai mật khẩu
    String badAuthRequest = seller.nextRequestId();
    AuctionMessage badAuthRespond = seller.sendAndAwait(
        AuctionMessage.authenticate(badAuthRequest, "Khanh", "helloworld"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUTH_RESULT, badAuthRespond.getType());
    assertFalse(badAuthRespond.getPayload().get("authenticated").getAsBoolean());

    // 2. Đăng nhập thành công
    String authRequest = seller.nextRequestId();
    AuctionMessage authRespond = seller.sendAndAwait(
        AuctionMessage.authenticate(authRequest, "Kiet", "123456"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUTH_RESULT, authRespond.getType());
    assertEquals(authRequest, authRespond.getRequestId());
    assertTrue(authRespond.getPayload().get("authenticated").getAsBoolean());
    assertEquals(1L, authRespond.getPayload().get("userId").getAsLong());

    // 3. Tạo phiên đấu giá
    String createRequest = seller.nextRequestId();
    AuctionMessage createRespond = seller.sendAndAwait(
        AuctionMessage.createAuction(
            createRequest,
            501L,
            100_000L,
            "2026-11-29T00:00:00Z",
            "2026-11-30T00:00:00Z"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_CREATED, createRespond.getType());
    assertEquals(100_000L, createRespond.getPayload().get("startingPrice").getAsLong());
    assertEquals("OPEN", createRespond.getPayload().get("status").getAsString());

    long auctionId = createRespond.getPayload().get("auctionId").getAsLong();

    // 4. Lấy thông tin phiên đấu giá
    String getRequest = seller.nextRequestId();
    AuctionMessage getRespond = seller.sendAndAwait(
        AuctionMessage.getAuction(getRequest, auctionId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_STATE, getRespond.getType());
    assertEquals(auctionId, getRespond.getPayload().get("auctionId").getAsLong());

    // 5. Tham gia theo dõi phiên đấu giá
    String joinRequest = seller.nextRequestId();
    AuctionMessage joinRespond = seller.sendAndAwait(
        AuctionMessage.joinAuction(joinRequest, auctionId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.JOIN_RESULT, joinRespond.getType());
    assertTrue(joinRespond.getPayload().get("joined").getAsBoolean());
    assertEquals(auctionId, joinRespond.getPayload().get("auctionId").getAsLong());
    assertTrue(joinRespond.getPayload().get("auction").isJsonObject());
  }

  /**
   * Kiểm tra cơ chế đặt giá và phát tin real-time (broadcast):
   * - Khi đặt giá hợp lệ, chỉ các client đã JOIN phòng (Kiet, Hung) nhận được BID_UPDATE,
   * còn Khanh, Yen, va Toan không nhận.
   * - Khi đặt giá thấp hơn mức bước giá tối thiểu, server từ chối và trả đúng mã lỗi.
   */
  @Test
  void placeBidBroadcastAndRejectLowBid() throws Exception {
    BlockingQueue<AuctionMessage> kietInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> mouseyInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> khanhInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> yenInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> toanInbox = new LinkedBlockingQueue<>();

    AuctionClient kiet = newClient(kietInbox);
    AuctionClient hung = newClient(mouseyInbox);
    AuctionClient khanh = newClient(khanhInbox);
    AuctionClient yen = newClient(yenInbox);
    AuctionClient toan = newClient(toanInbox);

    // Đăng nhập cả 5 client
    kiet.sendAndAwait(
        AuctionMessage.authenticate(kiet.nextRequestId(), "Kiet", "123456"),
        3,
        TimeUnit.SECONDS
    );
    hung.sendAndAwait(
        AuctionMessage.authenticate(hung.nextRequestId(), "Hung", "123456"),
        3,
        TimeUnit.SECONDS
    );
    khanh.sendAndAwait(
        AuctionMessage.authenticate(khanh.nextRequestId(), "Khanh", "123457"),
        3,
        TimeUnit.SECONDS
    );
    yen.sendAndAwait(
        AuctionMessage.authenticate(yen.nextRequestId(), "Yen", "123457"),
        3,
        TimeUnit.SECONDS
    );
    toan.sendAndAwait(
        AuctionMessage.authenticate(toan.nextRequestId(), "Toan", "123457"),
        3,
        TimeUnit.SECONDS
    );

    // Kiet tạo phiên đấu giá giá khởi điểm 100.000, bước giá 10.000
    AuctionMessage created = kiet.sendAndAwait(
        AuctionMessage.createAuction(
            kiet.nextRequestId(),
            700L,
            100_000L,
            "2026-11-28T00:00:00Z",
            "2026-11-29T00:00:00Z"),
        3,
        TimeUnit.SECONDS);

    long auctionId = created.getPayload().get("auctionId").getAsLong();

    // Kiet và Hung JOIN phong, Khanh, Yen, va Toan KHÔNG join
    kiet.sendAndAwait(AuctionMessage.joinAuction(
        kiet.nextRequestId(), auctionId), 3, TimeUnit.SECONDS);
    hung.sendAndAwait(AuctionMessage.joinAuction(
        hung.nextRequestId(), auctionId), 3, TimeUnit.SECONDS);

    kietInbox.clear();
    mouseyInbox.clear();
    khanhInbox.clear();
    yenInbox.clear();
    toanInbox.clear();

    // Kiet đặt giá hợp lệ 120.000
    String bidRequest = kiet.nextRequestId();
    AuctionMessage bidRespond = kiet.sendAndAwait(
        AuctionMessage.placeBid(bidRequest, auctionId, 120_000L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, bidRespond.getType());
    assertTrue(bidRespond.getPayload().get("accepted").getAsBoolean());
    assertEquals(120_000L, bidRespond.getPayload().get("currentHighestBid").getAsLong());

    // Cả Kiet va Hung phải nhận được server-push event BID_UPDATE
    AuctionMessage kietEvent = awaitEvent(kietInbox, MessageType.BID_UPDATE);
    AuctionMessage hungEvent = awaitEvent(mouseyInbox, MessageType.BID_UPDATE);

    assertNull(kietEvent.getRequestId());
    assertEquals(120_000L, kietEvent.getPayload().get("amount").getAsLong());
    assertEquals(120_000L, hungEvent.getPayload().get("amount").getAsLong());
    // Khanh, Yen, va Toan chưa JOIN nên không nhận được BID_UPDATE
    assertNull(khanhInbox.poll(200, TimeUnit.MILLISECONDS));
    assertNull(yenInbox.poll(200, TimeUnit.MILLISECONDS));
    assertNull(toanInbox.poll(200, TimeUnit.MILLISECONDS));

    // Hung đặt giá 125.000 (< 120.000 + 10.000) -> bị từ chối
    AuctionMessage lowBidRespond = hung.sendAndAwait(
        AuctionMessage.placeBid(hung.nextRequestId(), auctionId, 125_000L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, lowBidRespond.getType());
    assertFalse(lowBidRespond.getPayload().get("accepted").getAsBoolean());
    assertEquals(
        AuctionMessage.ERR_MINIMUM_INCREMENT_NOT_MET,
        lowBidRespond.getPayload().get("reasonCode").getAsString());
  }

  /**
   * Kiểm tra chức năng rời phòng (LEAVE_AUCTION): sau khi Hung rời phòng,
   * khi phiên đấu giá kết thúc thì chỉ còn Kiet ở lại nhận được sự kiện AUCTION_CLOSED.
   */
  @Test
  void leaveAuctionCloseBroadcast() throws Exception {
    BlockingQueue<AuctionMessage> kietInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> mouseyInbox = new LinkedBlockingQueue<>();

    // Kiet + Hung authenticate. Sau do, Kiet tao auction moi de ca hai cung join

    AuctionClient kiet = newClient(kietInbox);
    AuctionClient hung = newClient(mouseyInbox);

    kiet.sendAndAwait(
        AuctionMessage.authenticate(kiet.nextRequestId(), "Kiet", "123456"),
        3,
        TimeUnit.SECONDS
    );
    hung.sendAndAwait(
        AuctionMessage.authenticate(hung.nextRequestId(), "Hung", "123456"),
        3,
        TimeUnit.SECONDS
    );

    AuctionMessage created = kiet.sendAndAwait(
        AuctionMessage.createAuction(
            kiet.nextRequestId(),
            800L,
            50_000L,
            "2026-12-01T00:00:00Z",
            "2026-12-02T00:00:00Z"),
        3,
        TimeUnit.SECONDS);

    long auctionId = created.getPayload().get("auctionId").getAsLong();

    kiet.sendAndAwait(AuctionMessage.joinAuction(
        kiet.nextRequestId(), auctionId), 3, TimeUnit.SECONDS);
    hung.sendAndAwait(AuctionMessage.joinAuction(
        hung.nextRequestId(), auctionId), 3, TimeUnit.SECONDS);

    // Hung rời phòng
    AuctionMessage leaveRespond = hung.sendAndAwait(
        AuctionMessage.leaveAuction(hung.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.LEAVE_RESULT, leaveRespond.getType());
    assertTrue(leaveRespond.getPayload().get("left").getAsBoolean());

    kietInbox.clear();
    mouseyInbox.clear();

    // Gateway phát sự kiện đóng phiên
    gateway.fireAuctionClosed(auctionId);

    // Kiet vẫn trong phòng nên nhận AUCTION_CLOSED; Hung đã rời nên không nhận
    AuctionMessage closed = awaitEvent(kietInbox, MessageType.AUCTION_CLOSED);

    assertEquals(auctionId, closed.getPayload().get("auctionId").getAsLong());
    assertNull(mouseyInbox.poll(200, TimeUnit.MILLISECONDS));
  }

  /**
   * Kiểm tra khả năng phòng vệ giao thức ở tầng socket thô:
   * 1. Từ chối gói tin sai phiên bản giao thức (trả UNSUPPORTED_VERSION).
   * 2. Từ chối gói tin vượt quá giới hạn 64 KiB (trả INVALID_REQUEST và chủ động ngắt kết nối).
   */
  @Test
  void rejectUnsupportedVersionAndOversizedMessage() throws Exception {
    MessageCodec codec = new MessageCodec();

    // 1. Kiểm tra sai version -> trả lỗi UNSUPPORTED_VERSION
    try (Socket rawSocket = new Socket("127.0.0.1", server.getLocalPort())) {
      rawSocket.setSoTimeout(3000);
      OutputStream out = rawSocket.getOutputStream();
      InputStream in = rawSocket.getInputStream();

      String badVersion
          = "{\"version\":99,\"type\":\"AUTHENTICATE\",\"requestId\":\"req-v\",\"payload\":{}}\n";
      out.write(badVersion.getBytes(StandardCharsets.UTF_8));
      out.flush();

      AuctionMessage err = codec.readMessage(in);

      assertNotNull(err);
      assertEquals(MessageType.ERROR, err.getType());
      assertEquals(
          AuctionMessage.ERR_UNSUPPORTED_VERSION,
          err.getPayload().get("code").getAsString());
    }

    // 2. Kiểm tra gói tin vượt quá 64 KiB -> trả lỗi INVALID_REQUEST và đóng kết nối ngay
    try (Socket rawSocket = new Socket("127.0.0.1", server.getLocalPort())) {
      rawSocket.setSoTimeout(3000);
      OutputStream out = rawSocket.getOutputStream();
      InputStream in = rawSocket.getInputStream();

      byte[] oversized = new byte[MessageCodec.MAX_MESSAGE_BYTES + 128];
      Arrays.fill(oversized, (byte) 'a');

      try {
        out.write(oversized);
        out.flush();
      } catch (Exception _) {
        // Server có thể đóng socket ngay khi vượt ngưỡng 65.536 bytes
      }

      AuctionMessage err = codec.readMessage(in);

      assertNotNull(err);
      assertEquals(MessageType.ERROR, err.getType());
      assertEquals(
          AuctionMessage.ERR_INVALID_REQUEST,
          err.getPayload().get("code").getAsString());
      // Lần đọc tiếp theo phải trả về null (EOF) vì server đã ngắt kết nối
      assertNull(codec.readMessage(in));
    }
  }

  /**
   * Hàm tiện ích chờ lấy một sự kiện có loại {@code expectedType} từ hàng đợi {@code inbox}
   * trong tối đa 3 giây; nếu quá hạn mà không nhận được thì đánh trượt bài test.
   */
  private AuctionMessage awaitEvent(BlockingQueue<AuctionMessage> inbox, MessageType expectedType)
    throws InterruptedException {

    long deadline = System.currentTimeMillis() + 3000L;
    while (System.currentTimeMillis() < deadline) {
      AuctionMessage msg = inbox.poll(200, TimeUnit.MILLISECONDS);

      if (msg != null && msg.getType() == expectedType) {
        return msg;
      }
    }

    fail("Timed out for waiting for event: " + expectedType);
    return null;
  }


  /**
   * Gateway giả lập trong bộ nhớ (In-Memory) mô phỏng tầng Service theo đúng [CONTRACT] v1.0.
   * Giúp kiểm thử tầng Network hoạt động độc lập mà không cần kết nối Database thật.
   */
  public static final class FakeAuctionServiceGateway implements AuctionServiceGateway {
    private static final long MIN_INCREMENT = 10_000L;

    private final AtomicLong auctionSeq = new AtomicLong(1000L);
    private final AtomicLong bidSeq = new AtomicLong(500L);
    private final Map<Long, FakeAuctionSnapshot> auctions = new ConcurrentHashMap<>();
    private final List<AuctionEventListener> listeners = new CopyOnWriteArrayList<>();

    private final Map<Long, String> users = Map.of(
        1L, "Kiet",
        2L, "Hung",
        3L, "Khanh",
        4L, "Toan",
        5L, "Yen"
    );

    /**
     * Giả lập xác thực người dùng với 5 tài khoản mẫu (kiet, hung, khanh, yen, toan)
     * dùng chung mật khẩu "123456"; trả về thất bại nếu sai tên hoặc mật khẩu.
     */
    @Override
    public AuthResult authenticate(String username, String password) {
      if (!"123456".equals(password)) {
        return AuthResult.failure(
            "INVALID_CREDENTIALS",
            "Invalid username or password!");
      }

      return switch (username) {
        case "Kiet" -> AuthResult.success(1L, "BIDDER", "kiettt2two");
        case "Hung" -> AuthResult.success(2L, "BIDDER", "mouseyPlus");
        case "Khanh" -> AuthResult.success(3L, "BIDDER", "novaprospekt1d");
        case "Toan" -> AuthResult.success(4L, "BIDDER", "ToanToan");
        case "Yen" -> AuthResult.success(5L, "BIDDER", "LieuNhuYennn");
        default -> AuthResult.failure("INVALID_CREDENTIALS", "Unknown User");
      };
    }

    /**
     * Tạo một phiên đấu giá mới với mã ID tự tăng, lưu vào Map trong bộ nhớ
     * và trả về bản chụp trạng thái ban đầu (AuctionSnapshot) của phiên đó.
     */
    @Override
    public AuctionSnapshot createAuction(
        long sellerId, long itemId, long startingPrice, String startTimeUtc, String endTimeUtc) {

      long id = auctionSeq.incrementAndGet();
      FakeAuctionSnapshot newAuction = new FakeAuctionSnapshot(
          id, itemId, sellerId, startingPrice, startTimeUtc, endTimeUtc);
      auctions.put(id, newAuction);

      return newAuction.toSnapshot();
    }

    /**
     * Tra cứu thông tin hiện tại của một phiên đấu giá theo {@code auctionId};
     * ném ServiceException với mã ERR_NOT_FOUND nếu phiên không tồn tại.
     */
    @Override
    public AuctionSnapshot getAuction(long auctionId) throws ServiceException {
      FakeAuctionSnapshot newAuction = auctions.get(auctionId);

      if (newAuction == null) {
        throw new ServiceException(
            AuctionMessage.ERR_NOT_FOUND,
            "Auction not found: " + auctionId);
      }

      return newAuction.toSnapshot();
    }

    /**
     * Xử lý đặt giá đồng bộ (synchronized): kiểm tra điều kiện giá tối thiểu (giá khởi điểm
     * hoặc giá cao nhất hiện tại + bước giá 10.000). Nếu hợp lệ thì cập nhật giá mới,
     * phát sự kiện BID_UPDATE tới các listener và trả về kết quả chấp nhận.
     */
    @Override
    public synchronized BidResult placeBid(long auctionId, long bidderId, long amount)
        throws ServiceException {
      FakeAuctionSnapshot newAuction = auctions.get(auctionId);

      if (newAuction == null) {
        throw new ServiceException(
            AuctionMessage.ERR_NOT_FOUND,
            "Auction not found: " + auctionId);
      }

      long requiredMin = (newAuction.highestBidderId == null)
          ? newAuction.startingPrice
          : newAuction.currentHighestBid + MIN_INCREMENT;

      if (amount < requiredMin) {
        return BidResult.rejected(
            auctionId,
            newAuction.currentHighestBid,
            newAuction.highestBidderId,
            newAuction.highestBidderName,
            AuctionMessage.ERR_MINIMUM_INCREMENT_NOT_MET,
            "Minimum required bid is " + requiredMin);
      }

      long newBidId = bidSeq.incrementAndGet();
      String bidderName = users.getOrDefault(bidderId, "User-" + bidderId);
      newAuction.currentHighestBid = amount;
      newAuction.highestBidderId = bidderId;
      newAuction.highestBidderName = bidderName;

      BidUpdateEvent event = new BidUpdateEvent(
          auctionId, newBidId, bidderId, bidderName, amount, Instant.now().toString());
      for (AuctionEventListener listener : listeners) {
        listener.onBidUpdate(event);
      }

      return BidResult.accepted(auctionId, newBidId, amount, bidderId, bidderName);
    }

    /**
     * Hàm hỗ trợ riêng cho test để chủ động kích hoạt trạng thái đóng phiên (CLOSED)
     * và phát sự kiện AUCTION_CLOSED tới toàn bộ listener đang lắng nghe.
     */
    void fireAuctionClosed(long auctionId) {
      FakeAuctionSnapshot newAuction = auctions.get(auctionId);

      if (newAuction == null) {
        return;
      }

      newAuction.status = "CLOSED";
      AuctionClosedEvent event = new AuctionClosedEvent(
          auctionId,
          newAuction.highestBidderId,
          newAuction.highestBidderName,
          newAuction.currentHighestBid,
          Instant.now().toString());
      for (AuctionEventListener listener : listeners) {
        listener.onAuctionClosed(event);
      }
    }

    /**
     * Đăng ký một listener (thường là AuctionServer) để nhận thông báo khi có sự kiện đấu giá.
     */
    @Override
    public void addEventListener(AuctionEventListener listener) {
      listeners.add(listener);
    }

    /**
     * Hủy đăng ký một listener (từ AuctionServer) khỏi danh sách nhận sự kiện đấu giá.
     */
    @Override
    public void removeEventListener(AuctionEventListener listener) {
      listeners.remove(listener);
    }

    /**
     * Đối tượng dữ liệu nội bộ lưu trạng thái tạm thời của một phiên đấu giá trong bộ nhớ
     * (giá hiện tại, người trả giá cao nhất, trạng thái OPEN/CLOSED...).
     */
    private static final class FakeAuctionSnapshot {
      final long auctionId;
      final long itemId;
      //    final String itemName;
      final long sellerId;
      final long startingPrice;
      final String startTimeUtc;
      final String endTimeUtc;
      long currentHighestBid;
      Long highestBidderId;
      String highestBidderName;
      //    long minimumIncrement;
      String status = "OPEN";

      /**
       * Khởi tạo phiên đấu giá giả lập với giá hiện tại ban đầu bằng đúng giá khởi điểm.
       */
      FakeAuctionSnapshot(
          long auctionId,
          long itemId,
          long sellerId,
          long startingPrice,
          String startTimeUtc,
          String endTimeUtc) {
        this.auctionId = auctionId;
        this.itemId = itemId;
        this.sellerId = sellerId;
        this.startingPrice = startingPrice; // look
        this.currentHighestBid = startingPrice; // they are the same lol
        this.startTimeUtc = startTimeUtc;
        this.endTimeUtc = endTimeUtc;
      }

      /**
       * Chuyển đổi dữ liệu nội bộ của FakeAuction thành đối tượng AuctionSnapshot bất biến
       * để trả về qua giao diện AuctionServiceGateway.
       */
      AuctionSnapshot toSnapshot() {
        return new AuctionSnapshot(
            auctionId,
            itemId,
            "Item #" + itemId,
            sellerId,
            startingPrice,
            currentHighestBid,
            highestBidderId,
            highestBidderName,
            MIN_INCREMENT,
            status,
            startTimeUtc,
            endTimeUtc);
      }
    }
  }
}