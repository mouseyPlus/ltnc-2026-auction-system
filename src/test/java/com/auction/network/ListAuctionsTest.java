package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertNull;

import com.auction.database.FavoriteDAO;
import com.auction.database.ItemMediaDAO;
import com.auction.database.ListingSubmissionDAO;
import com.auction.database.MediaDAO;
import com.auction.database.SessionDAO;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.auction.model.Item;
import com.auction.enums.Role;
import com.auction.model.User;
import com.auction.service.AuctionScheduler;
import com.auction.service.AuctionService;
import com.auction.service.AuctionServiceImplement;
import com.auction.service.AuthenticationService;
import com.auction.service.AuthenticationServiceImpl;
import com.auction.service.PasswordHasher;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Kiểm thử tích hợp End-to-End cho luồng {@code LIST_AUCTIONS -> AUCTION_LIST} trên SQLite thật:
 * SQLite -> DAO -> Service -> Scheduler -> Gateway -> AuctionServer -> AuctionClient.
 */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
public class ListAuctionsTest {
  private static final String DEFAULT_PASSWORD = "imStuckBr0ther@@";

  @TempDir
  Path tempDir;

  private UserDAO userDao;
  private ItemDAO itemDao;
  private AuctionDAO auctionDao;
  private BidDAO bidDao;

  private AuctionScheduler scheduler;
  private AuctionServer server;

  private final List<AuctionClient> openedClients = new CopyOnWriteArrayList<>();

  @BeforeEach
  void setUp() throws Exception {
    Path dbFile = tempDir.resolve("auction_list_integration.db");
    String jdbcUrl = "jdbc:sqlite:" + dbFile.toAbsolutePath();

    ConnectionProvider provider = () -> openTestConnection(jdbcUrl);

    try (Connection connection = provider.getConnection()) {
      DatabaseInitializer.initialize(connection);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA journal_mode = WAL");
      }
    }

    userDao = new UserDAO(provider);
    itemDao = new ItemDAO(provider);
    auctionDao = new AuctionDAO(provider);
    bidDao = new BidDAO(provider);

    AuthenticationService authService = new AuthenticationServiceImpl(userDao);

    SessionDAO sessionDao = new SessionDAO(provider);
    FavoriteDAO favoriteDao = new FavoriteDAO(provider);
    MediaDAO mediaDao = new MediaDAO(provider);
    ItemMediaDAO itemMediaDao = new ItemMediaDAO(provider);
    ListingSubmissionDAO listingSubmissionDao = new ListingSubmissionDAO();
    AuctionService auctionService = new AuctionServiceImplement(
        auctionDao,
        bidDao,
        itemDao,
        sessionDao,
        favoriteDao,
        provider,
        mediaDao,
        itemMediaDao,
        listingSubmissionDao
    );
    scheduler = new AuctionScheduler(auctionService, auctionDao);
    AuctionServiceGateway gateway
        = new AuctionServiceGatewayImpl(auctionService, authService, scheduler);

    scheduler.start(100L);
    server = new AuctionServer(0, gateway);
    server.start();

    assertTrue(server.isRunning());
  }

  @AfterEach
  void tearDown() throws Exception {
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
   * Kiểm tra khi cơ sở dữ liệu chưa có phiên nào, {@code AUCTION_LIST} trả về mảng rỗng {@code []}.
   */
  @Test
  void listAuctions_returnsEmptyArrayWhenDbHasNoAuctions() throws Exception {
    long viewerId = seedUser(
        "empty_viewer",
        "empty@auction.local",
        "0902000001",
        DEFAULT_PASSWORD,
        "Empty Viewer",
        Set.of(Role.BIDDER));

    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    assertAuthenticated(client, "empty_viewer", DEFAULT_PASSWORD, viewerId);

    String requestId = client.nextRequestId();
    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.listAuctions(requestId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_LIST, response.getType());
    assertEquals(requestId, response.getRequestId());

    JsonArray auctions = response.getPayload().getAsJsonArray("auctions");
    assertNotNull(auctions);
    assertEquals(0, auctions.size());
  }

  /**
   * Kiểm tra {@code LIST_AUCTIONS} trả về đủ 14 trường gồm {@code location}, {@code imagePath},
   * thống kê lượt đặt giá thật và xử lý đúng các trường cho phép {@code null}.
   */
  @Test
  void listAuctions_returnsAll16Fields() throws Exception {
    // 1 SELLER, 2 BIDDERS
    long sellerId = seedUser(
        "kiettt2two",
        "chutuankiet12t@gmail.com",
        "0334336340",
        DEFAULT_PASSWORD,
        "Chu Tuan Kiet",
        Set.of(Role.SELLER));
    long bidder1Id = seedUser(
        "mouseyPlus",
        "mousey@gmail.com",
        "0902000011",
        DEFAULT_PASSWORD,
        "Vu Viet Hung",
        Set.of(Role.BIDDER));
    long bidder2Id = seedUser(
        "novaprospekt1d",
        "tuankhanhclub@gmail.com",
        "0999899899",
        DEFAULT_PASSWORD,
        "Nguyen Tuan Khanh",
        Set.of(Role.BIDDER));

    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    // 1. Phiên RUNNING có đầy đủ location, imagePath
    long fullItemId = seedItem(
        "Magnificent Jewels",
        sellerId,
        "Diamond Necklace",
        ItemType.JEWELRY,
        "Hanoi",
        "/com/auction/image/auctions/jewel1.jpg");

    Instant runningStart = now.minus(1, ChronoUnit.HOURS);
    Instant runningEnd = now.plus(3, ChronoUnit.HOURS);
    long runningAuctionId = auctionDao.createAuction(
        new Auction(
            null,
            fullItemId,
            sellerId,
            5_000_000L,
            runningStart,
            runningEnd,
            AuctionStatus.RUNNING));

    // 2. Phiên OPEN có location = null, imagePath = null và chưa có lượt đặt giá nào
    long nullItemId = seedItem(
        "Classic Scooter",
        sellerId,
        "No image or location yet",
        ItemType.VEHICLE,
        null,
        null);

    Instant openStart = now.plus(2, ChronoUnit.DAYS);
    Instant openEnd = now.plus(4, ChronoUnit.DAYS);

    long openAuctionId = auctionDao.createAuction(
        new Auction(
            null,
            nullItemId,
            sellerId,
            2_000_000L,
            openStart,
            openEnd,
            AuctionStatus.OPEN));

    // Cho 2 bidder đặt giá thật qua PLACE_BID để đồng bộ hoàn toàn giữa SQLite và auctionCache
    AuctionClient bidder1 = newClient(new LinkedBlockingQueue<>());
    AuctionClient bidder2 = newClient(new LinkedBlockingQueue<>());

    assertAuthenticated(bidder1, "mouseyPlus", DEFAULT_PASSWORD, bidder1Id);
    assertAuthenticated(bidder2, "novaprospekt1d", DEFAULT_PASSWORD, bidder2Id);

    AuctionMessage bid1 = bidder1.sendAndAwait(
        AuctionMessage.placeBid(bidder1.nextRequestId(), runningAuctionId, 5_500_000L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, bid1.getType());
    assertTrue(bid1.getPayload().get("accepted").getAsBoolean());

    AuctionMessage bid2 = bidder2.sendAndAwait(
        AuctionMessage.placeBid(bidder2.nextRequestId(), runningAuctionId, 7_500_000L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.BID_RESULT, bid2.getType());
    assertTrue(bid2.getPayload().get("accepted").getAsBoolean());

    // Gửi LIST_AUCTIONS và đối chiếu đủ 14 trường của cả 2 phiên
    String requestId = bidder1.nextRequestId();
    AuctionMessage response = bidder1.sendAndAwait(
        AuctionMessage.listAuctions(requestId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_LIST, response.getType());
    assertEquals(requestId, response.getRequestId());

    JsonArray auctions = response.getPayload().getAsJsonArray("auctions");
    assertNotNull(auctions);
    assertEquals(2, auctions.size());

    JsonObject first = auctions.get(0).getAsJsonObject();
    // Phiên 1 oh my god....
    assertEquals(runningAuctionId, first.get("auctionId").getAsLong());
    assertEquals(fullItemId, first.get("itemId").getAsLong());
    assertEquals("Magnificent Jewels", first.get("itemName").getAsString());
    assertEquals(ItemType.JEWELRY.name(), first.get("category").getAsString());
    assertEquals("Hanoi", first.get("location").getAsString());
    assertEquals("/com/auction/image/auctions/jewel1.jpg", first.get("imagePath").getAsString());
    assertEquals(sellerId, first.get("sellerId").getAsLong());
    assertEquals(5_000_000L, first.get("startingPrice").getAsLong());
    assertEquals(7_500_000L, first.get("currentPrice").getAsLong());
    assertEquals(AuctionStatus.RUNNING.name(), first.get("status").getAsString());
    assertEquals(runningStart.toString(), first.get("startTimeUtc").getAsString());
    assertEquals(runningEnd.toString(), first.get("endTimeUtc").getAsString());
    assertEquals(2, first.get("bidCount").getAsInt());
    assertEquals(bidder2Id, first.get("highestBidderId").getAsLong());
    assertNullOrAbsent(first, "sessionId");
    assertNullOrAbsent(first, "coverMediaId");
    // Phiên 2 OH MA GAWD
    JsonObject second = auctions.get(1).getAsJsonObject();
    assertEquals(openAuctionId, second.get("auctionId").getAsLong());
    assertEquals(nullItemId, second.get("itemId").getAsLong());
    assertEquals("Classic Scooter", second.get("itemName").getAsString());
    assertEquals(ItemType.VEHICLE.name(), second.get("category").getAsString());
    assertNullOrAbsent(second, "location");
    assertNullOrAbsent(second, "imagePath");
    assertEquals(sellerId, second.get("sellerId").getAsLong());
    assertEquals(2_000_000L, second.get("startingPrice").getAsLong());
    assertEquals(2_000_000L, second.get("currentPrice").getAsLong());
    assertEquals(AuctionStatus.OPEN.name(), second.get("status").getAsString());
    assertEquals(openStart.toString(), second.get("startTimeUtc").getAsString());
    assertEquals(openEnd.toString(), second.get("endTimeUtc").getAsString());
    assertEquals(0, second.get("bidCount").getAsInt());
    assertNullOrAbsent(second, "highestBidderId");
    assertNullOrAbsent(second, "sessionId");
    assertNullOrAbsent(second, "coverMediaId");
  }


  @Test
  void listAuctions_returnsCoverMediaIdFromGallery() throws Exception {
    long sellerId = seedUser(
        "gallery_seller",
        "gallery@auction.local",
        "0902000201",
        DEFAULT_PASSWORD,
        "Gallery Seller",
        Set.of(Role.SELLER));

    long viewerId = seedUser(
        "gallery_viewer",
        "galleryviewer@auction.local",
        "0902000202",
        DEFAULT_PASSWORD,
        "Gallery Viewer",
        Set.of(Role.BIDDER));

    long itemId = seedItem(
        "Gallery Test Item",
        sellerId,
        "Item with a real media gallery",
        ItemType.JEWELRY,
        "Hanoi",
        null);

    // Tạo 3 media record hợp lệ trong SQLite.
    long media1 = seedReadyMedia(sellerId);
    long media2 = seedReadyMedia(sellerId);
    long media3 = seedReadyMedia(sellerId);

    // Media thứ hai được chọn làm ảnh cover.
    long expectedCoverMediaId = media2;

    ItemMediaDAO itemMediaDao = new ItemMediaDAO(
        () -> openTestConnection(
            "jdbc:sqlite:" + tempDir.resolve("auction_list_integration.db")
                .toAbsolutePath()));

    try (Connection connection = DriverManager.getConnection(
        "jdbc:sqlite:" + tempDir.resolve("auction_list_integration.db")
            .toAbsolutePath())) {

      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA foreign_keys = ON");
      }

      connection.setAutoCommit(false);

      itemMediaDao.insertOrderedGallery(
          connection,
          itemId,
          List.of(media1, media2, media3),
          expectedCoverMediaId
      );

      connection.commit();
    }

    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    long auctionId = auctionDao.createAuction(
        new Auction(
            null,
            itemId,
            sellerId,
            5_000_000L,
            now.minus(1, ChronoUnit.HOURS),
            now.plus(3, ChronoUnit.HOURS),
            AuctionStatus.RUNNING
        )
    );

    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    assertAuthenticated(
        client,
        "gallery_viewer",
        DEFAULT_PASSWORD,
        viewerId
    );

    String requestId = client.nextRequestId();

    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.listAuctions(requestId),
        3,
        TimeUnit.SECONDS
    );

    assertEquals(MessageType.AUCTION_LIST, response.getType());
    assertEquals(requestId, response.getRequestId());

    JsonArray auctions = response.getPayload().getAsJsonArray("auctions");
    assertNotNull(auctions);
    assertEquals(1, auctions.size());

    JsonObject card = auctions.get(0).getAsJsonObject();
    assertEquals(auctionId, card.get("auctionId").getAsLong());
    assertEquals(
        expectedCoverMediaId,
        card.get("coverMediaId").getAsLong()
    );
    assertNullOrAbsent(card, "sessionId");
  }

  /**
   * Kiểm tra client chưa đăng nhập gửi {@code LIST_AUCTIONS} được chấp nhận,
   * nhưng nếu chính client đó gửi {@code PLACE_BID} thì bị từ chối và nhận về
   * {@code ERR_UNAUTHENTICATED}.
   */
  @Test
  void listAuctions_allowsUnauthenticatedGuestClient() throws Exception {
    long sellerId = seedUser(
        "kiettt2two",
        "kiettt2two@gmail.com",
        "0903000001",
        DEFAULT_PASSWORD,
        "Guest View Seller",
        Set.of(Role.SELLER));

    long itemId = seedItem(
        "Public Gallery Piece",
        sellerId,
        "Visible to unauthenticated guests",
        ItemType.ART,
        "Hanoi",
        "/com/auction/image/auctions/art1.jpg");

    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    long auctionId = auctionDao.createAuction(
        new Auction(
            null,
            itemId,
            sellerId,
            3_000_000L,
            now.minus(1, ChronoUnit.HOURS),
            now.plus(2, ChronoUnit.HOURS),
            AuctionStatus.RUNNING));

    // Khách mở kết nối mới và KHÔNG gọi AUTHENTICATE
    AuctionClient guest = newClient(new LinkedBlockingQueue<>());

    String listRequestId = guest.nextRequestId();
    AuctionMessage listResponse = guest.sendAndAwait(
        AuctionMessage.listAuctions(listRequestId),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUCTION_LIST, listResponse.getType());
    assertEquals(listRequestId, listResponse.getRequestId());

    JsonArray auctions = listResponse.getPayload().getAsJsonArray("auctions");
    assertNotNull(auctions);
    assertEquals(1, auctions.size());

    JsonObject card = auctions.get(0).getAsJsonObject();
    assertEquals(auctionId, card.get("auctionId").getAsLong());
    assertEquals("Public Gallery Piece", card.get("itemName").getAsString());
    assertEquals(AuctionStatus.RUNNING.name(), card.get("status").getAsString());

    // Đảm bảo các thao tác ghi như PLACE_BID vẫn chặn khách chưa đăng nhập
    String bidRequestId = guest.nextRequestId();
    AuctionMessage bidResponse = guest.sendAndAwait(
        AuctionMessage.placeBid(bidRequestId, auctionId, 3_500_000L),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, bidResponse.getType());
    assertEquals(bidRequestId, bidResponse.getRequestId());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        bidResponse.getPayload().get("code").getAsString());
  }

  /**
   * Kiểm tra nhiều client gồm cả {@code BIDDER} và {@code SELLER} đồng loạt gọi
   * {@code LIST_AUCTIONS} ngay sau khi đăng nhập; mọi client đều nhận dữ liệu nhất quán
   * cho đủ 4 trạng thái (bao gồm phiên {@code OPEN} đã tới giờ tự chuyển sang {@code RUNNING}).
   */
  @Test
  void multipleClientsViewingConcurrentlyAllReceiveConsistentData() throws Exception {
    long ownerSellerId = seedUser(
        "concurrent_owner",
        "owner@auction.local",
        "0987654321",
        DEFAULT_PASSWORD,
        "Owner Seller",
        Set.of(Role.SELLER));

    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    // 1. Phiên RUNNING đang diễn ra (HAPPENING NOW)
    long runningId = seedItemAndAuction(
        ownerSellerId,
        "Masterpiece Art",
        ItemType.ART,
        "Hanoi",
        "/com/auction/image/auctions/art1.jpg",
        10_000_000L,
        now.minus(1, ChronoUnit.HOURS),
        now.plus(4, ChronoUnit.HOURS),
        AuctionStatus.RUNNING);

    // 2. Phiên OPEN đã quá giờ bắt đầu -> tự đồng bộ sang RUNNING (HAPPENING NOW)
    long dueOpenId = seedItemAndAuction(
        ownerSellerId,
        "Heritage Watch",
        ItemType.JEWELRY,
        "Ho Chi Minh City",
        "/com/auction/image/auctions/jewel2.jpg",
        8_000_000L,
        now.minus(5, ChronoUnit.MINUTES),
        now.plus(2, ChronoUnit.HOURS),
        AuctionStatus.OPEN);

    // 3. Phiên OPEN sắp diễn ra trong tương lai
    long upcomingOpenId = seedItemAndAuction(
        ownerSellerId,
        "Collector Roadster",
        ItemType.VEHICLE,
        "Da Nang",
        "/com/auction/image/auctions/vehicle1.jpg",
        5_000_000L,
        now.plus(2, ChronoUnit.DAYS),
        now.plus(5, ChronoUnit.DAYS),
        AuctionStatus.OPEN);

    // 4. Phiên FINISHED đã kết thúc
    long finishedId = seedItemAndAuction(
        ownerSellerId,
        "Classic Coupe",
        ItemType.VEHICLE,
        "Hai Phong",
        "/com/auction/image/auctions/vehicle2.jpg",
        20_000_000L,
        now.minus(5, ChronoUnit.DAYS),
        now.minus(1, ChronoUnit.DAYS),
        AuctionStatus.FINISHED);

    // 5. Phiên CANCELED đã hủy
    long canceledId = seedItemAndAuction(
        ownerSellerId,
        "Immersive Canvas",
        ItemType.ART,
        "Can Tho",
        "/com/auction/image/auctions/art2.jpg",
        3_000_000L,
        now.plus(1, ChronoUnit.DAYS),
        now.plus(3, ChronoUnit.DAYS),
        AuctionStatus.CANCELED);

    List<String> viewerUsernames = List.of(
        "viewer_bidder_1",
        "viewer_bidder_2",
        "viewer_bidder_3",
        "viewer_seller_1",
        "viewer_seller_2");
    List<Long> viewerIds = List.of(
        seedUser("viewer_bidder_1", "vb1@auction.local", "0902000101",
            DEFAULT_PASSWORD, "Viewer Bidder 1", Set.of(Role.BIDDER)),
        seedUser("viewer_bidder_2", "vb2@auction.local", "0902000102",
            DEFAULT_PASSWORD, "Viewer Bidder 2", Set.of(Role.BIDDER)),
        seedUser("viewer_bidder_3", "vb3@auction.local", "0902000103",
            DEFAULT_PASSWORD, "Viewer Bidder 3", Set.of(Role.BIDDER)),
        seedUser("viewer_seller_1", "vs1@auction.local", "0902000104",
            DEFAULT_PASSWORD, "Viewer Seller 1", Set.of(Role.SELLER)),
        seedUser("viewer_seller_2", "vs2@auction.local", "0902000105",
            DEFAULT_PASSWORD, "Viewer Seller 2", Set.of(Role.SELLER)));

    int clientCount = viewerUsernames.size();
    List<AuctionClient> clients = new ArrayList<>(clientCount);
    for (int i = 0; i < clientCount; i++) {
      AuctionClient client = newClient(new LinkedBlockingQueue<>());

      assertAuthenticated(client, viewerUsernames.get(i), DEFAULT_PASSWORD, viewerIds.get(i));

      clients.add(client);
    }

    ExecutorService pool = Executors.newFixedThreadPool(clientCount);
    CountDownLatch readyLatch = new CountDownLatch(clientCount);
    CountDownLatch startLatch = new CountDownLatch(1);
    List<Future<AuctionMessage>> futures = new ArrayList<>(clientCount);

    try {
      for (int i = 0; i < clientCount; i++) {
        final int index = i;
        final AuctionClient client = clients.get(i);

        futures.add(pool.submit(() -> {
          readyLatch.countDown();

          assertTrue(startLatch.await(5, TimeUnit.SECONDS));

          return client.sendAndAwait(
              AuctionMessage.listAuctions("req-concurrent-" + index),
              5,
              TimeUnit.SECONDS);
        }));
      }

      assertTrue(readyLatch.await(10, TimeUnit.SECONDS));
      startLatch.countDown();

      for (int i = 0; i < clientCount; i++) {
        AuctionMessage response = futures.get(i).get(10, TimeUnit.SECONDS);

        assertEquals(MessageType.AUCTION_LIST, response.getType());
        assertEquals("req-concurrent-" + i, response.getRequestId());

        JsonArray auctions = response.getPayload().getAsJsonArray("auctions");
        assertNotNull(auctions);
        assertEquals(5, auctions.size());

        Map<Long, JsonObject> byId = new HashMap<>();
        for (JsonElement element : auctions) {
          JsonObject card = element.getAsJsonObject();
          byId.put(card.get("auctionId").getAsLong(), card);
        }

        // Phiên 1: RUNNING giữ nguyên RUNNING (HAPPENING NOW)
        JsonObject runningCard = byId.get(runningId);
        assertNotNull(runningCard);
        assertEquals(AuctionStatus.RUNNING.name(), runningCard.get("status").getAsString());
        assertEquals("Masterpiece Art", runningCard.get("itemName").getAsString());
        assertEquals("Hanoi", runningCard.get("location").getAsString());
        assertEquals(
            "/com/auction/image/auctions/art1.jpg",
            runningCard.get("imagePath").getAsString());

        // Phiên 2: OPEN đã quá giờ tự chuyển thành RUNNING (HAPPENING NOW)
        JsonObject dueOpenCard = byId.get(dueOpenId);
        assertNotNull(dueOpenCard);
        assertEquals(AuctionStatus.RUNNING.name(), dueOpenCard.get("status").getAsString());
        assertEquals("Heritage Watch", dueOpenCard.get("itemName").getAsString());
        assertEquals("Ho Chi Minh City", dueOpenCard.get("location").getAsString());

        // Phiên 3: OPEN tương lai giữ nguyên OPEN
        JsonObject upcomingCard = byId.get(upcomingOpenId);
        assertNotNull(upcomingCard);
        assertEquals(AuctionStatus.OPEN.name(), upcomingCard.get("status").getAsString());
        assertEquals("Da Nang", upcomingCard.get("location").getAsString());

        // Phiên 4: FINISHED giữ nguyên FINISHED
        JsonObject finishedCard = byId.get(finishedId);
        assertNotNull(finishedCard);
        assertEquals(AuctionStatus.FINISHED.name(), finishedCard.get("status").getAsString());
        assertEquals("Hai Phong", finishedCard.get("location").getAsString());

        // Phiên 5: CANCELED giữ nguyên CANCELED
        JsonObject canceledCard = byId.get(canceledId);
        assertNotNull(canceledCard);
        assertEquals(AuctionStatus.CANCELED.name(), canceledCard.get("status").getAsString());
        assertEquals("Can Tho", canceledCard.get("location").getAsString());
      }
    } finally {
      pool.shutdownNow();
    }
  }

  // HELPERS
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

  private void assertAuthenticated(
      AuctionClient client,
      String username,
      String password,
      long expectedUserId)
      throws Exception {
    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), username, password),
        3,
        TimeUnit.SECONDS);

    assertEquals(MessageType.AUTH_RESULT, response.getType());
    assertTrue(
        response.getPayload().get("authenticated").getAsBoolean(),
        "Auth failed for '" + username + "': " + response.getPayload());
    assertEquals(expectedUserId, response.getPayload().get("userId").getAsLong());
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

  private long seedItem(
      String name,
      long ownerId,
      String description,
      ItemType itemType,
      String location,
      String imagePath)
      throws SQLException {
    Item item = ItemFactory.createItem(
        name, ownerId, description, itemType, location, imagePath);
    return itemDao.createItem(item);
  }

  private long seedItemAndAuction(
      long sellerId,
      String itemName,
      ItemType itemType,
      String location,
      String imagePath,
      long startingPrice,
      Instant startTime,
      Instant endTime,
      AuctionStatus status)
      throws SQLException {
    long itemId = seedItem(
        itemName,
        sellerId,
        "Description for " + itemName,
        itemType,
        location,
        imagePath);
    return auctionDao.createAuction(
        new Auction(
            null,
            itemId,
            sellerId,
            startingPrice,
            startTime,
            endTime,
            status));
  }

  private static void assertNullOrAbsent(JsonObject json, String key) {
    JsonElement element = json.get(key);
    assertTrue(
        element == null || element.isJsonNull(),
        "Expected field '" + key + "' to be null or absent, but was '" + element + "'");
  }

  private long seedReadyMedia(long ownerId) throws SQLException {
    String uploadId = UUID.randomUUID().toString();
    String storageKey = UUID.randomUUID().toString();

    Instant now = Instant.now();

    String sql = """
      INSERT INTO MEDIA (
          upload_id,
          uploaded_by_user_id,
          storage_key,
          state,
          expected_size_bytes,
          next_offset,
          size_bytes,
          content_type,
          sha256,
          created_at_utc,
          expires_at_utc,
          completed_at_utc
      )
      VALUES (?, ?, ?, 'READY', 1, 1, 1, 'image/jpeg', ?, ?, ?, ?)
      """;

    try (Connection connection = DriverManager.getConnection(
        "jdbc:sqlite:" + tempDir.resolve("auction_list_integration.db")
            .toAbsolutePath());
         var statement = connection.prepareStatement(
             sql,
             java.sql.Statement.RETURN_GENERATED_KEYS
         )) {

      statement.setString(1, uploadId);
      statement.setLong(2, ownerId);
      statement.setString(3, storageKey);
      statement.setString(4, "0".repeat(64));
      statement.setString(5, now.toString());
      statement.setString(6, now.plus(1, ChronoUnit.DAYS).toString());
      statement.setString(7, now.toString());

      statement.executeUpdate();

      try (var keys = statement.getGeneratedKeys()) {
        if (keys.next()) {
          return keys.getLong(1);
        }
      }

      try (Statement fallback = connection.createStatement();
           var result = fallback.executeQuery("SELECT last_insert_rowid()")) {
        if (result.next()) {
          return result.getLong(1);
        }
      }
    }

    throw new SQLException("Could not retrieve generated media ID.");
  }
}