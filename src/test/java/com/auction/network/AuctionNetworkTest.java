package com.auction.network;

import com.auction.ui.model.AuctionSession;
import com.google.gson.JsonArray;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.auction.network.AuctionServiceGateway.UserProfile;
import com.auction.service.PasswordHasher;
import com.auction.ui.service.SocketAuctionService;
import com.google.gson.JsonObject;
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
  /** A winning bidder can retrieve their own contact profile for item-receipt confirmation. */
  @Test
  void auctionWinnerCanGetOwnProfileSeparatelyFromItemOwnerContact() throws Exception {
    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    AuctionMessage sellerAuth = seller.sendAndAwait(
        AuctionMessage.authenticate(seller.nextRequestId(), "Kiet", "123456"),
        5,
        TimeUnit.SECONDS);

    assertTrue(sellerAuth.getPayload().get("authenticated").getAsBoolean());

    String ownerName = "Nguyen Van Seller";
    String ownerEmail = "seller.kiet@example.com";
    String ownerPhone = "0901111111";

    AuctionMessage itemResponse = seller.sendAndAwait(
        AuctionMessage.createItem(
            seller.nextRequestId(),
            "Recipient Profile Test Item",
            "Item used to test winner contact details",
            "Art",
            "Hanoi",
            null,
            ownerName,
            ownerEmail,
            ownerPhone),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ITEM_CREATED, itemResponse.getType());

    JsonObject itemPayload = itemResponse.getPayload();
    assertEquals(ownerName, itemPayload.get("ownerName").getAsString());
    assertEquals(ownerEmail, itemPayload.get("ownerEmail").getAsString());
    assertEquals(ownerPhone, itemPayload.get("ownerPhone").getAsString());

    Instant start = Instant.now().minusSeconds(60);
    Instant end = Instant.now().plusSeconds(3600);
    AuctionMessage auctionResponse = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            itemPayload.get("itemId").getAsLong(),
            1_000_000L,
            start.toString(),
            end.toString()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_CREATED, auctionResponse.getType());

    long auctionId = auctionResponse.getPayload().get("auctionId").getAsLong();

    AuctionClient winner = newClient(new LinkedBlockingQueue<>());
    AuctionMessage winnerAuth = winner.sendAndAwait(
        AuctionMessage.authenticate(winner.nextRequestId(), "Hung", "123456"),
        5,
        TimeUnit.SECONDS);

    assertTrue(winnerAuth.getPayload().get("authenticated").getAsBoolean());

    AuctionMessage bidResponse = winner.sendAndAwait(
        AuctionMessage.placeBid(winner.nextRequestId(), auctionId, 1_010_000L),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, bidResponse.getType());
    assertTrue(bidResponse.getPayload().get("accepted").getAsBoolean());

    // Simulate the auction closing after Hung becomes the highest bidder.
    gateway.fireAuctionClosed(auctionId);
    AuctionServiceGateway.UserProfile profile =
        SocketAuctionService.getCurrentUserProfile(winner);

    assertEquals(2L, profile.userId());
    assertEquals("mouseyPlus", profile.displayName());
    assertEquals("hung.bidder@example.com", profile.email());
    assertEquals("0902222222", profile.phone());
    assertEquals("Hung", profile.username());
    assertEquals(List.of("BIDDER"), profile.roles());

    // The recipient is the winner, not the item owner.
    assertFalse(profile.displayName().equals(ownerName));
    assertFalse(profile.email().equals(ownerEmail));
    assertFalse(profile.phone().equals(ownerPhone));
  }

  /** Profile lookup must be rejected before authentication. */
  @Test
  void unauthenticatedClientCannotGetCurrentUserProfile() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.getCurrentUserProfile(client.nextRequestId()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        response.getPayload().get("code").getAsString());
  }

  /** Verifies that GET_CURRENT_USER_PROFILE returns all six fields for an authenticated user. */
  @Test
  void authenticatedClientCanGetCurrentUserProfileWithSixFields() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionMessage authRes = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Kiet", "123456"),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUTH_RESULT, authRes.getType());
    assertTrue(authRes.getPayload().get("authenticated").getAsBoolean());

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.getCurrentUserProfile(client.nextRequestId()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.USER_PROFILE, response.getType());
    JsonObject payload = response.getPayload();
    assertEquals(1L, payload.get("userId").getAsLong());
    assertEquals("Kiet", payload.get("username").getAsString());
    assertEquals("kiettt2two", payload.get("displayName").getAsString());
    assertEquals("kiet.seller@example.com", payload.get("email").getAsString());
    assertEquals("0901111111", payload.get("phone").getAsString());
    assertTrue(payload.has("avatarMediaId"));
    assertTrue(payload.get("avatarMediaId").isJsonNull());
    JsonArray roles = payload.getAsJsonArray("roles");
    assertEquals(1, roles.size());
    assertEquals("SELLER", roles.get(0).getAsString());

    UserProfile profile = SocketAuctionService.getCurrentUserProfile(client);
    assertEquals(1L, profile.userId());
    assertEquals("Kiet", profile.username());
    assertEquals("kiettt2two", profile.displayName());
    assertEquals("kiet.seller@example.com", profile.email());
    assertEquals("0901111111", profile.phone());
    assertNull(profile.avatarMediaId());
    assertEquals(List.of("SELLER"), profile.roles());
  }

  @Test
  void authenticatedClientCanUpdateOnlyItsOwnProfile() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    gateway.setAvatarMediaId(2L, 812L);
    AuctionMessage authResponse = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Hung", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authResponse.getPayload().get("authenticated").getAsBoolean());

    JsonObject payload = new JsonObject();
    payload.addProperty("userId", 1L);
    payload.addProperty("avatarMediaId", 999999L);
    payload.addProperty("displayName", "Updated bidder");
    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.request(
            MessageType.UPDATE_CURRENT_USER_PROFILE, client.nextRequestId(), payload),
        5,
        TimeUnit.SECONDS);

    System.out.println("ERROR payload = " + response.getPayload());
    assertEquals(MessageType.USER_PROFILE, response.getType());
    assertEquals(2L, response.getPayload().get("userId").getAsLong());
    assertEquals("Updated bidder", response.getPayload().get("displayName").getAsString());
    assertEquals(812L, response.getPayload().get("avatarMediaId").getAsLong());
    assertEquals(
        "kiettt2two",
        gateway.getCurrentUserProfile(1L).displayName());
  }

  @Test
  void updateProfileRequestFactoryOnlySendsDisplayName() {
    AuctionMessage request =
        AuctionMessage.updateCurrentUserProfile("profile-update", "New display name");

    assertEquals(MessageType.UPDATE_CURRENT_USER_PROFILE, request.getType());
    assertEquals("New display name", request.getPayload().get("displayName").getAsString());
    assertEquals(1, request.getPayload().size());
  }

  @Test
  void socketProfileLookupReturnsExistingAvatarId() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    gateway.setAvatarMediaId(2L, 812L);
    AuctionMessage authResponse = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Hung", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authResponse.getPayload().get("authenticated").getAsBoolean());

    UserProfile profile = SocketAuctionService.getCurrentUserProfile(client);

    assertEquals(2L, profile.userId());
    assertEquals(812L, profile.avatarMediaId());
  }

  @Test
  void blankDisplayNameIsRejected() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    AuctionMessage authResponse = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Hung", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authResponse.getPayload().get("authenticated").getAsBoolean());

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.updateCurrentUserProfile(client.nextRequestId(), "  "),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_INVALID_REQUEST,
        response.getPayload().get("code").getAsString());
  }

  @Test
  void unauthenticatedClientCannotUpdateProfile() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.updateCurrentUserProfile(client.nextRequestId(), "Unauthorized"),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        response.getPayload().get("code").getAsString());
  }

  @Test
  void overlongDisplayNameIsRejected() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    AuctionMessage authResponse = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Hung", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authResponse.getPayload().get("authenticated").getAsBoolean());

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.updateCurrentUserProfile(
            client.nextRequestId(), "x".repeat(101)),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_INVALID_REQUEST,
        response.getPayload().get("code").getAsString());
  }

  @Test
  void authenticatedClientCanChangePasswordAndWrongCurrentPasswordIsRejected()
      throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    AuctionMessage authResponse = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Hung", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authResponse.getPayload().get("authenticated").getAsBoolean());

    AuctionMessage wrongPasswordResponse = client.sendAndAwait(
        AuctionMessage.changePassword(
            client.nextRequestId(), "wrong-password", "new-password"),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.ERROR, wrongPasswordResponse.getType());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        wrongPasswordResponse.getPayload().get("code").getAsString());

    AuctionMessage changedResponse = client.sendAndAwait(
        AuctionMessage.changePassword(
            client.nextRequestId(), "123456", "new-password"),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.CHANGE_PASSWORD_RESULT, changedResponse.getType());
    assertTrue(changedResponse.getPayload().get("changed").getAsBoolean());
    assertTrue(gateway.authenticate("Hung", "new-password").isAuthenticated());
  }

  @Test
  void concurrentPasswordChangeReturnsConflict() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    AuctionMessage authResponse = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), "Hung", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authResponse.getPayload().get("authenticated").getAsBoolean());
    gateway.forcePasswordConflict = true;

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.changePassword(client.nextRequestId(), "123456", "new-password"),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_CONFLICT,
        response.getPayload().get("code").getAsString());
    assertTrue(gateway.authenticate("Hung", "123456").isAuthenticated());
  }

  @Test
  void unauthenticatedClientCannotChangePassword() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.changePassword(
            client.nextRequestId(), "current-password", "new-password"),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        response.getPayload().get("code").getAsString());
  }

  /** CREATE_ITEM requires all three seller contact fields. */
  @Test
  void createItemRejectsMissingOwnerContactInformation() throws Exception {
    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    AuctionMessage authResponse = seller.sendAndAwait(
        AuctionMessage.authenticate(seller.nextRequestId(), "Kiet", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authResponse.getPayload().get("authenticated").getAsBoolean());

    AuctionMessage response = seller.sendAndAwait(
        AuctionMessage.createItem(
            seller.nextRequestId(),
            "Owner Contact Test Item",
            "Description",
            "Art",
            "Hanoi",
            null,
            "Nguyen Van Seller",
            "seller.kiet@example.com",
            null),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_INVALID_REQUEST,
        response.getPayload().get("code").getAsString());
  }

  /** Verifies that LIST_AUCTION_SESSIONS returns parsed sessions and tracks capacity. */
  @Test
  void clientCanListAuctionSessionsAndSubmitLotToOpenSession() throws Exception {
    AuctionClient seller = newClient(new LinkedBlockingQueue<>());

    List<AuctionSession> sessions = SocketAuctionService.listAuctionSessions(seller);
    assertEquals(2, sessions.size());
    assertEquals("Winter Fine Art Sale", sessions.get(0).name());
    assertTrue(sessions.get(0).isSelectable());
    assertTrue(sessions.get(1).isFull());

    AuctionMessage authRes = seller.sendAndAwait(
        AuctionMessage.authenticate(seller.nextRequestId(), "Kiet", "123456"),
        5,
        TimeUnit.SECONDS);
    assertTrue(authRes.getPayload().get("authenticated").getAsBoolean());

    AuctionServiceGateway.ItemSnapshot item = SocketAuctionService.createItem(
        seller,
        "Lotus Painting",
        "Oil on canvas",
        "Art",
        "Hanoi",
        null,
        "Nguyen Van Seller",
        "seller.kiet@example.com",
        "0901111111");

    AuctionServiceGateway.AuctionSnapshot created = SocketAuctionService.createAuction(
        seller,
        item.itemId(),
        1L,
        5_000_000L,
        sessions.get(0).startTimeUtc(),
        sessions.get(0).endTimeUtc());

    assertEquals(1L, created.sessionId());
    assertEquals(3, SocketAuctionService.listAuctionSessions(seller).get(0).currentLots());
  }

  /** Verifies that creating an auction in a full session is rejected. */
  @Test
  void createAuctionRejectsFullSession() throws Exception {
    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    seller.sendAndAwait(
        AuctionMessage.authenticate(seller.nextRequestId(), "Kiet", "123456"),
        5,
        TimeUnit.SECONDS);

    AuctionMessage response = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            501L,
            2L,
            5_000_000L,
            Instant.now().plusSeconds(86400).toString(),
            Instant.now().plusSeconds(172800).toString()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_AUCTION_NOT_OPEN,
        response.getPayload().get("code").getAsString());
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
            null,
            "Seller Contact",
            "seller.contact@example.com",
            "0900000001"),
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
            null,
            "Seller Contact",
            "seller.contact@example.com",
            "0900000001"),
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
            null,
            "Seller Contact",
            "seller.contact@example.com",
            "0900000001"),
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
            "uploads/mustang.jpg",
            "Nguyen Van Seller",
            "seller.kiet@example.com",
            "0901111111"),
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
    assertEquals("Nguyen Van Seller", itemPayload.get("ownerName").getAsString());
    assertEquals("seller.kiet@example.com", itemPayload.get("ownerEmail").getAsString());
    assertEquals("0901111111", itemPayload.get("ownerPhone").getAsString());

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
            null,
            "Seller Contact",
            "seller.contact@example.com",
            "0900000001"),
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
        "uploads/starry.jpg",
        "Nguyen Van Seller",
        "seller.kiet@example.com",
        "0901111111");

    assertTrue(createdItem.itemId() > 0);
    assertEquals("ART", createdItem.category());
    assertEquals("Starry Study", createdItem.name());

    Instant start = Instant.now().plusSeconds(600);
    Instant end = start.plusSeconds(7200);
    AuctionServiceGateway.AuctionSnapshot createdAuction = SocketAuctionService.createAuction(
        client,
        createdItem.itemId(),
        null,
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

  @Test
  void oversizedRequestIdIsNotEchoedAndConnectionRemainsUsable() throws Exception {
    MessageCodec codec = new MessageCodec();
    String oversizedId = "r".repeat(MessageCodec.MAX_REQUEST_ID_BYTES + 1);
    String maximumId = "m".repeat(MessageCodec.MAX_REQUEST_ID_BYTES);

    try (Socket rawSocket = new Socket("127.0.0.1", server.getLocalPort())) {
      rawSocket.setSoTimeout(3000);
      OutputStream out = rawSocket.getOutputStream();
      InputStream in = rawSocket.getInputStream();

      out.write(requestJson("GET_AUCTION", oversizedId, "{}")
          .getBytes(StandardCharsets.UTF_8));
      out.flush();

      AuctionMessage invalidIdError = codec.readMessage(in);
      assertNotNull(invalidIdError);
      assertEquals(MessageType.ERROR, invalidIdError.getType());
      assertNull(invalidIdError.getRequestId());
      assertEquals(
          AuctionMessage.ERR_INVALID_REQUEST,
          invalidIdError.getPayload().get("code").getAsString());

      out.write(requestJson("GET_AUCTION", maximumId, "{}")
          .getBytes(StandardCharsets.UTF_8));
      out.flush();

      AuctionMessage correlatedError = codec.readMessage(in);
      assertNotNull(correlatedError);
      assertEquals(MessageType.ERROR, correlatedError.getType());
      assertEquals(maximumId, correlatedError.getRequestId());
      assertEquals(
          AuctionMessage.ERR_UNAUTHENTICATED,
          correlatedError.getPayload().get("code").getAsString());

      String uuid = "123e4567-e89b-12d3-a456-426614174000";
      out.write(requestJson("LIST_AUCTIONS", uuid, "{}")
          .getBytes(StandardCharsets.UTF_8));
      out.flush();

      AuctionMessage response = codec.readMessage(in);
      assertNotNull(response);
      assertEquals(MessageType.AUCTION_LIST, response.getType());
      assertEquals(uuid, response.getRequestId());
    }
  }

  private static String requestJson(String type, String requestId, String payload) {
    return "{\"version\":1,\"type\":\"" + type + "\",\"requestId\":\""
        + requestId + "\",\"payload\":" + payload + "}\n";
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
            "kiet.seller@example.com",
            "0901111111",
            PasswordHasher.hash("123456"),
            true),
        "Hung", new FakeAccount(
            2L,
            "BIDDER",
            "mouseyPlus",
            "hung.bidder@example.com",
            "0902222222",
            PasswordHasher.hash("123456"),
            true),
        "Khanh", new FakeAccount(
            3L,
            "BIDDER",
            "novaprospekt1d",
            "khanh.bidder@example.com",
            "0903333333",
            PasswordHasher.hash("123456"),
            true),
        "Toan", new FakeAccount(
            4L,
            "BIDDER",
            "ToanToan",
            "toan.bidder@example.com",
            "0904444444",
            PasswordHasher.hash("123456"),
            true),
        "Yen", new FakeAccount(
            5L,
            "BIDDER",
            "LieuNhuYennn",
            "yen.bidder@example.com",
            "0905555555",
            PasswordHasher.hash("123456"),
            true),
        "Minh", new FakeAccount(
            6L,
            "SELLER",
            "minhSeller",
            "minh.seller@example.com",
            "0906666666",
            PasswordHasher.hash("123456"),
            true)));

    private final Set<String> usedPhones = ConcurrentHashMap.newKeySet();
    private final Set<String> usedEmails = ConcurrentHashMap.newKeySet();
    private final Map<Long, FakeAuctionSnapshot> auctions = new ConcurrentHashMap<>();
    private final Map<Long, FakeSession> sessions = new ConcurrentHashMap<>(Map.of(
        1L, new FakeSession(
            1L,
            "Winter Fine Art Sale",
            "Curated classical artworks",
            "ART",
            Instant.now().plusSeconds(86400).toString(),
            Instant.now().plusSeconds(172800).toString(),
            Instant.now().plusSeconds(43200).toString(),
            15,
            2,
            "OPEN"),
        2L, new FakeSession(
            2L,
            "Full Luxury Watch Session",
            "Sold-out submission slot",
            "JEWELRY",
            Instant.now().plusSeconds(86400).toString(),
            Instant.now().plusSeconds(172800).toString(),
            Instant.now().plusSeconds(43200).toString(),
            1,
            1,
            "OPEN")));
    private final Map<Long, CopyOnWriteArrayList<AuctionEventListener>> listenersByAuction
        = new ConcurrentHashMap<>();
    private volatile boolean forcePasswordConflict;

    private void setAvatarMediaId(long userId, Long avatarMediaId) {
      for (FakeAccount account : accounts.values()) {
        if (account.userId == userId) {
          account.avatarMediaId = avatarMediaId;
          return;
        }
      }
    }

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
              newUserId,
              "BIDDER",
              trimmedUser,
              trimmedEmail,
              trimmedPhone,
              List.of("BIDDER", "SELLER"),
              PasswordHasher.hash(password),
              true));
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
    public UserProfile getCurrentUserProfile(long userId) throws ServiceException {
      for (Map.Entry<String, FakeAccount> entry : accounts.entrySet()) {
        FakeAccount account = entry.getValue();
        if (account.userId == userId) {
          return new UserProfile(
              account.userId,
              entry.getKey(),
              account.displayName,
              account.email,
              account.phone,
              account.avatarMediaId,
              account.roles);
        }
      }
      throw new ServiceException(
          AuctionMessage.ERR_NOT_FOUND, "User not found: " + userId);
    }

    @Override
    public UserProfile updateCurrentUserProfile(
        long userId, String displayName) throws ServiceException {
      for (Map.Entry<String, FakeAccount> entry : accounts.entrySet()) {
        FakeAccount account = entry.getValue();
        if (account.userId == userId) {
          if (displayName == null || displayName.isBlank() || displayName.length() > 100) {
            throw new ServiceException(
                AuctionMessage.ERR_INVALID_REQUEST, "Invalid display name");
          }
          account.displayName = displayName.trim();
          return getCurrentUserProfile(userId);
        }
      }
      throw new ServiceException(
          AuctionMessage.ERR_NOT_FOUND, "User not found");
    }

    @Override
    public boolean changePassword(long userId, String currentPassword, String newPassword)
        throws ServiceException {
      for (FakeAccount account : accounts.values()) {
        if (account.userId == userId) {
          if (!PasswordHasher.verify(currentPassword, account.passwordHash)) {
            throw new ServiceException(
                AuctionMessage.ERR_UNAUTHENTICATED, "Invalid current password");
          }
          if (forcePasswordConflict) {
            return false;
          }
          account.passwordHash = PasswordHasher.hash(newPassword);
          return true;
        }
      }
      throw new ServiceException(
          AuctionMessage.ERR_UNAUTHENTICATED, "Invalid current password");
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
    public List<AuctionSessionSnapshot> listAuctionSessions() {
      return sessions.values().stream()
          .sorted((a, b) -> Long.compare(a.sessionId, b.sessionId))
          .map(FakeSession::toSnapshot)
          .toList();
    }

    @Override
    public synchronized AuctionSnapshot createAuction(
        long sellerId,
        long itemId,
        Long sessionId,
        long startingPrice,
        String startTimeUtc,
        String endTimeUtc)
        throws ServiceException {
      ItemSnapshot existingItem = items.get(itemId);
      if (existingItem != null && existingItem.ownerId() != sellerId) {
        throw new ServiceException(
            AuctionMessage.ERR_FORBIDDEN, "Seller does not own item: " + itemId);
      }

      FakeSession session = null;
      if (sessionId != null) {
        session = sessions.get(sessionId);
        if (session == null) {
          throw new ServiceException(
              AuctionMessage.ERR_NOT_FOUND, "Auction session not found: " + sessionId);
        }
        if (!"OPEN".equals(session.status) || session.currentLots >= session.maxLots) {
          throw new ServiceException(
              AuctionMessage.ERR_AUCTION_NOT_OPEN,
              "Auction session is closed or full: " + sessionId);
        }
      }

      long id = auctionSeq.incrementAndGet();
      FakeAuctionSnapshot newAuction = new FakeAuctionSnapshot(
          id, itemId, sellerId, startingPrice, startTimeUtc, endTimeUtc, sessionId);
      auctions.put(id, newAuction);
      if (session != null) {
        session.currentLots++;
      }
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
      private String displayName;
      private final String email;
      private final String phone;
      private final List<String> roles;
      private String passwordHash;
      private Long avatarMediaId;
      private final boolean active;

      public FakeAccount(
          long userId,
          String role,
          String displayName,
          String passwordHash,
          boolean active) {
        this(
            userId,
            role,
            displayName,
            displayName.toLowerCase(Locale.ROOT) + "@auction.local",
            "090000000" + userId,
            List.of(role),
            passwordHash,
            active);
      }

      public FakeAccount(
          long userId,
          String role,
          String displayName,
          String email,
          String phone,
          String passwordHash,
          boolean active) {
        this(
            userId,
            role,
            displayName,
            email,
            phone,
            List.of(role),
            passwordHash,
            active);
      }

      public FakeAccount(
          long userId,
          String role,
          String displayName,
          String email,
          String phone,
          List<String> roles,
          String passwordHash,
          boolean active) {
        this.userId = userId;
        this.role = role;
        this.displayName = displayName;
        this.email = email;
        this.phone = phone;
        this.roles = List.copyOf(roles);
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
      final Long sessionId;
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
          String endTimeUtc,
          Long sessionId) {
        this.auctionId = auctionId;
        this.itemId = itemId;
        this.sellerId = sellerId;
        this.startingPrice = startingPrice;
        this.currentPrice = startingPrice;
        this.startTimeUtc = startTimeUtc;
        this.endTimeUtc = endTimeUtc;
        this.sessionId = sessionId;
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
            highestBidderId,
            sessionId);
      }
    }

    private static final class FakeSession {
      final long sessionId;
      final String name;
      final String description;
      final String category;
      final String startTimeUtc;
      final String endTimeUtc;
      final String submissionDeadlineUtc;
      final int maxLots;
      int currentLots;
      final String status;

      FakeSession(
          long sessionId,
          String name,
          String description,
          String category,
          String startTimeUtc,
          String endTimeUtc,
          String submissionDeadlineUtc,
          int maxLots,
          int currentLots,
          String status) {
        this.sessionId = sessionId;
        this.name = name;
        this.description = description;
        this.category = category;
        this.startTimeUtc = startTimeUtc;
        this.endTimeUtc = endTimeUtc;
        this.submissionDeadlineUtc = submissionDeadlineUtc;
        this.maxLots = maxLots;
        this.currentLots = currentLots;
        this.status = status;
      }

      AuctionSessionSnapshot toSnapshot() {
        return new AuctionSessionSnapshot(
            sessionId,
            name,
            description,
            category,
            startTimeUtc,
            endTimeUtc,
            submissionDeadlineUtc,
            maxLots,
            currentLots,
            status);
      }
    }
  }
}