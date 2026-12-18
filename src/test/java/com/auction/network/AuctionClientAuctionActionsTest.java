package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.ItemDAO;
import com.auction.database.UserDAO;
import com.auction.enums.AuctionStatus;
import com.auction.enums.ItemType;
import com.auction.enums.Role;
import com.auction.factory.ItemFactory;
import com.auction.model.Auction;
import com.auction.model.Bid;
import com.auction.model.Item;
import com.auction.model.User;
import com.auction.service.AuctionScheduler;
import com.auction.service.AuctionService;
import com.auction.service.AuctionServiceImplement;
import com.auction.service.AuthenticationService;
import com.auction.service.AuthenticationServiceImpl;
import com.auction.service.PasswordHasher;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests high-level AuctionClient auction actions. Most tests use the real TCP server and
 * SQLite stack; protocol-error and reverse-response correlation tests use a raw scripted TCP
 * server and are not full-stack integration tests.
 */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class AuctionClientAuctionActionsTest {

  private static final String DEFAULT_PASSWORD = "AuctionPass123!";

  @TempDir
  Path tempDir;

  private UserDAO userDao;
  private ItemDAO itemDao;
  private AuctionDAO auctionDao;
  private BidDAO bidDao;
  private AuctionScheduler scheduler;
  private AuctionServer server;

  private final List<AuctionClient> openedClients = new CopyOnWriteArrayList<>();

  private long sellerId;
  private long bidderId;
  private long bidder2Id;
  private long itemId;
  private long auctionId;
  private long startingPrice;
  private Instant auctionStart;
  private Instant auctionEnd;

  @BeforeEach
  void setUp() throws Exception {
    Path dbFile = tempDir.resolve("auction_actions_integration.db");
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

    sellerId = seedUser(
        "actions_seller",
        "actions_seller@auction.local",
        "0903000001",
        "Actions Seller",
        Set.of(Role.SELLER));
    bidderId = seedUser(
        "actions_bidder",
        "actions_bidder@auction.local",
        "0903000002",
        "Actions Bidder",
        Set.of(Role.BIDDER));
    bidder2Id = seedUser(
        "actions_bidder_2",
        "actions_bidder_2@auction.local",
        "0903000003",
        "Actions Bidder 2",
        Set.of(Role.BIDDER));

    auctionStart = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(1, ChronoUnit.HOURS);
    auctionEnd = auctionStart.plus(4, ChronoUnit.HOURS);
    startingPrice = 100_000L;

    Item item = ItemFactory.createItem(
        "Integration Lamp",
        sellerId,
        "Real SQLite auction item",
        ItemType.ART,
        "Hanoi",
        "/com/auction/image/auctions/art1.jpg");
    itemId = itemDao.createItem(item);

    auctionId = auctionDao.createAuction(new Auction(
        null,
        itemId,
        sellerId,
        startingPrice,
        auctionStart,
        auctionEnd,
        AuctionStatus.RUNNING));

    AuthenticationService authService = new AuthenticationServiceImpl(userDao);
    AuctionService auctionService =
        new AuctionServiceImplement(auctionDao, bidDao, itemDao);
    scheduler = new AuctionScheduler(auctionService, auctionDao);
    AuctionServiceGateway gateway =
        new AuctionServiceGatewayImpl(auctionService, authService, scheduler);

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

  @Test
  void joinAuctionReturnsSnapshotForRunningAuction() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    assertAuthenticated(client, "actions_bidder", DEFAULT_PASSWORD, bidderId);

    AuctionServiceGateway.AuctionSnapshot snapshot = client.joinAuction(auctionId);

    assertEquals(auctionId, snapshot.auctionId());
    assertEquals(itemId, snapshot.itemId());
    assertEquals(sellerId, snapshot.sellerId());
    assertEquals(startingPrice, snapshot.startingPrice());
    assertEquals(startingPrice, snapshot.currentPrice());
    assertEquals(AuctionStatus.RUNNING.name(), snapshot.status());
    assertEquals(auctionStart.toString(), snapshot.startTimeUtc());
    assertEquals(auctionEnd.toString(), snapshot.endTimeUtc());
    assertEquals(0, snapshot.bidCount());
    assertNull(snapshot.highestBidderId());
    assertNull(snapshot.sessionId());
  }

  @Test
  void leaveAuctionStopsRealtimeBidUpdateDelivery() throws Exception {
    BlockingQueue<AuctionMessage> leftInbox = new LinkedBlockingQueue<>();
    BlockingQueue<AuctionMessage> stayingInbox = new LinkedBlockingQueue<>();
    AuctionClient leaving = newClient(leftInbox);
    AuctionClient staying = newClient(stayingInbox);

    assertAuthenticated(leaving, "actions_bidder", DEFAULT_PASSWORD, bidderId);
    assertAuthenticated(staying, "actions_bidder_2", DEFAULT_PASSWORD, bidder2Id);

    leaving.joinAuction(auctionId);
    staying.joinAuction(auctionId);

    assertTrue(leaving.leaveAuction(auctionId));

    AuctionServiceGateway.BidResult bid = staying.placeBid(auctionId, 120_000L);
    assertTrue(bid.accepted());

    AuctionMessage update = awaitEvent(stayingInbox, MessageType.BID_UPDATE, 3_000L);
    assertNotNull(update);
    assertEquals(auctionId, update.getPayload().get("auctionId").getAsLong());
    assertEquals(120_000L, update.getPayload().get("amount").getAsLong());
    assertNull(awaitEvent(leftInbox, MessageType.BID_UPDATE, 300L));
  }

  @Test
  void placeBidAcceptedReturnsResultAndPersistsBid() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    assertAuthenticated(client, "actions_bidder", DEFAULT_PASSWORD, bidderId);
    client.joinAuction(auctionId);

    AuctionServiceGateway.BidResult result = client.placeBid(auctionId, 120_000L);

    assertTrue(result.accepted());
    assertEquals(auctionId, result.auctionId());
    assertNotNull(result.bidId());
    assertTrue(result.bidId() > 0);
    assertEquals(120_000L, result.amount());
    assertEquals(120_000L, result.currentPrice());
    assertNull(result.reasonCode());

    List<Bid> persistedBids = bidDao.findByAuctionId(auctionId);
    assertEquals(1, persistedBids.size());
    assertEquals(result.bidId(), persistedBids.get(0).getBidId());
    assertEquals(bidderId, persistedBids.get(0).getBidderId());
    assertEquals(120_000L, persistedBids.get(0).getAmount());
  }

  @Test
  void placeBidRejectedReturnsReasonAndDoesNotPersistBid() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    assertAuthenticated(client, "actions_bidder", DEFAULT_PASSWORD, bidderId);

    AuctionServiceGateway.BidResult result = client.placeBid(auctionId, 100_500L);

    assertFalse(result.accepted());
    assertEquals(auctionId, result.auctionId());
    assertNull(result.bidId());
    assertEquals(100_500L, result.amount());
    assertEquals(startingPrice, result.currentPrice());
    assertEquals(AuctionMessage.ERR_MINIMUM_INCREMENT_NOT_MET, result.reasonCode());
    assertTrue(bidDao.findByAuctionId(auctionId).isEmpty());
  }

  @Test
  void invalidArgumentsAreRejectedBeforeNetworkIo() throws Exception {
    BlockingQueue<AuctionMessage> inbox = new LinkedBlockingQueue<>();
    AuctionClient client = newClient(inbox);

    assertThrows(IllegalArgumentException.class, () -> client.joinAuction(0L));
    assertThrows(IllegalArgumentException.class, () -> client.joinAuction(-1L));
    assertThrows(IllegalArgumentException.class, () -> client.leaveAuction(0L));
    assertThrows(IllegalArgumentException.class, () -> client.leaveAuction(-1L));
    assertThrows(IllegalArgumentException.class, () -> client.placeBid(0L, 10_000L));
    assertThrows(IllegalArgumentException.class, () -> client.placeBid(auctionId, 0L));
    assertThrows(IllegalArgumentException.class, () -> client.placeBid(auctionId, -1L));

    assertTrue(client.isConnected());
    assertNull(inbox.poll(150L, TimeUnit.MILLISECONDS));
  }

  @Test
  void unauthenticatedActionErrorsPreserveServerErrorCode() throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());

    AuctionClient.AuctionActionException joinError = assertThrows(
        AuctionClient.AuctionActionException.class, () -> client.joinAuction(auctionId));
    assertEquals(AuctionMessage.ERR_UNAUTHENTICATED, joinError.getErrorCode());
    assertNotNull(joinError.getMessage());

    AuctionClient.AuctionActionException leaveError = assertThrows(
        AuctionClient.AuctionActionException.class, () -> client.leaveAuction(auctionId));
    assertEquals(AuctionMessage.ERR_UNAUTHENTICATED, leaveError.getErrorCode());

    AuctionClient.AuctionActionException bidError = assertThrows(
        AuctionClient.AuctionActionException.class,
        () -> client.placeBid(auctionId, 120_000L));
    assertEquals(AuctionMessage.ERR_UNAUTHENTICATED, bidError.getErrorCode());
  }

  @Test
  void unexpectedResponseTypeThrowsIOException() throws Exception {
    AtomicReference<MessageType> receivedType = new AtomicReference<>();
    try (ScriptedTcpServer scripted = new ScriptedTcpServer(socket -> {
      MessageCodec codec = new MessageCodec();
      AuctionMessage request = codec.readMessage(socket.getInputStream());
      receivedType.set(request.getType());
      AuctionMessage wrongResponse = AuctionMessage.response(
          MessageType.AUCTION_STATE, request.getRequestId(), new JsonObject());
      new ConnectionWriter(socket.getOutputStream(), codec).send(wrongResponse);
    })) {
      AuctionClient client = connectClient(scripted.port(), ignored -> {});

      IOException failure = assertThrows(IOException.class, () -> client.joinAuction(1L));

      assertTrue(failure.getMessage().contains("unexpected"));
      scripted.awaitCompletion();
      assertEquals(MessageType.JOIN_AUCTION, receivedType.get());
    }
  }

  @Test
  void concurrentRequestsAreCorrelatedByRequestId() throws Exception {
    AtomicReference<MessageType> firstType = new AtomicReference<>();
    AtomicReference<MessageType> secondType = new AtomicReference<>();
    AtomicReference<String> joinRequestId = new AtomicReference<>();
    AtomicReference<String> bidRequestId = new AtomicReference<>();

    try (ScriptedTcpServer scripted = new ScriptedTcpServer(socket -> {
      MessageCodec codec = new MessageCodec();
      AuctionMessage first = codec.readMessage(socket.getInputStream());
      AuctionMessage second = codec.readMessage(socket.getInputStream());
      assertNotNull(first);
      assertNotNull(second);
      firstType.set(first.getType());
      secondType.set(second.getType());
      recordRequestId(first, joinRequestId, bidRequestId);
      recordRequestId(second, joinRequestId, bidRequestId);

      ConnectionWriter writer = new ConnectionWriter(socket.getOutputStream(), codec);
      writer.send(actionResponseFor(second));
      writer.send(actionResponseFor(first));
    })) {
      AuctionClient client = connectClient(scripted.port(), ignored -> {});
      ExecutorService pool = Executors.newFixedThreadPool(2);
      CountDownLatch start = new CountDownLatch(1);
      try {
        Future<AuctionServiceGateway.AuctionSnapshot> joinFuture = pool.submit(() -> {
          start.await();
          return client.joinAuction(101L);
        });
        Future<AuctionServiceGateway.BidResult> bidFuture = pool.submit(() -> {
          start.await();
          return client.placeBid(202L, 5_000L);
        });
        start.countDown();

        AuctionServiceGateway.AuctionSnapshot snapshot = joinFuture.get(5, TimeUnit.SECONDS);
        AuctionServiceGateway.BidResult result = bidFuture.get(5, TimeUnit.SECONDS);

        assertEquals(101L, snapshot.auctionId());
        assertEquals(1_101L, snapshot.itemId());
        assertEquals(2_500L, snapshot.currentPrice());
        assertEquals(2_525L, snapshot.minimumNextBid().longValue());
        assertEquals(202L, result.auctionId());
        assertEquals(9_001L, result.bidId().longValue());
        assertEquals(5_000L, result.amount());
        assertEquals(5_000L, result.currentPrice());
      } finally {
        pool.shutdownNow();
      }

      scripted.awaitCompletion();
      assertTrue(
          (firstType.get() == MessageType.JOIN_AUCTION
              && secondType.get() == MessageType.PLACE_BID)
              || (firstType.get() == MessageType.PLACE_BID
                  && secondType.get() == MessageType.JOIN_AUCTION));
      assertNotNull(joinRequestId.get());
      assertNotNull(bidRequestId.get());
      assertNotEquals(joinRequestId.get(), bidRequestId.get());
      assertEquals(Set.of("req-1", "req-2"),
          Set.of(joinRequestId.get(), bidRequestId.get()));
    }
  }

  @Test
  void asyncBidUpdateIsDeliveredWhilePlaceBidIsPending() throws Exception {
    BlockingQueue<AuctionMessage> inbox = new LinkedBlockingQueue<>();
    CountDownLatch updateDelivered = new CountDownLatch(1);
    CountDownLatch releaseListener = new CountDownLatch(1);
    AtomicReference<AuctionMessage> deliveredUpdate = new AtomicReference<>();

    AuctionClient client = connectClient(server.getLocalPort(), message -> {
      inbox.offer(message);
      if (message.getType() == MessageType.BID_UPDATE) {
        deliveredUpdate.set(message);
        updateDelivered.countDown();
        try {
          releaseListener.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
        }
      }
    });
    assertAuthenticated(client, "actions_bidder", DEFAULT_PASSWORD, bidderId);
    client.joinAuction(auctionId);

    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<AuctionServiceGateway.BidResult> bidFuture =
          pool.submit(() -> client.placeBid(auctionId, 120_000L));

      assertTrue(updateDelivered.await(5, TimeUnit.SECONDS));
      assertFalse(bidFuture.isDone());

      AuctionMessage update = deliveredUpdate.get();
      assertNotNull(update);
      assertEquals(auctionId, update.getPayload().get("auctionId").getAsLong());
      assertEquals(120_000L, update.getPayload().get("amount").getAsLong());
      assertEquals(120_000L, update.getPayload().get("currentPrice").getAsLong());
      assertEquals(bidderId, update.getPayload().get("bidderId").getAsLong());
      long eventBidId = update.getPayload().get("bidId").getAsLong();
      assertTrue(eventBidId > 0);

      releaseListener.countDown();
      AuctionServiceGateway.BidResult result = bidFuture.get(5, TimeUnit.SECONDS);
      assertTrue(result.accepted());
      assertEquals(eventBidId, result.bidId().longValue());
      assertEquals(120_000L, result.currentPrice());
    } finally {
      releaseListener.countDown();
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
    return connectClient(server.getLocalPort(), inbox::offer);
  }

  private AuctionClient connectClient(int port, Consumer<AuctionMessage> listener)
      throws IOException {
    AuctionClient client = new AuctionClient();
    openedClients.add(client);
    client.connect("127.0.0.1", port, listener);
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
      String displayName,
      Set<Role> roles)
      throws SQLException {
    User user = new User(
        username,
        email,
        phone,
        PasswordHasher.hash(DEFAULT_PASSWORD),
        displayName,
        Instant.now(),
        true,
        roles);
    return userDao.createUser(user);
  }

  private AuctionMessage awaitEvent(
      BlockingQueue<AuctionMessage> inbox,
      MessageType expectedType,
      long timeoutMillis)
      throws InterruptedException {
    long deadline = System.currentTimeMillis() + timeoutMillis;
    while (true) {
      long remaining = deadline - System.currentTimeMillis();
      if (remaining <= 0) {
        return null;
      }
      AuctionMessage message = inbox.poll(remaining, TimeUnit.MILLISECONDS);
      if (message == null) {
        return null;
      }
      if (message.getType() == expectedType) {
        return message;
      }
    }
  }

  private static void recordRequestId(
      AuctionMessage request,
      AtomicReference<String> joinRequestId,
      AtomicReference<String> bidRequestId) {
    if (request.getType() == MessageType.JOIN_AUCTION) {
      joinRequestId.set(request.getRequestId());
    } else if (request.getType() == MessageType.PLACE_BID) {
      bidRequestId.set(request.getRequestId());
    }
  }

  private static AuctionMessage actionResponseFor(AuctionMessage request) {
    if (request.getType() == MessageType.JOIN_AUCTION) {
      long requestedAuctionId = request.getPayload().get("auctionId").getAsLong();
      JsonObject snapshot = new JsonObject();
      snapshot.addProperty("auctionId", requestedAuctionId);
      snapshot.addProperty("itemId", 1_101L);
      snapshot.addProperty("sellerId", 77L);
      snapshot.addProperty("startingPrice", 1_000L);
      snapshot.addProperty("currentPrice", 2_500L);
      snapshot.addProperty("status", "RUNNING");
      snapshot.addProperty("startTimeUtc", "2026-12-17T00:00:00Z");
      snapshot.addProperty("endTimeUtc", "2026-12-17T01:00:00Z");
      snapshot.addProperty("bidCount", 3);
      snapshot.addProperty("highestBidderId", 88L);
      snapshot.addProperty("sessionId", 9L);
      snapshot.addProperty("minimumNextBid", 2_525L);
      JsonObject payload = new JsonObject();
      payload.addProperty("joined", true);
      payload.addProperty("auctionId", requestedAuctionId);
      payload.add("auction", snapshot);
      return AuctionMessage.response(
          MessageType.JOIN_RESULT, request.getRequestId(), payload);
    }
    if (request.getType() == MessageType.PLACE_BID) {
      long requestedAuctionId = request.getPayload().get("auctionId").getAsLong();
      long amount = request.getPayload().get("amount").getAsLong();
      JsonObject payload = new JsonObject();
      payload.addProperty("accepted", true);
      payload.addProperty("auctionId", requestedAuctionId);
      payload.addProperty("bidId", 9_001L);
      payload.addProperty("amount", amount);
      payload.addProperty("currentPrice", amount);
      payload.addProperty("reasonCode", (String) null);
      return AuctionMessage.response(
          MessageType.BID_RESULT, request.getRequestId(), payload);
    }
    throw new IllegalArgumentException("Unexpected request type: " + request.getType());
  }

  @FunctionalInterface
  private interface SocketHandler {
    void handle(Socket socket) throws Exception;
  }

  private static final class ScriptedTcpServer implements AutoCloseable {
    private final ServerSocket serverSocket;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final CompletableFuture<Void> completion = new CompletableFuture<>();

    private ScriptedTcpServer(SocketHandler handler) throws IOException {
      serverSocket = new ServerSocket(0);
      executor.submit(() -> {
        try (Socket socket = serverSocket.accept()) {
          handler.handle(socket);
          completion.complete(null);
        } catch (Throwable failure) {
          completion.completeExceptionally(failure);
        }
      });
    }

    private int port() {
      return serverSocket.getLocalPort();
    }

    private void awaitCompletion() throws Exception {
      try {
        completion.get(5, TimeUnit.SECONDS);
      } catch (ExecutionException failed) {
        Throwable cause = failed.getCause();
        if (cause instanceof Exception exception) {
          throw exception;
        }
        throw failed;
      }
    }

    @Override
    public void close() throws Exception {
      serverSocket.close();
      executor.shutdownNow();
      if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Scripted TCP server did not terminate.");
      }
    }
  }
}
