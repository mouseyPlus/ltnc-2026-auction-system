package com.auction.network;

import com.auction.database.SessionDAO;
import com.google.gson.JsonObject;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.ItemDAO;
import com.auction.database.UserDAO;
import com.auction.enums.AuctionStatus;
import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Auction;
import com.auction.model.Bid;
import com.auction.model.Item;
import com.auction.enums.Role;
import com.auction.model.User;
import com.auction.service.*;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Kiểm thử tích hợp End-to-End trên SQLite thật:
 * SQLite -> DAO -> Service -> Scheduler -> Gateway -> AuctionServer -> AuctionClient.
 */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class MultiClientTest {

  @TempDir Path tempDir;

  private UserDAO userDao;
  private ItemDAO itemDao;
  private AuctionDAO auctionDao;
  private BidDAO bidDao;
  private SessionDAO sessionDao;
  private long sessionId;
  private Instant sessionStartTimeUtc;
  private Instant sessionEndTimeUtc;

  private AuctionScheduler scheduler;
  private AuctionServer server;

  private final List<AuctionClient> openedClients = new ArrayList<>();

  private long sellerId;
  private long bidder1Id;
  private long bidder2Id;
  private long artItemId;
  private long otherOwnerItemId;

  @BeforeEach
  void setUp() throws Exception {
    Path dbFile = tempDir.resolve("auction_multiclient.db");
    String jdbcUrl = "jdbc:sqlite:" + dbFile.toAbsolutePath();

    ConnectionProvider provider = () -> openTestConnection(jdbcUrl);

    // 1. Khởi tạo schema SQLite thật và bật WAL để chịu tải đồng thời mượt mà
    try (Connection connection = provider.getConnection()) {
      DatabaseInitializer.initialize(connection);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA journal_mode = WAL");
      }
    }

    // 2. Khởi tạo toàn bộ DAO gắn với ConnectionProvider của DB tạm
    userDao = new UserDAO(provider);
    itemDao = new ItemDAO(provider);
    auctionDao = new AuctionDAO(provider);
    bidDao = new BidDAO(provider);
    sessionDao = new SessionDAO(provider);

    // 3. Seed dữ liệu thật với mật khẩu băm PBKDF2 từ PasswordHasher.hash
    sellerId = seedUser(
        "kiet_seller",
        "kiet@auction.local",
        "0334336340",
        "123456",
        "Kiet Seller",
        Set.of(Role.SELLER));
    bidder1Id = seedUser(
        "hung_bidder",
        "hung@auction.local",
        "0901000002",
        "123456",
        "Hung Bidder",
        Set.of(Role.BIDDER));
    bidder2Id = seedUser(
        "khanh_bidder",
        "khanh@auction.local",
        "0901000003",
        "123456",
        "Khanh Bidder",
        Set.of(Role.BIDDER));

    Item sellerArt = ItemFactory.createItem(
        null,
        "Starry Night",
        sellerId,
        "Oil on canvas",
        ItemType.ART,
        Instant.now(),
        true);
    artItemId = itemDao.createItem(sellerArt);

    Item otherItem = ItemFactory.createItem(
        null,
        "Vintage Vespa",
        bidder1Id,
        "Belongs to bidder1",
        ItemType.VEHICLE,
        Instant.now(),
        true);
    otherOwnerItemId = itemDao.createItem(otherItem);

    Instant now = Instant.now();
    sessionStartTimeUtc = now.plusSeconds(3600);
    sessionEndTimeUtc = now.plusSeconds(7200);
    Instant submissionDeadlineUtc = now.plusSeconds(1800);

    sessionId = sessionDao.createSession(
        new SessionDAO.AuctionSession(
            null,
            "Test Art Session",
            "Session for broadcast integration test",
            null,
            null,
            "ART",
            sessionStartTimeUtc,
            sessionEndTimeUtc,
            submissionDeadlineUtc,
            15,
            "OPEN",
            now));

    // 4. Nối toàn bộ stack thật: Service -> Scheduler -> Gateway -> Server
    AuthenticationService authService = new AuthenticationServiceImpl(userDao);
    AuctionService auctionService = new AuctionServiceImplement(
        auctionDao, bidDao, itemDao, sessionDao);
    scheduler = new AuctionScheduler(auctionService, auctionDao);
    AuctionServiceGateway gateway
        = new AuctionServiceGatewayImpl(auctionService, authService, scheduler);

    scheduler.start(100L);
    server = new AuctionServer(0, gateway);
    server.start();

    assertTrue(server.isRunning());
  }

  @AfterEach
  void tearDown() {
    for (AuctionClient client : openedClients) {
      client.close();
    }
    openedClients.clear();

    if (scheduler != null) {
      scheduler.close();
    }
    if (server != null) {
      server.stop();
    }
  }

  /**
   * Luồng nghiệp vụ hoàn chỉnh trên SQLite thật:
   * - Xác thực mật khẩu PBKDF2 (từ chối sai mật khẩu, chấp nhận đúng mật khẩu)
   * - Phân quyền RBAC (BIDDER không tạo được phiên) & kiểm tra sở hữu Item
   * - Tạo phiên, 2 BIDDER tham gia phòng, chặn Seller tự đặt giá, đặt giá hợp lệ/sai bước giá
   * - Kiểm tra broadcast BID_UPDATE đúng bidId và kiểm tra dữ liệu đã lưu thật trong SQLite
   */
  @Test
  void fullEndToEndAuctionLifecycleWithRealSqlite() throws Exception {
    BlockingQueue<AuctionMessage> sellerInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> hungInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> khanhInbox = new LinkedBlockingQueue<>();

    AuctionClient seller = newClient(sellerInbox);
    AuctionClient hung = newClient(hungInbox);
    AuctionClient khanh = newClient(khanhInbox);

    // 1. Sai mật khẩu -> từ chối
    AuctionMessage badAuth = seller.sendAndAwait(
        AuctionMessage.authenticate(seller.nextRequestId(), "kiet_seller", "wrong_pass"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUTH_RESULT, badAuth.getType());
    assertFalse(badAuth.getPayload().get("authenticated").getAsBoolean());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        badAuth.getPayload().get("reasonCode").getAsString());

    // 2. Đăng nhập thành công cho 3 tài khoản
    assertAuthenticated(seller, "kiet_seller", "123456", sellerId);
    assertAuthenticated(hung, "hung_bidder", "123456", bidder1Id);
    assertAuthenticated(khanh, "khanh_bidder", "123456", bidder2Id);

    // 3. BIDDER cố tạo phiên -> ERR_FORBIDDEN
    AuctionMessage bidderCreate = hung.sendAndAwait(
        AuctionMessage.createAuction(
            hung.nextRequestId(),
            artItemId,
            100_000L,
            Instant.now().minusSeconds(2).toString(),
            Instant.now().plusSeconds(60).toString()),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, bidderCreate.getType());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN,
        bidderCreate.getPayload().get("code").getAsString());

    // 4. SELLER cố tạo phiên cho vật phẩm không phải của mình -> ERR_FORBIDDEN
    AuctionMessage sellerSteal = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            otherOwnerItemId,
            100_000L,
            Instant.now().minusSeconds(2).toString(),
            Instant.now().plusSeconds(60).toString()),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, sellerSteal.getType());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN,
        sellerSteal.getPayload().get("code").getAsString());

    // 5. SELLER tạo phiên hợp lệ (startTime đã qua nên sync sang RUNNING ngay)
    AuctionMessage created = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            artItemId,
            100_000L,
            Instant.now().minusSeconds(2).toString(),
            Instant.now().plusSeconds(60).toString()),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_CREATED, created.getType());

    long auctionId = created.getPayload().get("auctionId").getAsLong();

    assertTrue(auctionId > 0);
    assertEquals("RUNNING", created.getPayload().get("status").getAsString());

    // 6. Cả 2 BIDDER tham gia phòng
    AuctionMessage hungJoin = hung.sendAndAwait(
        AuctionMessage.joinAuction(hung.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);
    AuctionMessage khanhJoin = khanh.sendAndAwait(
        AuctionMessage.joinAuction(khanh.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    assertTrue(hungJoin.getPayload().get("joined").getAsBoolean());
    assertTrue(khanhJoin.getPayload().get("joined").getAsBoolean());

    hungInbox.clear();
    khanhInbox.clear();

    // 7. Seller tự đặt giá trên phiên của mình -> từ chối với ERR_FORBIDDEN
    AuctionMessage sellerSelfBid = seller.sendAndAwait(
        AuctionMessage.placeBid(seller.nextRequestId(), auctionId, 110_000L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, sellerSelfBid.getType());
    assertFalse(sellerSelfBid.getPayload().get("accepted").getAsBoolean());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN,
        sellerSelfBid.getPayload().get("reasonCode").getAsString());

    // 8. Hung đặt giá hợp lệ 120.000 -> chấp nhận và broadcast BID_UPDATE cho cả 2 phòng
    AuctionMessage bid1 = hung.sendAndAwait(
        AuctionMessage.placeBid(hung.nextRequestId(), auctionId, 120_000L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, bid1.getType());
    assertTrue(bid1.getPayload().get("accepted").getAsBoolean());

    long bid1Id = bid1.getPayload().get("bidId").getAsLong();
    assertTrue(bid1Id > 0);

    AuctionMessage hungEvent1 = awaitEvent(hungInbox, MessageType.BID_UPDATE);
    AuctionMessage khanhEvent1 = awaitEvent(khanhInbox, MessageType.BID_UPDATE);

    assertNotNull(hungEvent1);
    assertNotNull(khanhEvent1);
    assertEquals(bid1Id, hungEvent1.getPayload().get("bidId").getAsLong());
    assertEquals(120_000L, hungEvent1.getPayload().get("amount").getAsLong());
    assertEquals(120_000L, khanhEvent1.getPayload().get("amount").getAsLong());

    // 9. Khanh đặt giá 120.500 (< 120.000 + 1% = 121.200) -> từ chối
    AuctionMessage lowBid = khanh.sendAndAwait(
        AuctionMessage.placeBid(khanh.nextRequestId(), auctionId, 120_500L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, lowBid.getType());
    assertFalse(lowBid.getPayload().get("accepted").getAsBoolean());
    assertEquals(
        AuctionMessage.ERR_MINIMUM_INCREMENT_NOT_MET,
        lowBid.getPayload().get("reasonCode").getAsString());

    // 10. Khanh đặt giá hợp lệ 150.000 -> chấp nhận
    AuctionMessage bid2 = khanh.sendAndAwait(
        AuctionMessage.placeBid(khanh.nextRequestId(), auctionId, 150_000L),
        3,
        TimeUnit.SECONDS);

    assertTrue(bid2.getPayload().get("accepted").getAsBoolean());
    assertNotNull(awaitEvent(hungInbox, MessageType.BID_UPDATE));
    assertNotNull(awaitEvent(khanhInbox, MessageType.BID_UPDATE));

    // 11. Đối chiếu trạng thái qua GET_AUCTION và truy vấn trực tiếp SQLite qua DAO
    AuctionMessage state = seller.sendAndAwait(
        AuctionMessage.getAuction(seller.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_STATE, state.getType());
    assertEquals(150_000L, state.getPayload().get("currentPrice").getAsLong());
    assertEquals(bidder2Id, state.getPayload().get("highestBidderId").getAsLong());

    List<Bid> persistedBids = bidDao.findByAuctionId(auctionId);
    assertEquals(2, persistedBids.size());
    assertEquals(150_000L, persistedBids.get(1).getAmount());
    assertEquals(bidder2Id, persistedBids.get(1).getBidderId());
  }

  /**
   * Kiểm tra nghiệp vụ giá khởi điểm bằng 0 đồng qua toàn bộ stack Network + SQLite:
   * - Giá khởi điểm âm (-10.000) bị từ chối với ERR_INVALID_REQUEST
   * - Giá khởi điểm = 0 được tạo phiên thành công
   * - Đặt giá 0 đồng bị từ chối (ERR_MINIMUM_INCREMENT_NOT_MET), đặt giá 1 đồng được chấp nhận.
   */


  @Test
  void registerLoginAndAuctionLifecycleUsesRealSqlite() throws Exception {
    String username = "e2e_registered_seller";
    String email = "e2e-registered-seller@auction.local";
    String phone = "0987654321";
    String password = "secret123";

    BlockingQueue<AuctionMessage> sellerInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> bidderInbox = new LinkedBlockingQueue<>();

    AuctionClient seller = newClient(sellerInbox);

    // 1. Register through real TCP server and SQLite.
    AuctionMessage registerResponse = seller.sendAndAwait(
            AuctionMessage.register(
                    seller.nextRequestId(),
                    username,
                    phone,
                    email,
                    password),
            3,
            TimeUnit.SECONDS);

    assertEquals(MessageType.REGISTER_RESULT, registerResponse.getType());
    assertTrue(registerResponse.getPayload().get("registered").getAsBoolean());

    long registeredUserId =
            registerResponse.getPayload().get("userId").getAsLong();

    assertTrue(registeredUserId > 0);

    // 2. Verify user and password hash were persisted.
    User registeredUser = userDao.findById(registeredUserId).orElseThrow();

    assertTrue(PasswordHasher.verify(
            password, registeredUser.getPasswordHash()));

    assertEquals(Set.of(Role.BIDDER, Role.SELLER), registeredUser.getRoles());

    // 3. Registration must not automatically authenticate the connection.
    AuctionMessage unauthenticatedResponse = seller.sendAndAwait(
            AuctionMessage.getAuction(seller.nextRequestId(), 999_999L),
            3,
            TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, unauthenticatedResponse.getType());
    assertEquals(
            AuctionMessage.ERR_UNAUTHENTICATED,
            unauthenticatedResponse.getPayload().get("code").getAsString());

    // 4. Login using the account just registered.
    assertAuthenticated(seller, username, password, registeredUserId);

    // 5. Create an item through the real network stack.
    AuctionMessage itemResponse = seller.sendAndAwait(
            AuctionMessage.createItem(
                    seller.nextRequestId(),
                    "Register E2E item",
                    "Created through real SQLite network stack",
                    "ART",
                    "Hanoi",
                    null,
                    "Registered Seller",
                    email,
                    phone),
            5,
            TimeUnit.SECONDS);

    assertEquals(
            MessageType.ITEM_CREATED,
            itemResponse.getType(),
            () -> "Item creation failed: " + itemResponse.getPayload());

    long itemId = itemResponse.getPayload().get("itemId").getAsLong();
    assertTrue(itemId > 0);

    Item persistedItem = itemDao.findById(itemId).orElseThrow();
    assertEquals(registeredUserId, persistedItem.getOwnerId());

    // 6. Create an auction for the newly created item.
    Instant start = Instant.now().minusSeconds(10);
    Instant end = Instant.now().plusSeconds(120);

    AuctionMessage auctionResponse = seller.sendAndAwait(
            AuctionMessage.createAuction(
                    seller.nextRequestId(),
                    itemId,
                    100_000L,
                    start.toString(),
                    end.toString()),
            5,
            TimeUnit.SECONDS);

    assertEquals(
            MessageType.AUCTION_CREATED,
            auctionResponse.getType(),
            () -> "Auction creation failed: " + auctionResponse.getPayload());

    long auctionId = auctionResponse.getPayload().get("auctionId").getAsLong();
    assertTrue(auctionId > 0);

    // 7. A second client joins the auction.
    AuctionClient bidder = newClient(bidderInbox);
    assertAuthenticated(bidder, "hung_bidder", "123456", bidder1Id);

    AuctionMessage sellerJoin = seller.sendAndAwait(
            AuctionMessage.joinAuction(seller.nextRequestId(), auctionId),
            3,
            TimeUnit.SECONDS);

    AuctionMessage bidderJoin = bidder.sendAndAwait(
            AuctionMessage.joinAuction(bidder.nextRequestId(), auctionId),
            3,
            TimeUnit.SECONDS);

    assertTrue(sellerJoin.getPayload().get("joined").getAsBoolean());
    assertTrue(bidderJoin.getPayload().get("joined").getAsBoolean());

    sellerInbox.clear();
    bidderInbox.clear();

    // 8. Bidder places a valid bid.
    AuctionMessage bidResponse = bidder.sendAndAwait(
            AuctionMessage.placeBid(bidder.nextRequestId(), auctionId, 120_000L),
            3,
            TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, bidResponse.getType());
    assertTrue(bidResponse.getPayload().get("accepted").getAsBoolean());

    long bidId = bidResponse.getPayload().get("bidId").getAsLong();
    assertTrue(bidId > 0);

    // 9. Verify realtime broadcast reaches both connected clients.
    AuctionMessage sellerEvent = awaitEvent(sellerInbox, MessageType.BID_UPDATE);
    AuctionMessage bidderEvent = awaitEvent(bidderInbox, MessageType.BID_UPDATE);

    assertNotNull(sellerEvent);
    assertNotNull(bidderEvent);

    assertEquals(bidId, sellerEvent.getPayload().get("bidId").getAsLong());
    assertEquals(bidId, bidderEvent.getPayload().get("bidId").getAsLong());

    // 10. Verify auction and bid were persisted in SQLite.
    Auction persistedAuction = auctionDao.findById(auctionId).orElseThrow();
    assertEquals(registeredUserId, persistedAuction.getSellerId());

    List<Bid> persistedBids = bidDao.findByAuctionId(auctionId);

    assertEquals(1, persistedBids.size());
    assertEquals(bidder1Id, persistedBids.getFirst().getBidderId());
    assertEquals(120_000L, persistedBids.getFirst().getAmount());
  }


  @Test
  void sessionItemSubscriptionsBroadcastOnlyToMatchingClientsAndCleanUp()
      throws Exception {

    Instant now = Instant.now();

    long otherSessionId = sessionDao.createSession(
        new SessionDAO.AuctionSession(
            null,
            "Test Vehicle Session",
            "Session for subscription isolation test",
            null,
            null,
            "VEHICLE",
            now.plusSeconds(3600),
            now.plusSeconds(7200),
            now.plusSeconds(1800),
            15,
            "OPEN",
            now));

    BlockingQueue<AuctionMessage> sellerInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> firstBidderInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> secondBidderInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> otherSessionInbox = new LinkedBlockingQueue<>();

    AuctionClient seller = newClient(sellerInbox);
    AuctionClient firstBidder = newClient(firstBidderInbox);
    AuctionClient secondBidder = newClient(secondBidderInbox);
    AuctionClient otherSessionClient = newClient(otherSessionInbox);

    assertAuthenticated(seller, "kiet_seller", "123456", sellerId);
    assertAuthenticated(firstBidder, "hung_bidder", "123456", bidder1Id);
    assertAuthenticated(secondBidder, "khanh_bidder", "123456", bidder2Id);
    assertAuthenticated(otherSessionClient, "hung_bidder", "123456", bidder1Id);

    // Two clients subscribe to the same session.
    AuctionMessage firstInitialList = firstBidder.sendAndAwait(
        sessionRequest(firstBidder, MessageType.LIST_AUCTION_ITEMS, sessionId),
        3,
        TimeUnit.SECONDS);

    AuctionMessage secondInitialList = secondBidder.sendAndAwait(
        sessionRequest(secondBidder, MessageType.LIST_AUCTION_ITEMS, sessionId),
        3,
        TimeUnit.SECONDS);

    // A third client subscribes to a different session.
    AuctionMessage otherInitialList = otherSessionClient.sendAndAwait(
        sessionRequest(otherSessionClient, MessageType.LIST_AUCTION_ITEMS, otherSessionId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_ITEM_LIST, firstInitialList.getType());
    assertEquals(MessageType.AUCTION_ITEM_LIST, secondInitialList.getType());
    assertEquals(MessageType.AUCTION_ITEM_LIST, otherInitialList.getType());

    assertEquals(sessionId, firstInitialList.getPayload().get("sessionId").getAsLong());
    assertEquals(sessionId, secondInitialList.getPayload().get("sessionId").getAsLong());
    assertEquals(
        otherSessionId,
        otherInitialList.getPayload().get("sessionId").getAsLong());

    assertEquals(0, firstInitialList.getPayload().getAsJsonArray("items").size());
    assertEquals(0, secondInitialList.getPayload().getAsJsonArray("items").size());
    assertEquals(0, otherInitialList.getPayload().getAsJsonArray("items").size());

    assertEquals(2, getSessionSubscribers(sessionId).size());
    assertEquals(1, getSessionSubscribers(otherSessionId).size());

    // Create an auction in the first session through the real TCP stack.


    AuctionMessage firstCreated = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            artItemId,
            sessionId,
            100_000L,
            sessionStartTimeUtc.toString(),
            sessionEndTimeUtc.toString()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_CREATED, firstCreated.getType(), "Create auction response: " + firstCreated.getPayload());

    long firstAuctionId = firstCreated.getPayload().get("auctionId").getAsLong();
    assertTrue(firstAuctionId > 0);

    // Both subscribers to the first session receive the item-list update.
    AuctionMessage firstBidderUpdate =
        awaitEvent(firstBidderInbox, MessageType.ITEM_LIST_UPDATED);
    AuctionMessage secondBidderUpdate =
        awaitEvent(secondBidderInbox, MessageType.ITEM_LIST_UPDATED);

    assertNotNull(firstBidderUpdate);
    assertNotNull(secondBidderUpdate);

    assertEquals(sessionId, firstBidderUpdate.getPayload().get("sessionId").getAsLong());
    assertEquals(sessionId, secondBidderUpdate.getPayload().get("sessionId").getAsLong());

    assertEquals(1, firstBidderUpdate.getPayload().getAsJsonArray("items").size());
    assertEquals(1, secondBidderUpdate.getPayload().getAsJsonArray("items").size());

    assertEquals(
        firstAuctionId,
        firstBidderUpdate.getPayload().getAsJsonArray("items")
            .get(0).getAsJsonObject().get("auctionId").getAsLong());

    // A client subscribed to another session must not receive this item update.
    assertNoEventWithin(otherSessionInbox, MessageType.ITEM_LIST_UPDATED, 300);

    // Session-list updates are server-wide, not limited to item subscribers.
    assertSessionListUpdated(sellerInbox, sessionId);
    assertSessionListUpdated(firstBidderInbox, sessionId);
    assertSessionListUpdated(secondBidderInbox, sessionId);
    assertSessionListUpdated(otherSessionInbox, sessionId);

    // The first bidder leaves the session.
    AuctionMessage leaveResponse = firstBidder.sendAndAwait(
        sessionRequest(firstBidder, MessageType.LEAVE_AUCTION_SESSION, sessionId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.LEAVE_AUCTION_SESSION_RESULT, leaveResponse.getType());
    assertTrue(leaveResponse.getPayload().get("left").getAsBoolean());
    assertEquals(sessionId, leaveResponse.getPayload().get("sessionId").getAsLong());

    assertEquals(1, getSessionSubscribers(sessionId).size());

    // Create another item and auction in the same session.
    Item secondArt = ItemFactory.createItem(
        null,
        "Second Session Artwork",
        sellerId,
        "Second artwork for realtime testing",
        ItemType.ART,
        Instant.now(),
        true);

    long secondArtItemId = itemDao.createItem(secondArt);



    AuctionMessage secondCreated = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            secondArtItemId,
            sessionId,
            200_000L,
            sessionStartTimeUtc.toString(),
            sessionEndTimeUtc.toString()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_CREATED, secondCreated.getType());

    long secondAuctionId = secondCreated.getPayload().get("auctionId").getAsLong();
    assertTrue(secondAuctionId > 0);

    // The remaining subscriber receives the refreshed list containing both auctions.
    AuctionMessage secondSessionUpdate =
        awaitEvent(secondBidderInbox, MessageType.ITEM_LIST_UPDATED);

    assertNotNull(secondSessionUpdate);
    assertEquals(sessionId, secondSessionUpdate.getPayload().get("sessionId").getAsLong());
    assertEquals(2, secondSessionUpdate.getPayload().getAsJsonArray("items").size());

    // The client that left and the client subscribed elsewhere receive no item update.
    assertNoEventWithin(firstBidderInbox, MessageType.ITEM_LIST_UPDATED, 300);
    assertNoEventWithin(otherSessionInbox, MessageType.ITEM_LIST_UPDATED, 300);
    assertNoEventWithin(sellerInbox, MessageType.ITEM_LIST_UPDATED, 300);

    // However, every connected client still receives the session-list notification.
    assertSessionListUpdated(sellerInbox, sessionId);
    assertSessionListUpdated(firstBidderInbox, sessionId);
    assertSessionListUpdated(secondBidderInbox, sessionId);
    assertSessionListUpdated(otherSessionInbox, sessionId);

    // Disconnecting a session subscriber must remove its server-side subscription.
    otherSessionClient.close();

    awaitCondition(() -> {
      try {
        return getSessionSubscribers(otherSessionId).isEmpty();
      } catch (Exception e) {
        throw new RuntimeException(e);
      }
    }, "Disconnected client remained subscribed to its auction session.");
  }

  @Test
  void shouldAllowZeroStartingPrice() throws Exception {
    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    AuctionClient hung = newClient(new LinkedBlockingQueue<>());

    assertAuthenticated(seller, "kiet_seller", "123456", sellerId);
    assertAuthenticated(hung, "hung_bidder", "123456", bidder1Id);

    // 1. Giá khởi điểm âm -> từ chối
    AuctionMessage negativeCreate = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            artItemId,
            -10_000L,
            Instant.now().minusSeconds(2).toString(),
            Instant.now().plusSeconds(60).toString()),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, negativeCreate.getType());
    assertEquals(
        AuctionMessage.ERR_INVALID_REQUEST,
        negativeCreate.getPayload().get("code").getAsString());

    // 2. Giá khởi điểm = 0 -> tạo phiên thành công
    AuctionMessage created = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            artItemId,
            0L,
            Instant.now().minusSeconds(2).toString(),
            Instant.now().plusSeconds(60).toString()),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_CREATED, created.getType());

    long auctionId = created.getPayload().get("auctionId").getAsLong();

    assertEquals(0L, created.getPayload().get("startingPrice").getAsLong());
    assertEquals(0L, created.getPayload().get("currentPrice").getAsLong());
    assertEquals("RUNNING", created.getPayload().get("status").getAsString());

    // 3. Bidder tham gia phòng và thử đặt giá 0 đồng
    // -> bị từ chối vì bước giá tối thiểu là 1 đồng
    AuctionMessage joinRespond = hung.sendAndAwait(
        AuctionMessage.joinAuction(hung.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    assertTrue(joinRespond.getPayload().get("joined").getAsBoolean());

    AuctionMessage zeroBid = hung.sendAndAwait(
        AuctionMessage.placeBid(hung.nextRequestId(), auctionId, 0L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, zeroBid.getType());
    assertFalse(zeroBid.getPayload().get("accepted").getAsBoolean());
    assertEquals(
        AuctionMessage.ERR_MINIMUM_INCREMENT_NOT_MET,
        zeroBid.getPayload().get("reasonCode").getAsString());

    // 4. Bidder đặt giá 1 đồng -> được chấp nhận và lưu thật vào SQLite
    AuctionMessage oneDollar = hung.sendAndAwait(
        AuctionMessage.placeBid(hung.nextRequestId(), auctionId, 1L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, oneDollar.getType());
    assertTrue(oneDollar.getPayload().get("accepted").getAsBoolean());
    assertEquals(1L, oneDollar.getPayload().get("currentPrice").getAsLong());

    Auction persistedAuction = auctionDao.findById(auctionId).orElseThrow();
    assertEquals(0L, persistedAuction.getStartingPrice());

    List<Bid> persistedBids = bidDao.findByAuctionId(auctionId);
    assertEquals(1, persistedBids.size());
    assertEquals(1L, persistedBids.get(0).getAmount());
  }

  /**
   * Kiểm tra tranh chấp đồng thời trên SQLite thật:
   * 2 BIDDER bắn cùng mức giá 120.000 tại cùng thời điểm -> chỉ đúng 1 người thành công.
   */
  @Test
  void concurrentBidsMaintainConsistencyOnRealSqlite() throws Exception {
    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    AuctionClient hung = newClient(new LinkedBlockingQueue<>());
    AuctionClient khanh = newClient(new LinkedBlockingQueue<>());

    assertAuthenticated(seller, "kiet_seller", "123456", sellerId);
    assertAuthenticated(hung, "hung_bidder", "123456", bidder1Id);
    assertAuthenticated(khanh, "khanh_bidder", "123456", bidder2Id);

    AuctionMessage created = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            artItemId,
            100_000L,
            Instant.now().minusSeconds(2).toString(),
            Instant.now().plusSeconds(60).toString()),
        3,
        TimeUnit.SECONDS);

    long auctionId = created.getPayload().get("auctionId").getAsLong();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch fire = new CountDownLatch(1);

    // concurrency HERE
    try {
      Future<AuctionMessage> f1 = pool.submit(() -> {
        ready.countDown();
        fire.await(3, TimeUnit.SECONDS);

        return hung.sendAndAwait(
            AuctionMessage.placeBid(hung.nextRequestId(), auctionId, 120_000L),
            3,
            TimeUnit.SECONDS);
      });

      Future<AuctionMessage> f2 = pool.submit(() -> {
        ready.countDown();
        fire.await(3, TimeUnit.SECONDS);

        return khanh.sendAndAwait(
            AuctionMessage.placeBid(khanh.nextRequestId(), auctionId, 120_000L),
            3,
            TimeUnit.SECONDS);
      });

      assertTrue(ready.await(3, TimeUnit.SECONDS));
      fire.countDown();

      boolean r1 = f1.get(5, TimeUnit.SECONDS).getPayload().get("accepted").getAsBoolean();
      boolean r2 = f2.get(5, TimeUnit.SECONDS).getPayload().get("accepted").getAsBoolean();

      assertTrue(r1 ^ r2, "Expected exactly one concurrent bid to succeed.");
      assertEquals(1, bidDao.findByAuctionId(auctionId).size());
    } finally {
      pool.shutdownNow();
    }
  }

  /**
   * Verifies that a disconnected client is automatically removed from
   * active handlers and auction subscriptions without affecting other clients.
   */
  @Test
  void disconnectAutomaticallyUnsubscribesClientAndKeepsOtherClientsActive()
      throws Exception {

    BlockingQueue<AuctionMessage> bidderAInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> bidderBInbox = new LinkedBlockingQueue<>();

    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    assertAuthenticated(seller, "kiet_seller", "123456", sellerId);

    AuctionMessage created = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            artItemId,
            100_000L,
            Instant.now().minusSeconds(2).toString(),
            Instant.now().plusSeconds(60).toString()),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_CREATED, created.getType());
    long auctionId = created.getPayload().get("auctionId").getAsLong();

    AuctionClient bidderA = newClient(bidderAInbox);
    assertAuthenticated(bidderA, "hung_bidder", "123456", bidder1Id);

    AuctionClient bidderB = newClient(bidderBInbox);
    assertAuthenticated(bidderB, "khanh_bidder", "123456", bidder2Id);

    // Both clients subscribe to the same auction.
    AuctionMessage joinA = bidderA.sendAndAwait(
        AuctionMessage.joinAuction(bidderA.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    AuctionMessage joinB = bidderB.sendAndAwait(
        AuctionMessage.joinAuction(bidderB.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    assertTrue(joinA.getPayload().get("joined").getAsBoolean());
    assertTrue(joinB.getPayload().get("joined").getAsBoolean());

    ClientHandler handlerA = awaitHandlerByUserId(bidder1Id);
    ClientHandler handlerB = awaitHandlerByUserId(bidder2Id);

    assertTrue(getActiveHandlers().contains(handlerA));
    assertTrue(getActiveHandlers().contains(handlerB));
    assertTrue(getSubscribers(auctionId).contains(handlerA));
    assertTrue(getSubscribers(auctionId).contains(handlerB));

    // Disconnect client A.
    bidderA.close();

    // Wait until A is removed from active handlers and subscriptions.
    awaitCondition(() -> {
      try {
        return !getActiveHandlers().contains(handlerA)
            && !getSubscribers(auctionId).contains(handlerA);
      } catch (Exception e) {
        throw new RuntimeException(e);
      }
    }, "Disconnected client A should be removed from server.");

    // Client B must remain active and subscribed.
    assertTrue(getActiveHandlers().contains(handlerB));
    assertTrue(getSubscribers(auctionId).contains(handlerB));

    // Verify that client B can still bid and receive realtime events.
    AuctionMessage bid = bidderB.sendAndAwait(
        AuctionMessage.placeBid(bidderB.nextRequestId(), auctionId, 120_000L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, bid.getType());
    assertTrue(bid.getPayload().get("accepted").getAsBoolean());

    AuctionMessage bidEvent = awaitEvent(
        bidderBInbox, MessageType.BID_UPDATE);

    assertNotNull(bidEvent);
    assertEquals(
        120_000L,
        bidEvent.getPayload().get("amount").getAsLong());

    assertTrue(getActiveHandlers().contains(handlerB));
    assertTrue(getSubscribers(auctionId).contains(handlerB));
  }


  /**
   * Kiểm tra AuctionScheduler tự động đóng phiên hết hạn trên SQLite
   * và broadcast AUCTION_CLOSED kèm winnerUserId cho các client đang trong phòng.
   */
  @Test
  void schedulerCloseExpiredAuctionAndBroadcasts() throws Exception {
    BlockingQueue<AuctionMessage> hungInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> khanhInbox = new LinkedBlockingQueue<>();

    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    AuctionClient hung = newClient(hungInbox);
    AuctionClient khanh = newClient(khanhInbox);

    assertAuthenticated(seller, "kiet_seller", "123456", sellerId);
    assertAuthenticated(hung, "hung_bidder", "123456", bidder1Id);
    assertAuthenticated(khanh, "khanh_bidder", "123456", bidder2Id);

    AuctionMessage created = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(),
            artItemId,
            50_000L,
            Instant.now().minusSeconds(1).toString(),
            Instant.now().plusMillis(1200).toString()),
        3,
        TimeUnit.SECONDS);
    long auctionId = created.getPayload().get("auctionId").getAsLong();

    hung.sendAndAwait(
        AuctionMessage.joinAuction(hung.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);
    khanh.sendAndAwait(
        AuctionMessage.joinAuction(khanh.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    AuctionMessage bid = hung.sendAndAwait(
        AuctionMessage.placeBid(hung.nextRequestId(), auctionId, 70_000L),
        3,
        TimeUnit.SECONDS);

    assertTrue(bid.getPayload().get("accepted").getAsBoolean());

    AuctionMessage hungClosed = awaitEvent(hungInbox, MessageType.AUCTION_CLOSED);
    AuctionMessage khanhClosed = awaitEvent(khanhInbox, MessageType.AUCTION_CLOSED);

    assertNotNull(hungClosed);
    assertNotNull(khanhClosed);
    assertEquals("FINISHED", hungClosed.getPayload().get("status").getAsString());
    assertEquals(bidder1Id, hungClosed.getPayload().get("winnerId").getAsLong());
    assertEquals(70_000L, hungClosed.getPayload().get("finalPrice").getAsLong());

    Auction persisted = auctionDao.findById(auctionId).orElseThrow();
    assertEquals(AuctionStatus.FINISHED, persisted.getStatus());
  }

  @Test
  void schedulerCloseNotificationAndWonLotsUseTheSameInstantWinner() throws Exception {
    // Pause background polling while the auction and its complete bid history are seeded.
    scheduler.close();

    BlockingQueue<AuctionMessage> firstBidderInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> secondBidderInbox = new LinkedBlockingQueue<>();
    AuctionClient firstBidder = newClient(firstBidderInbox);
    AuctionClient secondBidder = newClient(secondBidderInbox);
    assertAuthenticated(firstBidder, "hung_bidder", "123456", bidder1Id);
    assertAuthenticated(secondBidder, "khanh_bidder", "123456", bidder2Id);

    Instant now = Instant.now();
    Auction auction = new Auction(
        null,
        artItemId,
        sellerId,
        50_000L,
        now.minusSeconds(10),
        now.plusSeconds(60),
        AuctionStatus.RUNNING);
    long auctionId = auctionDao.createAuction(auction);

    Bid laterBid = new Bid(
        null,
        bidder2Id,
        auctionId,
        70_000L,
        Instant.parse("2026-01-02T10:00:00.100Z"));
    Long laterBidId = bidDao.createBid(laterBid);
    Bid earlierBid = new Bid(
        null,
        bidder1Id,
        auctionId,
        70_000L,
        Instant.parse("2026-01-02T10:00:00Z"));
    Long earlierBidId = bidDao.createBid(earlierBid);
    assertTrue(laterBidId < earlierBidId);

    firstBidder.sendAndAwait(
        AuctionMessage.joinAuction(firstBidder.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);
    secondBidder.sendAndAwait(
        AuctionMessage.joinAuction(secondBidder.nextRequestId(), auctionId),
        3,
        TimeUnit.SECONDS);

    // Finish only after both clients have subscribed and all persisted bids are loaded.
    Auction auctionToFinish = new Auction(
        auctionId,
        artItemId,
        sellerId,
        50_000L,
        now.minusSeconds(10),
        now.minusSeconds(1),
        AuctionStatus.RUNNING);
    auctionToFinish.loadBidHistory(bidDao.findByAuctionId(auctionId));
    scheduler.syncIfDue(auctionToFinish);

    AuctionMessage closed =
        awaitEvent(firstBidderInbox, MessageType.AUCTION_CLOSED);
    AuctionMessage otherClosed =
        awaitEvent(secondBidderInbox, MessageType.AUCTION_CLOSED);
    assertNotNull(closed);
    assertNotNull(otherClosed);
    assertEquals(bidder1Id, closed.getPayload().get("winnerId").getAsLong());
    assertEquals(earlierBidId, closed.getPayload().get("winningBidId").getAsLong());

    List<AuctionClient.MyWonLot> wonLots = firstBidder.listMyWonLots();
    assertEquals(List.of(auctionId), wonLots.stream()
        .map(AuctionClient.MyWonLot::auctionId).toList());
    assertEquals(70_000L, wonLots.getFirst().winningAmountVnd());
    assertEquals("2026-01-02T10:00:00Z", wonLots.getFirst().winningBidTimeUtc());
    assertTrue(secondBidder.listMyWonLots().stream()
        .noneMatch(lot -> lot.auctionId() == auctionId));
  }

  // HELPERS
  /**
   * Verifies that owner contact information is persisted through
   * the complete TCP -> Gateway -> Service -> DAO -> SQLite flow.
   */
  @Test
  void createItemPersistsOwnerContactDetailsThroughNetworkGateway()
      throws Exception {

    AuctionClient seller = newClient(new LinkedBlockingQueue<>());

    // Authenticate as the existing SELLER account.
    assertAuthenticated(seller, "kiet_seller", "123456", sellerId);

    String ownerName = "Company Contact";
    String ownerEmail = "contact@company.example";
    String ownerPhone = "0901234567";

    // Create an item through the real TCP server.
    AuctionMessage response = seller.sendAndAwait(
        AuctionMessage.createItem(
            seller.nextRequestId(),
            "Company Artwork",
            "Artwork sold on behalf of a company",
            "ART",
            "Hanoi",
            null,
            ownerName,
            ownerEmail,
            ownerPhone),
        5,
        TimeUnit.SECONDS);

    // Verify the network response.
    assertEquals(MessageType.ITEM_CREATED, response.getType());

    long createdItemId = response.getPayload().get("itemId").getAsLong();

    assertTrue(createdItemId > 0);
    assertEquals(sellerId, response.getPayload().get("ownerId").getAsLong());

    assertEquals(
        ownerName,
        response.getPayload().get("ownerName").getAsString());

    assertEquals(
        ownerEmail,
        response.getPayload().get("ownerEmail").getAsString());

    assertEquals(
        ownerPhone,
        response.getPayload().get("ownerPhone").getAsString());

    // Read the item back from the real SQLite database.
    Item persistedItem = itemDao.findById(createdItemId).orElseThrow();

    // Verify authenticated account ownership remains unchanged.
    assertEquals(sellerId, persistedItem.getOwnerId());

    // Verify all owner contact fields were actually persisted.
    assertEquals(ownerName, persistedItem.getOwnerName());
    assertEquals(ownerEmail, persistedItem.getOwnerEmail());
    assertEquals(ownerPhone, persistedItem.getOwnerPhone());
  }
  private static Connection openTestConnection(String jdbcUrl) throws SQLException {
    Connection connection = DriverManager.getConnection(jdbcUrl);
    try (Statement statement = connection.createStatement()) {
      statement.execute("PRAGMA foreign_keys = ON");
      statement.execute("PRAGMA busy_timeout = 5000");
    }
    return connection;
  }

  private AuctionClient newClient(BlockingQueue<AuctionMessage> inbox) throws IOException {
    AuctionClient client = new AuctionClient();
    openedClients.add(client);
    client.connect("127.0.0.1", server.getLocalPort(), inbox::offer);
    return client;
  }

  private AuctionMessage sessionRequest(
      AuctionClient client,
      MessageType type,
      long sessionId) {

    JsonObject payload = new JsonObject();
    payload.addProperty("sessionId", sessionId);

    return AuctionMessage.request(type, client.nextRequestId(), payload);
  }

  private void assertSessionListUpdated(
      BlockingQueue<AuctionMessage> inbox,
      long expectedSessionId) throws InterruptedException {

    AuctionMessage event = awaitEvent(inbox, MessageType.SESSION_LIST_UPDATED);

    assertNotNull(event);
    assertEquals(
        expectedSessionId,
        event.getPayload().get("sessionId").getAsLong());
  }

  private void assertNoEventWithin(
      BlockingQueue<AuctionMessage> inbox,
      MessageType unexpectedType,
      long timeoutMillis) throws InterruptedException {

    List<AuctionMessage> deferred = new ArrayList<>();
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);

    try {
      while (System.nanoTime() < deadline) {
        long remaining = deadline - System.nanoTime();
        long pollMillis = Math.max(
            1L,
            Math.min(50L, TimeUnit.NANOSECONDS.toMillis(remaining)));

        AuctionMessage message = inbox.poll(pollMillis, TimeUnit.MILLISECONDS);

        if (message == null) {
          continue;
        }

        assertFalse(
            message.getType() == unexpectedType,
            "Unexpected event received: " + unexpectedType);

        deferred.add(message);
      }
    } finally {
      inbox.addAll(deferred);
    }
  }

  private Set<ClientHandler> getSessionSubscribers(long sessionId) throws Exception {
    Field field = AuctionServer.class.getDeclaredField("sessionSubscriptions");
    field.setAccessible(true);

    @SuppressWarnings("unchecked")
    Map<Long, Set<ClientHandler>> subscriptions =
        (Map<Long, Set<ClientHandler>>) field.get(server);

    Set<ClientHandler> handlers = subscriptions.get(sessionId);
    return handlers == null ? Set.of() : Set.copyOf(handlers);
  }

  private void assertAuthenticated(
      AuctionClient client, String username, String password, long expectedUserId)
      throws Exception {
    AuctionMessage respond = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), username, password),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUTH_RESULT, respond.getType());
    assertTrue(respond.getPayload().get("authenticated").getAsBoolean());
    assertEquals(expectedUserId, respond.getPayload().get("userId").getAsLong());
  }

  private long seedUser(
      String username,
      String email,
      String phone,
      String rawPassword,
      String displayName,
      Set<Role> roles)
      throws SQLException {
    User user = new User(
        username,
        email,
        phone,
        PasswordHasher.hash(rawPassword),
        displayName,
        Instant.now(),
        true,
        roles);
    return userDao.createUser(user);
  }

  private AuctionMessage awaitEvent(
      BlockingQueue<AuctionMessage> inbox, MessageType expectedType) throws InterruptedException {
    long deadline = System.currentTimeMillis() + 5000L;
    while (System.currentTimeMillis() < deadline) {
      AuctionMessage message = inbox.poll(200, TimeUnit.MILLISECONDS);
      if (message != null && message.getType() == expectedType) {
        return message;
      }
    }
    return null;
  }

  private ClientHandler awaitHandlerByUserId(long userId) throws Exception {
    final ClientHandler[] result = new ClientHandler[1];

    awaitCondition(() -> {
      try {
        for (ClientHandler handler : getActiveHandlers()) {
          if (handler.getSession().isAuthenticated()
              && handler.getSession().getUserId() == userId) {
            result[0] = handler;
            return true;
          }
        }
        return false;
      } catch (Exception e) {
        throw new RuntimeException(e);
      }
    }, "Expected authenticated client handler was not found.");

    return result[0];
  }

  private Set<ClientHandler> getActiveHandlers() throws Exception {
    Field field = AuctionServer.class.getDeclaredField("activeHandlers");
    field.setAccessible(true);

    @SuppressWarnings("unchecked")
    Set<ClientHandler> handlers = (Set<ClientHandler>) field.get(server);

    return Set.copyOf(handlers);
  }

  private Set<ClientHandler> getSubscribers(long auctionId) throws Exception {
    Field field = AuctionServer.class.getDeclaredField("subscriptions");
    field.setAccessible(true);

    @SuppressWarnings("unchecked")
    Map<Long, Set<ClientHandler>> subscriptions =
        (Map<Long, Set<ClientHandler>>) field.get(server);

    Set<ClientHandler> handlers = subscriptions.get(auctionId);
    return handlers == null ? Set.of() : Set.copyOf(handlers);
  }

  private void awaitCondition(
      BooleanSupplier condition,
      String failureMessage) throws InterruptedException {

    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

    while (System.nanoTime() < deadline) {
      if (condition.getAsBoolean()) {
        return;
      }
      Thread.sleep(50);
    }

    assertTrue(condition.getAsBoolean(), failureMessage);
  }
}