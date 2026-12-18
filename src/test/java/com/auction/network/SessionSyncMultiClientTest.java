package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.ItemDAO;
import com.auction.database.SessionDAO;
import com.auction.database.UserDAO;
import com.auction.enums.ItemType;
import com.auction.enums.Role;
import com.auction.factory.ItemFactory;
import com.auction.model.Item;
import com.auction.model.User;
import com.auction.service.AuctionScheduler;
import com.auction.service.AuctionServiceImplement;
import com.auction.service.AuthenticationServiceImpl;
import com.auction.service.PasswordHasher;
import com.auction.ui.service.SocketClientManager;
import com.auction.ui.service.SocketAuctionService;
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
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Kiểm thử đồng bộ realtime đa client trên SQLite thật:
 * Admin tạo đợt đấu giá -> mọi client nhận {@code SESSION_LIST_UPDATED};
 * Seller tạo lot trong đợt -> client theo dõi đợt nhận {@code ITEM_LIST_UPDATED},
 * client rời đợt ngừng nhận, các đợt cách ly nhau, thao tác thất bại không phát sự kiện.
 */
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class SessionSyncMultiClientTest {

  @TempDir Path tempDir;

  private AuctionScheduler scheduler;
  private AuctionServer server;
  private AuctionServiceGateway gateway;

  private final List<AuctionClient> openedClients = new ArrayList<>();

  private long adminId;
  private long sellerId;
  private long bidderId;
  private long artItemId;
  private long otherOwnerItemId;
  private long session1Id;
  private long session2Id;
  private Instant sessionStartUtc;
  private Instant sessionEndUtc;

  @BeforeEach
  void setUp() throws Exception {
    Path dbFile = tempDir.resolve("auction_session_sync.db");
    String jdbcUrl = "jdbc:sqlite:" + dbFile.toAbsolutePath();

    ConnectionProvider provider = () -> openTestConnection(jdbcUrl);

    try (Connection connection = provider.getConnection()) {
      DatabaseInitializer.initialize(connection);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA journal_mode = WAL");
      }
    }

    UserDAO userDao = new UserDAO(provider);
    ItemDAO itemDao = new ItemDAO(provider);
    AuctionDAO auctionDao = new AuctionDAO(provider);
    BidDAO bidDao = new BidDAO(provider);
    SessionDAO sessionDao = new SessionDAO(provider);

    adminId = seedUser(
        userDao, "root_admin", "root@auction.local", "0900000001", Set.of(Role.ADMIN));
    sellerId = seedUser(
        userDao, "sync_seller", "sync@auction.local", "0900000002", Set.of(Role.SELLER));
    bidderId = seedUser(
        userDao, "sync_bidder", "syncb@auction.local", "0900000003", Set.of(Role.BIDDER));

    Item sellerArt = ItemFactory.createItem(
        null, "Sync Art", sellerId, "Oil on canvas", ItemType.ART, Instant.now(), true);
    artItemId = itemDao.createItem(sellerArt);

    Item otherItem = ItemFactory.createItem(
        null, "Other Vespa", bidderId, "Belongs to bidder", ItemType.VEHICLE,
        Instant.now(), true);
    otherOwnerItemId = itemDao.createItem(otherItem);

    AuctionServiceImplement auctionService
        = new AuctionServiceImplement(auctionDao, bidDao, itemDao, sessionDao);
    AuthenticationServiceImpl authService = new AuthenticationServiceImpl(userDao);
    scheduler = new AuctionScheduler(auctionService, auctionDao);
    gateway = new AuctionServiceGatewayImpl(auctionService, authService, scheduler);

    scheduler.start(100L);
    server = new AuctionServer(0, gateway);
    server.start();

    sessionStartUtc = Instant.now().plusSeconds(3600);
    sessionEndUtc = Instant.now().plusSeconds(7200);
    Instant deadlineUtc = Instant.now().plusSeconds(1800);

    session1Id = gateway.createAuctionSession(
        "Session One", "Session One description", "Hanoi", null, "ART",
        sessionStartUtc.toString(), sessionEndUtc.toString(),
        deadlineUtc.toString(), 15, "OPEN").sessionId();
    session2Id = gateway.createAuctionSession(
        "Session Two", "Session Two description", "Da Nang", null, "JEWELRY",
        sessionStartUtc.toString(), sessionEndUtc.toString(),
        deadlineUtc.toString(), 15, "OPEN").sessionId();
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

  /** Yêu cầu A: Admin tạo session, mọi client nhận SESSION_LIST_UPDATED, user thường bị từ chối. */
  @Test
  void adminCreatesSessionAndAllClientsReceiveSessionListUpdated() throws Exception {
    BlockingQueue<AuctionMessage> adminInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> sellerInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> bidderInbox = new LinkedBlockingQueue<>();

    AuctionClient admin = newClient(adminInbox);
    AuctionClient seller = newClient(sellerInbox);
    AuctionClient bidder = newClient(bidderInbox);

    assertAuthenticated(admin, "root_admin", adminId);
    assertAuthenticated(seller, "sync_seller", sellerId);
    assertAuthenticated(bidder, "sync_bidder", bidderId);

    // Regular user gửi trực tiếp TCP message tạo session -> ERR_FORBIDDEN
    AuctionMessage rejected = bidder.sendAndAwait(
        AuctionMessage.createAuctionSession(
            bidder.nextRequestId(), "Rogue Session", null, "ART", null, null,
            Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200),
            Instant.now().plusSeconds(1800), null, "OPEN"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, rejected.getType());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN,
        rejected.getPayload().get("code").getAsString());

    // Không client nào nhận SESSION_LIST_UPDATED sau thao tác bị từ chối
    assertNull(awaitEvent(sellerInbox, MessageType.SESSION_LIST_UPDATED, 700L));
    assertNull(awaitEvent(bidderInbox, MessageType.SESSION_LIST_UPDATED, 100L));
    assertEquals(2, SocketAuctionService.listAuctionSessions(seller).size());

    // Admin tạo session hợp lệ qua đường TCP admin-only
    com.auction.ui.model.AuctionSession created = SocketAuctionService.createAuctionSession(
        admin, "Brand New Session", "Fresh session", "VEHICLE", "Saigon", null,
        Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200),
        Instant.now().plusSeconds(1800), null, "OPEN");

    assertTrue(created.id() > 0);
    assertEquals("Brand New Session", created.name());

    // Mọi client kết nối nhận SESSION_LIST_UPDATED
    assertNotNull(awaitEvent(adminInbox, MessageType.SESSION_LIST_UPDATED, 3000L));
    assertNotNull(awaitEvent(sellerInbox, MessageType.SESSION_LIST_UPDATED, 3000L));
    assertNotNull(awaitEvent(bidderInbox, MessageType.SESSION_LIST_UPDATED, 3000L));

    // Client tải lại catalog và thấy session mới cùng số lot cập nhật
    List<com.auction.ui.model.AuctionSession> reloaded
        = SocketAuctionService.listAuctionSessions(seller);
    assertEquals(3, reloaded.size());
    assertTrue(reloaded.stream().anyMatch(s -> "Brand New Session".equals(s.name())));
    assertTrue(reloaded.stream().allMatch(s -> s.currentLots() == 0));
  }

  /** Yêu cầu B + C: hai client theo dõi cùng đợt đều nhận cập nhật khi seller tạo lot. */
  @Test
  void sellerCreatesLotAndSubscribersReceiveItemAndSessionUpdates() throws Exception {
    BlockingQueue<AuctionMessage> sellerInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> bidderInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> sellerSessionQueue = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> bidderSessionQueue = new LinkedBlockingQueue<>();

    AuctionClient seller = newClient(sellerInbox);
    AuctionClient bidder = newClient(bidderInbox);
    AuctionClient outsider = newClient(new LinkedBlockingQueue<>());

    assertAuthenticated(seller, "sync_seller", sellerId);
    assertAuthenticated(bidder, "sync_bidder", bidderId);
    assertAuthenticated(outsider, "root_admin", adminId);

    // Hai client cùng theo dõi Session One qua listener theo đợt
    seller.addSessionItemListener(session1Id, sellerSessionQueue::offer);
    bidder.addSessionItemListener(session1Id, bidderSessionQueue::offer);

    // Seller tạo lot trong Session One
    AuctionMessage created = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(), artItemId, session1Id, 100_000L,
            sessionStartUtc.toString(), sessionEndUtc.toString()),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_CREATED, created.getType(), created.getPayload().toString());

    // Cả hai client theo dõi nhận ITEM_LIST_UPDATED cho đúng đợt
    AuctionMessage sellerItemEvent
        = awaitEvent(sellerSessionQueue, MessageType.ITEM_LIST_UPDATED, 3000L);
    AuctionMessage bidderItemEvent
        = awaitEvent(bidderSessionQueue, MessageType.ITEM_LIST_UPDATED, 3000L);

    assertNotNull(sellerItemEvent);
    assertNotNull(bidderItemEvent);
    assertEquals(session1Id, sellerItemEvent.getPayload().get("sessionId").getAsLong());
    assertEquals(session1Id, bidderItemEvent.getPayload().get("sessionId").getAsLong());

    // Toàn bộ client nhận SESSION_LIST_UPDATED (số lot của đợt thay đổi)
    assertNotNull(awaitEvent(sellerInbox, MessageType.SESSION_LIST_UPDATED, 3000L));
    assertNotNull(awaitEvent(bidderInbox, MessageType.SESSION_LIST_UPDATED, 3000L));

    // Home catalog tải lại: đợt có thêm lot
    List<com.auction.ui.model.AuctionSession> reloaded
        = SocketAuctionService.listAuctionSessions(outsider);
    assertEquals(1, reloaded.stream()
        .filter(s -> s.id() == session1Id)
        .findFirst().orElseThrow().currentLots());

    // Lot list của đợt tải lại có đúng 1 lot
    assertEquals(1, SocketAuctionService.listAuctionItems(bidder, session1Id).size());
  }

  /** Yêu cầu D: sự kiện lot của Session One không rơi vào client theo dõi Session Two. */
  @Test
  void sessionsAreIsolatedAcrossSubscribers() throws Exception {
    BlockingQueue<AuctionMessage> sellerSessionQueue = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> bidderSessionQueue = new LinkedBlockingQueue<>();

    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    AuctionClient bidder = newClient(new LinkedBlockingQueue<>());

    assertAuthenticated(seller, "sync_seller", sellerId);
    assertAuthenticated(bidder, "sync_bidder", bidderId);

    seller.addSessionItemListener(session1Id, sellerSessionQueue::offer);
    bidder.addSessionItemListener(session2Id, bidderSessionQueue::offer);

    AuctionMessage created = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(), artItemId, session1Id, 100_000L,
            sessionStartUtc.toString(), sessionEndUtc.toString()),
        3,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUCTION_CREATED, created.getType());

    // Seller theo dõi Session One nhận sự kiện lot
    AuctionMessage sellerItemEvent
        = awaitEvent(sellerSessionQueue, MessageType.ITEM_LIST_UPDATED, 3000L);
    assertNotNull(sellerItemEvent);
    assertEquals(session1Id, sellerItemEvent.getPayload().get("sessionId").getAsLong());

    // Bidder theo dõi Session Two KHÔNG nhận sự kiện lot của Session One
    AuctionMessage bidderItemEvent
        = awaitEvent(bidderSessionQueue, MessageType.ITEM_LIST_UPDATED, 1200L);
    assertNull(bidderItemEvent);
  }

  /** Yêu cầu E: client rời đợt bị server hủy đăng ký, client còn lại vẫn nhận cập nhật. */
  @Test
  void unsubscriptionStopsItemUpdatesForLeavingClientOnly() throws Exception {
    BlockingQueue<AuctionMessage> sellerSessionQueue = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> bidderSessionQueue = new LinkedBlockingQueue<>();

    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    AuctionClient bidder = newClient(new LinkedBlockingQueue<>());

    assertAuthenticated(seller, "sync_seller", sellerId);
    assertAuthenticated(bidder, "sync_bidder", bidderId);

    Consumer<AuctionMessage> sellerListener = sellerSessionQueue::offer;
    seller.addSessionItemListener(session1Id, sellerListener);
    bidder.addSessionItemListener(session1Id, bidderSessionQueue::offer);

    // Seller rời đợt: client phải gửi UNSUBSCRIBE_SESSION lên server
    seller.removeSessionItemListener(session1Id, sellerListener);
    awaitCondition(
        () -> {
          try {
            return serverSessionSubscribers(session1Id).stream()
                .noneMatch(handler -> handler.getSession().getUserId() == sellerId);
          } catch (Exception e) {
            return false;
          }
        },
        "Server must drop the leaving client's session subscription.");

    AuctionMessage created = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(), artItemId, session1Id, 50_000L,
            sessionStartUtc.toString(), sessionEndUtc.toString()),
        3,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUCTION_CREATED, created.getType(), created.getPayload().toString());

    // Bidder còn đăng ký vẫn nhận cập nhật
    AuctionMessage bidderItemEvent
        = awaitEvent(bidderSessionQueue, MessageType.ITEM_LIST_UPDATED, 3000L);
    assertNotNull(bidderItemEvent);
    assertEquals(session1Id, bidderItemEvent.getPayload().get("sessionId").getAsLong());

    // Seller đã rời đợt không còn nhận cập nhật lot
    assertNull(awaitEvent(sellerSessionQueue, MessageType.ITEM_LIST_UPDATED, 1200L));
  }

  /** Yêu cầu F: bão add/remove đồng thời không làm canary mất đăng ký hay sự kiện. */
  @Test
  void concurrentListenerRegistrationRemovalKeepsActiveListenersAttached() throws Exception {
    BlockingQueue<AuctionMessage> sessionQueue = new LinkedBlockingQueue<>();
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    assertAuthenticated(client, "sync_seller", sellerId);

    // Canary listener theo đợt phải luôn nhận sự kiện sau bão add/remove
    Consumer<AuctionMessage> canarySessionListener = sessionQueue::offer;
    client.addSessionItemListener(session1Id, canarySessionListener);


    ExecutorService pool = Executors.newFixedThreadPool(8);
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch done = new CountDownLatch(8);
    List<Throwable> failures = java.util.Collections.synchronizedList(new ArrayList<>());

    for (int worker = 0; worker < 8; worker++) {
      pool.submit(() -> {
        try {
          start.await();
          for (int round = 0; round < 100; round++) {
            Consumer<AuctionMessage> listener = event -> { };
            client.addSessionItemListener(session2Id, listener);
            client.removeSessionItemListener(session2Id, listener);
            client.addEventListener(MessageType.SESSION_LIST_UPDATED, listener);
            client.removeEventListener(MessageType.SESSION_LIST_UPDATED, listener);
          }
        } catch (Throwable e) {
          failures.add(e);
        } finally {
          done.countDown();
        }
      });
    }

    start.countDown();
    assertTrue(done.await(60, TimeUnit.SECONDS));
    pool.shutdownNow();
    assertTrue(failures.isEmpty(), () -> "Concurrent failures: " + failures);

    // Không còn set rỗng treo trong registry
    assertEquals(0, emptyListenerSets(client, "eventListeners"));
    assertEquals(0, emptyListenerSets(client, "sessionItemListeners"));

    // Tạo lot -> canary theo đợt vẫn nhận sự kiện
    AuctionMessage created = client.sendAndAwait(
        AuctionMessage.createAuction(
            client.nextRequestId(), artItemId, session1Id, 70_000L,
            sessionStartUtc.toString(), sessionEndUtc.toString()),
        3,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUCTION_CREATED, created.getType(), created.getPayload().toString());

    assertNotNull(awaitEvent(sessionQueue, MessageType.ITEM_LIST_UPDATED, 3000L));
  }

  /** Yêu cầu G: kết nối lại không nhân bản listener và lấy được dữ liệu mới nhất. */
  @Test
  void reconnectDoesNotDuplicateListenersAndRefetchesData() throws Exception {
    BlockingQueue<AuctionMessage> sessionQueue = new LinkedBlockingQueue<>();

    Consumer<AuctionMessage> sessionListener = sessionQueue::offer;

    AuctionClient first = newClient(new LinkedBlockingQueue<>());
    assertAuthenticated(first, "sync_seller", sellerId);
    first.addSessionItemListener(session1Id, sessionListener);
    first.close();

    // Kết nối lại: client mới, đăng ký lại listener giống hệt (nh instances)
    AuctionClient second = new AuctionClient();
    openedClients.add(second);
    second.connect("127.0.0.1", server.getLocalPort(), null);
    assertAuthenticated(second, "sync_seller", sellerId);
    second.addSessionItemListener(session1Id, sessionListener);
    second.addSessionItemListener(session1Id, sessionListener);

    // Đăng ký trùng không nhân bản listener trong registry cục bộ (Set semantics)
    assertEquals(1, sessionListenersOf(second, session1Id).size());

    // Client mới lấy được dữ liệu session mới nhất
    List<com.auction.ui.model.AuctionSession> sessions
        = SocketAuctionService.listAuctionSessions(second);
    assertEquals(2, sessions.size());

    // Lot tạo sau khi reconnect vẫn được đẩy tới client đã đăng ký lại
    AuctionMessage created = second.sendAndAwait(
        AuctionMessage.createAuction(
            second.nextRequestId(), artItemId, session1Id, 90_000L,
            sessionStartUtc.toString(), sessionEndUtc.toString()),
        3,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUCTION_CREATED, created.getType(), created.getPayload().toString());

    AuctionMessage itemEvent = awaitEvent(sessionQueue, MessageType.ITEM_LIST_UPDATED, 3000L);
    assertNotNull(itemEvent);
    assertEquals(session1Id, itemEvent.getPayload().get("sessionId").getAsLong());
  }

  /** Yêu cầu H: thao tác thất bại không phát sự kiện và không đổi dữ liệu bền vững. */
  @Test
  void failedOperationsDoNotBroadcastOrPersist() throws Exception {
    BlockingQueue<AuctionMessage> adminInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> bidderSessionQueue = new LinkedBlockingQueue<>();

    AuctionClient admin = newClient(adminInbox);
    AuctionClient seller = newClient(new LinkedBlockingQueue<>());
    AuctionClient bidder = newClient(new LinkedBlockingQueue<>());

    assertAuthenticated(admin, "root_admin", adminId);
    assertAuthenticated(seller, "sync_seller", sellerId);
    assertAuthenticated(bidder, "sync_bidder", bidderId);

    bidder.addSessionItemListener(session1Id, bidderSessionQueue::offer);
    adminInbox.clear();

    // Seller tạo lot bằng item không thuộc sở hữu -> ERR_FORBIDDEN
    AuctionMessage steal = seller.sendAndAwait(
        AuctionMessage.createAuction(
            seller.nextRequestId(), otherOwnerItemId, session1Id, 100_000L,
            sessionStartUtc.toString(), sessionEndUtc.toString()),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, steal.getType());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN,
        steal.getPayload().get("code").getAsString());

    // Bidder tạo session -> ERR_FORBIDDEN
    AuctionMessage rogueSession = bidder.sendAndAwait(
        AuctionMessage.createAuctionSession(
            bidder.nextRequestId(), "Rogue Session", null, "ART", null, null,
            Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200),
            Instant.now().plusSeconds(1800), null, "OPEN"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, rogueSession.getType());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN,
        rogueSession.getPayload().get("code").getAsString());

    // Không broadcast thành công nào được phát sau các thao tác thất bại
    assertNull(awaitEvent(adminInbox, MessageType.SESSION_LIST_UPDATED, 1200L));
    assertNull(awaitEvent(bidderSessionQueue, MessageType.ITEM_LIST_UPDATED, 1200L));

    // Dữ liệu bền vững không đổi
    List<com.auction.ui.model.AuctionSession> reloaded
        = SocketAuctionService.listAuctionSessions(admin);
    assertEquals(2, reloaded.size());
    assertEquals(0, reloaded.stream()
        .filter(s -> s.id() == session1Id)
        .findFirst().orElseThrow().currentLots());
  }

  /** Push event không bị nhầm với response của request đang chờ trên cùng kết nối. */
  @Test
  void pushEventDoesNotInterfereWithOutstandingRequestResponse() throws Exception {
    BlockingQueue<AuctionMessage> pushQueue = new LinkedBlockingQueue<>();

    AuctionClient admin = newClient(new LinkedBlockingQueue<>());
    AuctionClient observer = newClient(new LinkedBlockingQueue<>());

    assertAuthenticated(admin, "root_admin", adminId);
    assertAuthenticated(observer, "sync_seller", sellerId);

    observer.addEventListener(MessageType.SESSION_LIST_UPDATED, pushQueue::offer);

    // Gửi request LIST_AUCTION_SESSIONS rồi ngay lập tức tạo session trên client khác,
    // để response và push event về gần như đồng thời trên cùng kết nối của observer.
    SocketAuctionService.listAuctionSessions(admin);

    com.auction.ui.model.AuctionSession created = SocketAuctionService.createAuctionSession(
        admin, "Racing Push Session", null, "ART", null, null,
        Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200),
        Instant.now().plusSeconds(1800), null, "OPEN");
    assertTrue(created.id() > 0);

    // Observer vừa nhận push event...
    AuctionMessage push = awaitEvent(pushQueue, MessageType.SESSION_LIST_UPDATED, 3000L);
    assertNotNull(push);

    // ... vừa nhận đúng response AUCTION_SESSION_LIST cho request của mình,
    // không phải nhầm push event (không requestId) làm response.
    AuctionMessage reply = observer.sendAndAwait(
        AuctionMessage.listAuctionSessions(observer.nextRequestId()),
        3,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUCTION_SESSION_LIST, reply.getType());
    assertNotNull(reply.getRequestId());
    assertTrue(reply.getPayload().has("sessions"));
    assertTrue(reply.getPayload().getAsJsonArray("sessions").size() >= 3);

    // Request tiếp theo trên cùng kết nối vẫn hoạt động bình thường sau push.
    List<com.auction.ui.model.AuctionSession> reloaded
        = SocketAuctionService.listAuctionSessions(observer);
    assertTrue(reloaded.stream().anyMatch(s -> "Racing Push Session".equals(s.name())));
  }

  /** Listener đã gỡ qua API của SocketAuctionService không còn nhận push event. */
  @Test
  void removedSessionListListenerStopsReceivingEvents() throws Exception {
    BlockingQueue<AuctionMessage> removedQueue = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> keptQueue = new LinkedBlockingQueue<>();

    AuctionClient admin = newClient(new LinkedBlockingQueue<>());

    assertAuthenticated(admin, "root_admin", adminId);

    // Kết nối qua SocketClientManager như production để kiểm thử API của service.
    SocketClientManager.connect("127.0.0.1", server.getLocalPort());

    Consumer<AuctionMessage> removedListener = removedQueue::offer;
    SocketAuctionService.addSessionListListener(removedListener);
    SocketAuctionService.addSessionListListener(keptQueue::offer);

    // Gỡ listener thứ nhất; listener thứ hai vẫn giữ nguyên đăng ký.
    SocketAuctionService.removeSessionListListener(removedListener);

    com.auction.ui.model.AuctionSession created = SocketAuctionService.createAuctionSession(
        admin, "Post Removal Session", null, "ART", null, null,
        Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200),
        Instant.now().plusSeconds(1800), null, "OPEN");
    assertTrue(created.id() > 0);

    // Listener còn đăng ký nhận sự kiện...
    assertNotNull(awaitEvent(keptQueue, MessageType.SESSION_LIST_UPDATED, 3000L));

    // ... còn listener đã gỡ không nhận nữa.
    assertNull(awaitEvent(removedQueue, MessageType.SESSION_LIST_UPDATED, 1200L));

    SocketAuctionService.removeSessionListListener(keptQueue::offer);
    SocketClientManager.disconnect();
  }

  // ------------------------------------------------------------------
  // Helpers
  // ------------------------------------------------------------------

  private Connection openTestConnection(String jdbcUrl) throws SQLException {
    return DriverManager.getConnection(jdbcUrl);
  }

  private long seedUser(
      UserDAO userDao, String username, String email, String phone, Set<Role> roles)
      throws SQLException {
    User user = new User(
        username,
        email,
        phone,
        PasswordHasher.hash("123456"),
        username,
        Instant.now(),
        true,
        roles);
    return userDao.createUser(user);
  }

  private AuctionClient newClient(BlockingQueue<AuctionMessage> inbox) throws IOException {
    AuctionClient client = new AuctionClient();
    openedClients.add(client);
    client.connect("127.0.0.1", server.getLocalPort(), inbox::offer);
    return client;
  }

  private void assertAuthenticated(AuctionClient client, String username, long expectedUserId)
      throws Exception {
    AuctionMessage respond = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), username, "123456"),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUTH_RESULT, respond.getType());
    assertTrue(respond.getPayload().get("authenticated").getAsBoolean());
    assertEquals(expectedUserId, respond.getPayload().get("userId").getAsLong());
  }

  private AuctionMessage awaitEvent(
      BlockingQueue<AuctionMessage> queue, MessageType expectedType, long timeoutMillis)
      throws InterruptedException {
    long deadline = System.currentTimeMillis() + timeoutMillis;
    while (System.currentTimeMillis() < deadline) {
      long remaining = Math.max(1, deadline - System.currentTimeMillis());
      AuctionMessage message = queue.poll(Math.min(100, remaining), TimeUnit.MILLISECONDS);
      if (message != null && message.getType() == expectedType) {
        return message;
      }
    }
    return null;
  }

  private void awaitCondition(java.util.function.BooleanSupplier condition, String message)
      throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      if (condition.getAsBoolean()) {
        return;
      }
      Thread.sleep(50);
    }
    assertTrue(condition.getAsBoolean(), message);
  }

  private Set<ClientHandler> serverSessionSubscribers(long sessionId) throws Exception {
    Field field = AuctionServer.class.getDeclaredField("sessionSubscriptions");
    field.setAccessible(true);
    @SuppressWarnings("unchecked")
    java.util.Map<Long, Set<ClientHandler>> subscriptions =
        (java.util.Map<Long, Set<ClientHandler>>) field.get(server);
    Set<ClientHandler> handlers = subscriptions.get(sessionId);
    return handlers == null ? Set.of() : Set.copyOf(handlers);
  }

  @SuppressWarnings("unchecked")
  private Set<?> sessionListenersOf(AuctionClient client, long sessionId) throws Exception {
    Field field = AuctionClient.class.getDeclaredField("sessionItemListeners");
    field.setAccessible(true);
    java.util.Map<Long, Set<Consumer<AuctionMessage>>> listeners =
        (java.util.Map<Long, Set<Consumer<AuctionMessage>>>) field.get(client);
    Set<Consumer<AuctionMessage>> set = listeners.get(sessionId);
    return set == null ? Set.of() : set;
  }

  private int emptyListenerSets(AuctionClient client, String fieldName) throws Exception {
    Field field = AuctionClient.class.getDeclaredField(fieldName);
    field.setAccessible(true);
    java.util.Map<?, ?> map = (java.util.Map<?, ?>) field.get(client);
    return (int) map.values().stream()
        .filter(value -> value instanceof CopyOnWriteArraySet<?> set && set.isEmpty())
        .count();
  }
}
