package com.auction.network;

import com.auction.ui.service.SocketAuctionService;
import com.google.gson.JsonObject;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.service.PasswordHasher;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Kiểm thử tầng Network (AuctionServer, ClientHandler, AuctionClient) với Fake Gateway. */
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

  /** Kiểm tra bảo mật cơ bản: client chưa đăng nhập gửi GET_AUCTION phải bị từ chối. */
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
   * Kiểm tra luồng đăng ký tài khoản mới cho khách:
   * <p>1. Khách chưa đăng nhập gọi REGISTER thành công.</p>
   * <p>2. Sau REGISTER session vẫn chưa xác thực (gọi GET_AUCTION bị từ chối).</p>
   * <p>3. Đăng nhập lại bằng tài khoản vừa tạo thành công với quyền BIDDER.</p>
   */
  @Test
  void registerAndAuthenticateNewUser() throws Exception {
    BlockingQueue<AuctionMessage> inbox = new LinkedBlockingQueue<>();
    AuctionClient client = newClient(inbox);

    // 1. Khách đăng ký tài khoản mới
    String regRequestId = client.nextRequestId();
    AuctionMessage registerResp = client.sendAndAwait(
        AuctionMessage.register(
            regRequestId, "Bao", "0909123456", "minh@auction.local", "secret123"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.REGISTER_RESULT, registerResp.getType());
    assertEquals(regRequestId, registerResp.getRequestId());
    assertTrue(registerResp.getPayload().get("registered").getAsBoolean());

    long newUserId = registerResp.getPayload().get("userId").getAsLong();
    assertTrue(newUserId > 0);

    // 2. Sau khi đăng ký, phiên hiện tại vẫn chưa đăng nhập
    AuctionMessage unauthRespond = client.sendAndAwait(
        AuctionMessage.getAuction(client.nextRequestId(), 100L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, unauthRespond.getType());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        unauthRespond.getPayload().get("code").getAsString());

    // 3. Đăng nhập bằng tài khoản vừa đăng ký phải thành công với quyền BIDDER
    String authRequestId = client.nextRequestId();
    AuctionMessage authRespond = client.sendAndAwait(
        AuctionMessage.authenticate(authRequestId, "Bao", "secret123"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUTH_RESULT, authRespond.getType());
    assertEquals(authRequestId, authRespond.getRequestId());
    assertTrue(authRespond.getPayload().get("authenticated").getAsBoolean());
    assertEquals(newUserId, authRespond.getPayload().get("userId").getAsLong());
    assertEquals("BIDDER", authRespond.getPayload().get("role").getAsString());
  }

  /**
   * Kiểm tra từ chối đăng ký khi dữ liệu rỗng (ClientHandler trả ERROR)
   * và khi trùng username, số điện thoại hoặc email (Gateway trả REGISTER_RESULT thất bại).
   */
  @Test
  void registerRejectsBlankAndDuplicateFields() throws Exception {
    BlockingQueue<AuctionMessage> inbox = new LinkedBlockingQueue<>();
    AuctionClient client = newClient(inbox);

    // 1. Trường rỗng -> ClientHandler.requireNonBlankString trả ERROR (INVALID_REQUEST)
    String blankRequestId = client.nextRequestId();
    AuctionMessage blankRespond = client.sendAndAwait(
        AuctionMessage.register(
            blankRequestId,
            "   ",
            "0901112222",
            "blank@test.com",
            "123456"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, blankRespond.getType());
    assertEquals(blankRequestId, blankRespond.getRequestId());
    assertEquals(
        AuctionMessage.ERR_INVALID_REQUEST,
        blankRespond.getPayload().get("code").getAsString());

    // 2. Đăng ký hợp lệ lần đầu
    AuctionMessage firstResp = client.sendAndAwait(
        AuctionMessage.register(
            client.nextRequestId(), "Lan", "0905556666", "lan@auction.local", "123456"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.REGISTER_RESULT, firstResp.getType());
    assertTrue(firstResp.getPayload().get("registered").getAsBoolean());

    // 3. Trùng username -> REGISTER_RESULT thất bại
    AuctionMessage dupUserResp = client.sendAndAwait(
        AuctionMessage.register(
            client.nextRequestId(), "Lan", "0907778888", "lan2@auction.local", "123456"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.REGISTER_RESULT, dupUserResp.getType());
    assertFalse(dupUserResp.getPayload().get("registered").getAsBoolean());
    assertEquals(
        AuctionMessage.ERR_INVALID_REQUEST,
        dupUserResp.getPayload().get("reasonCode").getAsString());

    // 4. Trùng số điện thoại -> REGISTER_RESULT thất bại
    AuctionMessage dupPhoneResp = client.sendAndAwait(
        AuctionMessage.register(
            client.nextRequestId(), "Lan2", "0905556666", "lan2@auction.local", "123456"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.REGISTER_RESULT, dupPhoneResp.getType());
    assertFalse(dupPhoneResp.getPayload().get("registered").getAsBoolean());
    assertEquals(
        AuctionMessage.ERR_INVALID_REQUEST,
        dupPhoneResp.getPayload().get("reasonCode").getAsString());

    // 5. Trùng email -> REGISTER_RESULT thất bại
    AuctionMessage dupEmailResp = client.sendAndAwait(
        AuctionMessage.register(
            client.nextRequestId(), "Lan3", "0909990000", "lan@auction.local", "123456"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.REGISTER_RESULT, dupEmailResp.getType());
    assertFalse(dupEmailResp.getPayload().get("registered").getAsBoolean());
    assertEquals(
        AuctionMessage.ERR_INVALID_REQUEST,
        dupEmailResp.getPayload().get("reasonCode").getAsString());
  }

  /** Kiểm tra luồng đăng nhập (verify hash), tạo phiên, xem trạng thái và tham gia phòng. */
  @Test
  void authCreateGetJoinAuction() throws Exception {
    BlockingQueue<AuctionMessage> inbox = new LinkedBlockingQueue<>();
    AuctionClient seller = newClient(inbox);

// 1. Đăng nhập thất bại khi sai mật khẩu (verify hash trả false)
    String badAuthRequest = seller.nextRequestId();
    AuctionMessage badAuthRespond = seller.sendAndAwait(
        AuctionMessage.authenticate(badAuthRequest, "Khanh", "helloworld"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUTH_RESULT, badAuthRespond.getType());
    assertFalse(badAuthRespond.getPayload().get("authenticated").getAsBoolean());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        badAuthRespond.getPayload().get("reasonCode").getAsString());

// 2. Đăng nhập thành công bằng tài khoản SELLER (Kiet)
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

  /** Kiểm tra phân quyền: tài khoản BIDDER không được phép tạo phiên đấu giá. */
  @Test
  void bidderCannotCreateAuction() throws Exception {
    BlockingQueue<AuctionMessage> inbox = new LinkedBlockingQueue<>();
    AuctionClient bidder = newClient(inbox);
    AuctionMessage authRespond = bidder.sendAndAwait(
        AuctionMessage.authenticate(bidder.nextRequestId(), "Hung", "123456"),
        3,
        TimeUnit.SECONDS
    );

    assertTrue(authRespond.getPayload().get("authenticated").getAsBoolean());

    AuctionMessage createRespond = bidder.sendAndAwait(
        AuctionMessage.createAuction(
            bidder.nextRequestId(),
            502L,
            100_000L,
            "2026-11-29T00:00:00Z",
            "2026-11-30T00:00:00Z"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, createRespond.getType());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN, createRespond.getPayload().get("code").getAsString());
  }
  /** Verifies that an unauthenticated client cannot create an item. */
  @Test
  void unauthenticatedClientCannotCreateItem() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.createItem(
            client.nextRequestId(),
            "Unauthenticated Vase",
            "Ming era porcelain",
            "Art",
            "Hanoi",
            null),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        response.getPayload().get("code").getAsString());
  }

  /** Verifies that a user with only BIDDER role is forbidden from creating items. */
  @Test
  void bidderCannotCreateItem() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionMessage authRes = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Hung", "123456"),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUTH_RESULT, authRes.getType());
    assertTrue(authRes.getPayload().get("authenticated").getAsBoolean());

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.createItem(
            client.nextRequestId(),
            "Gold Ring",
            "18K gold band",
            "Jewelry",
            "Da Nang",
            null),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN,
        response.getPayload().get("code").getAsString());
  }

  /** Verifies that an unsupported item category returns ERR_INVALID_REQUEST. */
  @Test
  void createItemRejectsUnsupportedCategory() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionMessage authRes = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Kiet", "123456"),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUTH_RESULT, authRes.getType());
    assertTrue(authRes.getPayload().get("authenticated").getAsBoolean());

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.createItem(
            client.nextRequestId(),
            "Gaming Laptop",
            "RTX 4090",
            "ELECTRONICS",
            "Ho Chi Minh City",
            null),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_INVALID_REQUEST,
        response.getPayload().get("code").getAsString());
  }

  /** Verifies that a seller can create an item and create an auction with its itemId. */
  @Test
  void sellerCanCreateItemAndCreateAuctionWithGeneratedItemId() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionMessage authRes = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Kiet", "123456"),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUTH_RESULT, authRes.getType());
    long sellerId = authRes.getPayload().get("userId").getAsLong();

    AuctionMessage itemResponse = client.sendAndAwait(
        AuctionMessage.createItem(
            client.nextRequestId(),
            "1967 Classic Mustang",
            "Brand: Ford | Condition: Restored",
            "Vehicle",
            "Hanoi",
            "uploads/mustang.jpg"),
        5,
        TimeUnit.SECONDS);

    assertEquals(
        MessageType.ITEM_CREATED,
        itemResponse.getType(),
        () -> "Server error payload: " + itemResponse.getPayload());
    JsonObject itemPayload = itemResponse.getPayload();
    long generatedItemId = itemPayload.get("itemId").getAsLong();
    assertTrue(generatedItemId > 0);
    assertEquals(sellerId, itemPayload.get("ownerId").getAsLong());
    assertEquals("1967 Classic Mustang", itemPayload.get("name").getAsString());
    assertEquals("VEHICLE", itemPayload.get("category").getAsString());
    assertEquals("Hanoi", itemPayload.get("location").getAsString());
    assertEquals("uploads/mustang.jpg", itemPayload.get("imagePath").getAsString());

    Instant start = Instant.now().plusSeconds(300);
    Instant end = start.plusSeconds(86400);
    AuctionMessage auctionResponse = client.sendAndAwait(
        AuctionMessage.createAuction(
            client.nextRequestId(),
            generatedItemId,
            500_000_000L,
            start.toString(),
            end.toString()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_CREATED, auctionResponse.getType());
    JsonObject auctionPayload = auctionResponse.getPayload();
    assertTrue(auctionPayload.get("auctionId").getAsLong() > 0);
    assertEquals(generatedItemId, auctionPayload.get("itemId").getAsLong());
    assertEquals(sellerId, auctionPayload.get("sellerId").getAsLong());
    assertEquals(500_000_000L, auctionPayload.get("startingPrice").getAsLong());
  }

  /** Verifies that a seller cannot create an auction for another user's item. */
  @Test
  void sellerCannotCreateAuctionForAnotherUsersItem() throws Exception {
    AuctionClient ownerClient = newClient(new LinkedBlockingQueue<>());
    ownerClient.sendAndAwait(
        AuctionMessage.authenticate(ownerClient.nextRequestId(), "Kiet", "123456"),
        5,
        TimeUnit.SECONDS);

    AuctionMessage itemResponse = ownerClient.sendAndAwait(
        AuctionMessage.createItem(
            ownerClient.nextRequestId(),
            "Emerald Necklace",
            "Material: Platinum",
            "Jewelry",
            "Hanoi",
            null),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.ITEM_CREATED, itemResponse.getType());
    long createdItemId = itemResponse.getPayload().get("itemId").getAsLong();

    AuctionClient otherSeller = newClient(new LinkedBlockingQueue<>());
    AuctionMessage authRes = otherSeller.sendAndAwait(
        AuctionMessage.authenticate(otherSeller.nextRequestId(), "Minh", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authRes.getPayload().get("authenticated").getAsBoolean());

    Instant start = Instant.now().plusSeconds(300);
    Instant end = start.plusSeconds(3600);
    AuctionMessage auctionResponse = otherSeller.sendAndAwait(
        AuctionMessage.createAuction(
            otherSeller.nextRequestId(),
            createdItemId,
            10_000_000L,
            start.toString(),
            end.toString()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, auctionResponse.getType());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN,
        auctionResponse.getPayload().get("code").getAsString());
  }

  /** Verifies end-to-end item and auction creation through SocketAuctionService. */
  @Test
  void socketAuctionServiceCreatesItemAndAuctionEndToEnd() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionMessage authRes = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Kiet", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authRes.getPayload().get("authenticated").getAsBoolean());

    AuctionServiceGateway.ItemSnapshot createdItem = SocketAuctionService.createItem(
        client,
        "Starry Study",
        "Artist: Van Gogh Studio | Signature: Signed",
        "Art",
        "Hue",
        "uploads/starry.jpg");

    assertTrue(createdItem.itemId() > 0);
    assertEquals("ART", createdItem.category());
    assertEquals("Starry Study", createdItem.name());

    Instant start = Instant.now().plusSeconds(600);
    Instant end = start.plusSeconds(7200);
    AuctionServiceGateway.AuctionSnapshot createdAuction = SocketAuctionService.createAuction(
        client,
        createdItem.itemId(),
        12_000_000L,
        start,
        end);

    assertTrue(createdAuction.auctionId() > 0);
    assertEquals(createdItem.itemId(), createdAuction.itemId());
    assertEquals(12_000_000L, createdAuction.startingPrice());
  }

  /** Kiểm tra đặt giá, broadcast cho đúng người tham gia phòng và từ chối giá thấp. */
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

    kiet.sendAndAwait(
        AuctionMessage.authenticate(kiet.nextRequestId(), "Kiet", "123456"),
        3,
        TimeUnit.SECONDS);
    hung.sendAndAwait(
        AuctionMessage.authenticate(hung.nextRequestId(), "Hung", "123456"),
        3,
        TimeUnit.SECONDS);
    khanh.sendAndAwait(
        AuctionMessage.authenticate(khanh.nextRequestId(), "Khanh", "123456"),
        3,
        TimeUnit.SECONDS);
    yen.sendAndAwait(
        AuctionMessage.authenticate(yen.nextRequestId(), "Yen", "123456"),
        3,
        TimeUnit.SECONDS);
    toan.sendAndAwait(
        AuctionMessage.authenticate(toan.nextRequestId(), "Toan", "123456"),
        3,
        TimeUnit.SECONDS);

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

    kiet.sendAndAwait(
        AuctionMessage.joinAuction(
            kiet.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);
    hung.sendAndAwait(
        AuctionMessage.joinAuction(
            hung.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);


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

    AuctionMessage kietEvent = awaitEvent(kietInbox, MessageType.BID_UPDATE);
    AuctionMessage hungEvent = awaitEvent(mouseyInbox, MessageType.BID_UPDATE);

    assertNotNull(kietEvent);
    assertNotNull(hungEvent);
    assertNull(kietEvent.getRequestId());
    assertEquals(120_000L, kietEvent.getPayload().get("amount").getAsLong());
    assertEquals(120_000L, hungEvent.getPayload().get("amount").getAsLong());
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

    AuctionClient kiet = newClient(kietInbox);
    AuctionClient hung = newClient(mouseyInbox);

    kiet.sendAndAwait(
        AuctionMessage.authenticate(kiet.nextRequestId(), "Kiet", "123456"),
        3,
        TimeUnit.SECONDS);
    hung.sendAndAwait(
        AuctionMessage.authenticate(hung.nextRequestId(), "Hung", "123456"),
        3,
        TimeUnit.SECONDS);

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

    // Kiet va Hung vao phong
    kiet.sendAndAwait(
        AuctionMessage.joinAuction(kiet.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);
    hung.sendAndAwait(
        AuctionMessage.joinAuction(hung.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    // Hung rời phòng
    AuctionMessage leaveRespond = hung.sendAndAwait(
        AuctionMessage.leaveAuction(hung.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.LEAVE_RESULT, leaveRespond.getType());
    assertTrue(leaveRespond.getPayload().get("left").getAsBoolean());

    kietInbox.clear();
    mouseyInbox.clear();

    gateway.fireAuctionClosed(auctionId);

    // Kiet vẫn trong phòng nên nhận AUCTION_CLOSED; Hung đã rời nên không nhận
    AuctionMessage closed = awaitEvent(kietInbox, MessageType.AUCTION_CLOSED);

    assertNotNull(closed);
    assertEquals(auctionId, closed.getPayload().get("auctionId").getAsLong());
    assertNull(mouseyInbox.poll(200, TimeUnit.MILLISECONDS));
  }

  /**
   * Kiểm tra khả năng phòng vệ giao thức ở tầng socket thô:
   * 1. Từ chối gói tin sai phiên bản giao thức (trả UNSUPPORTED_VERSION).
   */
  @Test
  void rejectUnsupportedVersionAndOversizedMessage() throws Exception {
    MessageCodec codec = new MessageCodec();

    // 1. Kiểm tra sai version -> trả lỗi UNSUPPORTED_VERSION
    try (Socket rawSocket = new Socket("127.0.0.1", server.getLocalPort())) {
      rawSocket.setSoTimeout(3000);
      OutputStream out = rawSocket.getOutputStream();
      InputStream in = rawSocket.getInputStream();

      // Lưu ý: nếu MessageCodec dùng tên field khác "version", đổi khớp lại tại dòng này
      String badVersion =
          "{\"version\":99," +
              "\"type\":\"GET_AUCTION\"," +
              "\"requestId\":\"req-bad-ver\"," +
              "\"payload\":{\"auctionId\":1}}\n"
          ;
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
      } catch (IOException _) {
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

  private AuctionMessage awaitEvent(BlockingQueue<AuctionMessage> inbox, MessageType expectedType)
      throws InterruptedException {
    long deadline = System.currentTimeMillis() + 3000L;
    while (System.currentTimeMillis() < deadline) {
      AuctionMessage msg = inbox.poll(200, TimeUnit.MILLISECONDS);
      if (msg != null && msg.getType() == expectedType) {
        return msg;
      }
    }

    return null;
  }

  /** Gateway giả lập kiểm thử tầng Network, dùng PasswordHasher băm/xác minh mật khẩu thật. */
  public static final class FakeAuctionServiceGateway implements AuctionServiceGateway {
    private static final long MIN_INCREMENT = 10_000L;

    // Khởi tạo sẵn tài khoản mẫu với mật khẩu đã băm PBKDF2 một lần duy nhất cho cả suite
    private final AtomicLong userSeq = new AtomicLong(10L);
    private final AtomicLong auctionSeq = new AtomicLong(1000L);
    private final AtomicLong bidSeq = new AtomicLong(500L);
    private final AtomicLong itemSeq = new AtomicLong(2000L);
    private final Map<Long, ItemSnapshot> items = new ConcurrentHashMap<>();
    private final Map<String, FakeAccount> accounts = new ConcurrentHashMap<>(Map.of(
        "Kiet", new FakeAccount(
            1L,
            "SELLER",
            "kiettt2two",
            PasswordHasher.hash("123456"),
            true),
        "Hung", new FakeAccount(
            2L,
            "BIDDER",
            "mouseyPlus",
            PasswordHasher.hash("123456"),
            true),
        "Khanh", new FakeAccount(
            3L,
            "BIDDER",
            "novaprospekt1d",
            PasswordHasher.hash("123456"),
            true),
        "Toan", new FakeAccount(
            4L,
            "BIDDER",
            "ToanToan",
            PasswordHasher.hash("123456"),
            true),
        "Yen", new FakeAccount(
            5L,
            "BIDDER",
            "LieuNhuYennn",
            PasswordHasher.hash("123456"),
            true),
        "Minh", new FakeAccount(
            6L,
            "SELLER",
            "minhSeller",
            PasswordHasher.hash("123456"),
            true)));

    private final Set<String> usedPhones = ConcurrentHashMap.newKeySet();
    private final Set<String> usedEmails = ConcurrentHashMap.newKeySet();
    private final Map<Long, FakeAuctionSnapshot> auctions = new ConcurrentHashMap<>();
    private final Map<Long, CopyOnWriteArrayList<AuctionEventListener>> listenersByAuction
        = new ConcurrentHashMap<>();

    @Override
    public synchronized RegisterResult register(
        String username, String phone, String email, String password) {
      if (username == null || username.isBlank()
          || phone == null || phone.isBlank()
          || email == null || email.isBlank()
          || password == null || password.isBlank()) {
        return RegisterResult.failure(
            AuctionMessage.ERR_INVALID_REQUEST, "Registration fields must not be empty");
      }

      String trimmedUser = username.trim();
      String trimmedPhone = phone.trim();
      String trimmedEmail = email.trim();

      if (accounts.containsKey(trimmedUser)
          || usedPhones.contains(trimmedPhone)
          || usedEmails.contains(trimmedEmail)) {
        return RegisterResult.failure(
            AuctionMessage.ERR_INVALID_REQUEST, "Username, email, or phone already exists");
      }

      long newUserId = userSeq.incrementAndGet();
      accounts.put(
          trimmedUser,
          new FakeAccount(
              newUserId, "BIDDER", trimmedUser, PasswordHasher.hash(password), true));
      usedPhones.add(trimmedPhone);
      usedEmails.add(trimmedEmail);

      return RegisterResult.success(newUserId);
    }
    /**
     */
    @Override
    public AuthResult authenticate(String username, String password) {
      // Xác minh mật khẩu bằng PasswordHasher.verify thay vì so sánh plaintext
      FakeAccount account = username == null ? null : accounts.get(username);
      if (account == null || !PasswordHasher.verify(password, account.passwordHash)) {
        return AuthResult.failure(AuctionMessage.ERR_UNAUTHENTICATED, "Invalid credentials");
      }
      if (!account.active) {
        return AuthResult.failure(AuctionMessage.ERR_FORBIDDEN, "Account is inactive");
      }
      return AuthResult.success(account.userId, account.role, account.displayName);
    }

    @Override
    public ItemSnapshot createItem(
        long ownerId,
        String name,
        String description,
        String category,
        String location,
        String imagePath)
        throws ServiceException {
      if (ownerId <= 0) {
        throw new ServiceException(
            AuctionMessage.ERR_INVALID_REQUEST, "ownerId must be positive");
      }
      if (name == null || name.isBlank()) {
        throw new ServiceException(
            AuctionMessage.ERR_INVALID_REQUEST, "Item name must not be blank");
      }
      if (category == null || category.isBlank()) {
        throw new ServiceException(
            AuctionMessage.ERR_INVALID_REQUEST, "Item category must not be blank");
      }

      String normalizedCategory = category.trim().toUpperCase(Locale.ROOT);
      if (!"ART".equals(normalizedCategory)
          && !"JEWELRY".equals(normalizedCategory)
          && !"VEHICLE".equals(normalizedCategory)) {
        throw new ServiceException(
            AuctionMessage.ERR_INVALID_REQUEST,
            "Unsupported item category: " + category);
      }

      long itemId = itemSeq.incrementAndGet();
      ItemSnapshot snapshot = new ItemSnapshot(
          itemId,
          ownerId,
          name.trim(),
          (description == null || description.isBlank()) ? null : description.trim(),
          normalizedCategory,
          (location == null || location.isBlank()) ? null : location.trim(),
          (imagePath == null || imagePath.isBlank()) ? null : imagePath.trim(),
          Instant.now().toString(),
          true);
      items.put(itemId, snapshot);
      return snapshot;
    }

    @Override
    public AuctionSnapshot createAuction(
        long sellerId, long itemId, long startingPrice, String startTimeUtc, String endTimeUtc)
        throws ServiceException {
      ItemSnapshot existingItem = items.get(itemId);
      if (existingItem != null && existingItem.ownerId() != sellerId) {
        throw new ServiceException(
            AuctionMessage.ERR_FORBIDDEN, "Seller does not own item: " + itemId);
      }

      long id = auctionSeq.incrementAndGet();
      FakeAuctionSnapshot newAuction = new FakeAuctionSnapshot(
          id, itemId, sellerId, startingPrice, startTimeUtc, endTimeUtc);
      auctions.put(id, newAuction);
      return newAuction.toSnapshot();
    }

    @Override
    public AuctionSnapshot getAuction(long auctionId) throws ServiceException {
      FakeAuctionSnapshot auction = auctions.get(auctionId);
      if (auction == null) {
        throw new ServiceException(
            AuctionMessage.ERR_NOT_FOUND, "Auction not found: " + auctionId);
      }
      return auction.toSnapshot();
    }

    @Override
    public synchronized BidResult placeBid(long auctionId, long bidderId, long amount)
        throws ServiceException {
      FakeAuctionSnapshot auction = auctions.get(auctionId);
      if (auction == null) {
        throw new ServiceException(
            AuctionMessage.ERR_NOT_FOUND, "Auction not found: " + auctionId);
      }

      long requiredMin = auction.currentPrice + MIN_INCREMENT;
      if (amount < requiredMin) {
        return BidResult.rejected(
            auctionId,
            amount,
            auction.currentPrice,
            AuctionMessage.ERR_MINIMUM_INCREMENT_NOT_MET);
      }

      long newBidId = bidSeq.incrementAndGet();
      auction.currentPrice = amount;
      auction.highestBidderId = bidderId;
      auction.highestBidId = newBidId;
      auction.bidCount++;

      BidUpdateEvent event = new BidUpdateEvent(
              auctionId,
              newBidId,
              bidderId,
              amount,
              auction.currentPrice,
              Instant.now().toString());
      for (AuctionEventListener listener : listenersFor(auctionId)) {
        listener.onBidUpdate(event);
      }

      return BidResult.accepted(auctionId, newBidId, amount, auction.currentPrice);
    }

    void fireAuctionClosed(long auctionId) {
      FakeAuctionSnapshot auction = auctions.get(auctionId);
      if (auction == null) {
        return;
      }

      auction.status = "FINISHED";
      AuctionClosedEvent event = new AuctionClosedEvent(
          auctionId,
          auction.status,
          auction.highestBidderId,
          auction.highestBidId,
          auction.currentPrice,
          Instant.now().toString());
      for (AuctionEventListener listener : listenersFor(auctionId)) {
        listener.onAuctionClosed(event);
      }
    }

    @Override
    public void addEventListener(long auctionId, AuctionEventListener listener) {
      if (listener != null) {
        listenersByAuction
            .computeIfAbsent(auctionId, id -> new CopyOnWriteArrayList<>())
            .addIfAbsent(listener);
      }
    }

    @Override
    public void removeEventListener(long auctionId, AuctionEventListener listener) {
      if (listener == null) {
        return;
      }
      List<AuctionEventListener> listeners = listenersByAuction.get(auctionId);
      if (listeners != null) {
        listeners.remove(listener);
        if (listeners.isEmpty()) {
          listenersByAuction.remove(auctionId, listeners);
        }
      }
    }

    private List<AuctionEventListener> listenersFor(long auctionId) {
      return listenersByAuction.getOrDefault(auctionId, new CopyOnWriteArrayList<>());
    }

    public List<AuctionListItem> listAuctions() throws ServiceException {
      return List.of();
    }

    /** Cấu trúc lưu thông tin tài khoản giả lập kèm passwordHash */
    private static class FakeAccount {
      private final long userId;
      private final String role;
      private final String displayName;
      private final String passwordHash;
      private final boolean active;

      public FakeAccount(
          long userId,
          String role,
          String displayName,
          String passwordHash,
          boolean active) {
        this.userId = userId;
        this.role = role;
        this.displayName = displayName;
        this.passwordHash = passwordHash;
        this.active = active;
      }

      // Getters
      public long getUserId() {
        return userId;
      }

      public String getRole() {
        return role;
      }

      public String getDisplayName() {
        return displayName;
      }

      public String getPasswordHash() {
        return passwordHash;
      }

      public boolean isActive() {
        return active;
      }
    }

    private static final class FakeAuctionSnapshot {
      final long auctionId;
      final long itemId;
      final long sellerId;
      final long startingPrice;
      final String startTimeUtc;
      final String endTimeUtc;
      long currentPrice;
      int bidCount;
      Long highestBidderId;
      Long highestBidId;
      String status = "OPEN";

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
        this.startingPrice = startingPrice;
        this.currentPrice = startingPrice;
        this.startTimeUtc = startTimeUtc;
        this.endTimeUtc = endTimeUtc;
      }

      AuctionSnapshot toSnapshot() {
        return new AuctionSnapshot(
            auctionId,
            itemId,
            sellerId,
            startingPrice,
            currentPrice,
            status,
            startTimeUtc,
            endTimeUtc,
            bidCount,
            highestBidderId);
      }
    }
  }
}