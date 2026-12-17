package com.auction.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.ItemDAO;
import com.auction.database.SessionDAO;
import com.auction.enums.AuctionStatus;
import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Auction;
import com.auction.model.Item;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Integration tests for serialization between auction creation and seller item deactivation.
 */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class AuctionServiceItemAuctionRaceTest {

  private static final long SELLER_ID = 1L;
  private static final String ORIGINAL_NAME = "Original Painting";

  @TempDir
  Path tempDirectory;

  private ConnectionProvider baseProvider;
  private ItemDAO itemDao;
  private AuctionDAO auctionDao;
  private BidDAO bidDao;
  private SessionDAO sessionDao;

  @BeforeEach
  void setUp() throws Exception {
    String jdbcUrl = "jdbc:sqlite:" + tempDirectory.resolve("race.db").toAbsolutePath();
    baseProvider = () -> {
      Connection connection = DriverManager.getConnection(jdbcUrl);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA foreign_keys = ON");
        statement.execute("PRAGMA busy_timeout = 0");
      }
      return connection;
    };
    try (Connection connection = baseProvider.getConnection()) {
      DatabaseInitializer.initialize(connection);
    }
    seedUser(SELLER_ID, "race_seller");
    itemDao = new ItemDAO(baseProvider);
    auctionDao = new AuctionDAO(baseProvider);
    bidDao = new BidDAO(baseProvider);
    sessionDao = new SessionDAO(baseProvider);
  }

  @Test
  void deactivationCommitsFirstThenAuctionCreationFailsAndLeavesNoAuction() throws Exception {
    long itemId = createItem(ORIGINAL_NAME, true);
    CountDownLatch creationStarted = new CountDownLatch(1);
    CountDownLatch releaseCreation = new CountDownLatch(1);
    ConnectionProvider gatedAuctionProvider = () -> {
      creationStarted.countDown();
      awaitGate(releaseCreation);
      return baseProvider.getConnection();
    };
    AuctionServiceImplement service = service(itemDao, new AuctionDAO(gatedAuctionProvider));
    Auction auction = newAuction(itemId);

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<?> creation = executor.submit(() -> service.createAuction(auction));
      try {
        await(creationStarted);
        Item deactivated = service.deleteItem(SELLER_ID, itemId);
        assertFalse(deactivated.isActive());
      } finally {
        releaseCreation.countDown();
      }

      ExecutionException failure = assertThrows(
          ExecutionException.class, () -> creation.get(5, TimeUnit.SECONDS));
      assertInstanceOf(IllegalStateException.class, failure.getCause());
      assertTrue(failure.getCause().getMessage().contains("inactive"));
    }

    assertNull(auction.getId());
    assertFalse(itemDao.findById(itemId).orElseThrow().isActive());
    assertEquals(0, countRows("AUCTIONS"));
    assertEquals(0, countInactiveItemAuctions());
    assertNull(service.findAuction(1L));
  }

  @Test
  void auctionCreationCommitsFirstThenDeactivationFailsAndAuctionRemainsConsistent()
      throws Exception {
    long itemId = createItem(ORIGINAL_NAME, true);
    CountDownLatch deletionStarted = new CountDownLatch(1);
    CountDownLatch releaseDeletion = new CountDownLatch(1);
    ConnectionProvider gatedItemProvider = () -> {
      deletionStarted.countDown();
      awaitGate(releaseDeletion);
      return baseProvider.getConnection();
    };
    AuctionServiceImplement service =
        service(new ItemDAO(gatedItemProvider), auctionDao);
    Auction auction = newAuction(itemId);

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<Item> deletion = executor.submit(() -> service.deleteItem(SELLER_ID, itemId));
      try {
        await(deletionStarted);
        // Auction creation reads the item on its transaction connection, so it can complete
        // while deletion is still waiting to open its own connection.
        service.createAuction(auction);
        assertNotNull(auction.getId());
      } finally {
        releaseDeletion.countDown();
      }

      ExecutionException failure = assertThrows(
          ExecutionException.class, () -> deletion.get(5, TimeUnit.SECONDS));
      assertInstanceOf(AuctionService.ItemConflictException.class, failure.getCause());
    }

    Item persisted = itemDao.findById(itemId).orElseThrow();
    assertTrue(persisted.isActive());
    assertEquals(1, auctionDao.findByItemId(itemId).size());
    assertEquals(0, countInactiveItemAuctions());
  }

  @Test
  void inactiveItemCannotCreateAuctionSequentially() throws Exception {
    long itemId = createItem(ORIGINAL_NAME, false);
    AuctionServiceImplement service = service(itemDao, auctionDao);
    Auction auction = newAuction(itemId);

    IllegalStateException failure = assertThrows(
        IllegalStateException.class, () -> service.createAuction(auction));

    assertTrue(failure.getMessage().contains("inactive"));
    assertNull(auction.getId());
    assertEquals(0, countRows("AUCTIONS"));
    assertEquals(0, countInactiveItemAuctions());
    assertNull(service.findAuction(1L));
  }

  private AuctionServiceImplement service(ItemDAO items, AuctionDAO auctions) {
    return new AuctionServiceImplement(auctions, bidDao, items, sessionDao);
  }

  private Auction newAuction(long itemId) {
    Instant start = Instant.now().plusSeconds(3_600);
    return new Auction(
        null,
        itemId,
        SELLER_ID,
        100_000L,
        start,
        start.plusSeconds(3_600),
        AuctionStatus.OPEN);
  }

  private long createItem(String name, boolean active) throws SQLException {
    Item item = ItemFactory.createItem(
        name,
        SELLER_ID,
        "Description",
        ItemType.ART,
        "Hanoi",
        null);
    item.setOwnerName("Seller");
    item.setOwnerEmail("seller@example.com");
    item.setOwnerPhone("0900000000");
    long itemId = itemDao.createItem(item);
    if (!active) {
      assertTrue(itemDao.deleteItem(itemId));
    }
    return itemId;
  }

  private void seedUser(long userId, String username) throws SQLException {
    try (Connection connection = baseProvider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
                 + "display_name, created_at_utc) VALUES (?, ?, ?, ?, 'hash', ?, ?)")) {
      statement.setLong(1, userId);
      statement.setString(2, username);
      statement.setString(3, username + "@example.test");
      statement.setString(4, "09000000" + userId);
      statement.setString(5, username);
      statement.setString(6, Instant.now().toString());
      statement.executeUpdate();
    }
  }

  private int countRows(String table) throws SQLException {
    try (Connection connection = baseProvider.getConnection();
         Statement statement = connection.createStatement();
         ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
      assertTrue(rows.next());
      return rows.getInt(1);
    }
  }

  private int countInactiveItemAuctions() throws SQLException {
    try (Connection connection = baseProvider.getConnection();
         Statement statement = connection.createStatement();
         ResultSet rows = statement.executeQuery(
             "SELECT COUNT(*) FROM AUCTIONS a "
                 + "JOIN ITEMS i ON i.item_id = a.item_id WHERE i.is_active = 0")) {
      assertTrue(rows.next());
      return rows.getInt(1);
    }
  }

  private static void await(CountDownLatch latch) throws InterruptedException {
    assertTrue(
        latch.await(5, TimeUnit.SECONDS),
        "Timed out waiting for deterministic concurrency gate");
  }

  private static void awaitGate(CountDownLatch latch) throws SQLException {
    try {
      if (!latch.await(5, TimeUnit.SECONDS)) {
        throw new SQLException("Timed out waiting for deterministic concurrency gate");
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new SQLException("Interrupted waiting for deterministic concurrency gate", interrupted);
    }
  }
}
