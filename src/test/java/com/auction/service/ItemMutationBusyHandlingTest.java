package com.auction.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.ItemDAO;
import com.auction.database.SessionDAO;
import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Item;
import com.auction.network.AuctionMessage;
import com.auction.network.AuctionServiceGateway;
import com.auction.network.AuctionServiceGatewayImpl;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Integration tests for SQLite busy handling during guarded item mutations. */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class ItemMutationBusyHandlingTest {

  private static final long SELLER_ID = 1L;
  private static final String ORIGINAL_NAME = "Original Name";
  private static final String ORIGINAL_DESCRIPTION = "Original Description";

  @TempDir
  Path tempDirectory;

  private ConnectionProvider baseProvider;
  private ItemDAO itemDao;
  private AuctionDAO auctionDao;
  private BidDAO bidDao;
  private SessionDAO sessionDao;

  @BeforeEach
  void setUp() throws Exception {
    String jdbcUrl = "jdbc:sqlite:" + tempDirectory.resolve("busy.db").toAbsolutePath();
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
    seedUser(SELLER_ID, "busy_seller");
    itemDao = new ItemDAO(baseProvider);
    auctionDao = new AuctionDAO(baseProvider);
    bidDao = new BidDAO(baseProvider);
    sessionDao = new SessionDAO(baseProvider);
  }

  @Test
  void updateRetriesAfterCompetingWriteLockIsReleased() throws Exception {
    long lockItemId = createItem("Lock Holder", true);
    long targetItemId = createItem(ORIGINAL_NAME, true);
    Connection holder = acquireWriteLock(lockItemId);
    AtomicBoolean holderClosed = new AtomicBoolean();
    AtomicInteger opened = new AtomicInteger();
    ConnectionProvider retryProvider = () -> {
      if (opened.incrementAndGet() == 2) {
        closeLockHolder(holder, holderClosed);
      }
      return baseProvider.getConnection();
    };
    AuctionServiceImplement service = service(new ItemDAO(retryProvider));

    try {
      Item updated = service.updateItem(
          SELLER_ID,
          targetItemId,
          new AuctionService.ItemUpdate(
              "Retried Name",
              "Replacement Description",
              ItemType.JEWELRY,
              "Da Nang",
              "/images/replacement.jpg",
              "Seller",
              "seller@example.com",
              "0900000000"));

      assertEquals("Retried Name", updated.getName());
      assertEquals(2, opened.get());
    } finally {
      closeLockHolder(holder, holderClosed);
    }

    Item persisted = itemDao.findById(targetItemId).orElseThrow();
    assertEquals("Retried Name", persisted.getName());
    assertEquals("Replacement Description", persisted.getDescription());
    assertEquals(ItemType.JEWELRY, persisted.getCategory());
    assertTrue(persisted.isActive());
  }

  @Test
  void deletionRetriesAfterCompetingWriteLockIsReleased() throws Exception {
    long lockItemId = createItem("Lock Holder", true);
    long targetItemId = createItem(ORIGINAL_NAME, true);
    Connection holder = acquireWriteLock(lockItemId);
    AtomicBoolean holderClosed = new AtomicBoolean();
    AtomicInteger opened = new AtomicInteger();
    ConnectionProvider retryProvider = () -> {
      if (opened.incrementAndGet() == 2) {
        closeLockHolder(holder, holderClosed);
      }
      return baseProvider.getConnection();
    };
    AuctionServiceImplement service = service(new ItemDAO(retryProvider));

    try {
      Item deleted = service.deleteItem(SELLER_ID, targetItemId);

      assertFalse(deleted.isActive());
      assertEquals(2, opened.get());
    } finally {
      closeLockHolder(holder, holderClosed);
    }

    Item persisted = itemDao.findById(targetItemId).orElseThrow();
    assertEquals(ORIGINAL_NAME, persisted.getName());
    assertFalse(persisted.isActive());
  }

  @Test
  void exhaustedBusyRetriesFailWithoutChangingItemValues() throws Exception {
    long lockItemId = createItem("Lock Holder", true);
    long targetItemId = createItem(ORIGINAL_NAME, true);
    Connection holder = acquireWriteLock(lockItemId);
    AtomicBoolean holderClosed = new AtomicBoolean();
    AtomicInteger opened = new AtomicInteger();
    ConnectionProvider busyProvider = () -> {
      opened.incrementAndGet();
      return baseProvider.getConnection();
    };
    AuctionServiceImplement service = service(new ItemDAO(busyProvider));

    try {
      AuctionService.ServerBusyException failure = assertThrows(
          AuctionService.ServerBusyException.class,
          () -> service.updateItem(
              SELLER_ID, targetItemId, update("Never Persisted")));

      assertNotNull(failure.getCause());
      assertInstanceOf(SQLException.class, failure.getCause());
      assertEquals(3, opened.get());
    } finally {
      closeLockHolder(holder, holderClosed);
    }

    Item persisted = itemDao.findById(targetItemId).orElseThrow();
    assertEquals(ORIGINAL_NAME, persisted.getName());
    assertEquals(ORIGINAL_DESCRIPTION, persisted.getDescription());
    assertEquals(ItemType.ART, persisted.getCategory());
    assertTrue(persisted.isActive());

    Item retried = service.updateItem(SELLER_ID, targetItemId, update("After Release"));
    assertEquals("After Release", retried.getName());
  }

  @Test
  void exhaustedBusyRetriesForDeletionLeaveItemActive() throws Exception {
    long lockItemId = createItem("Lock Holder", true);
    long targetItemId = createItem(ORIGINAL_NAME, true);
    Connection holder = acquireWriteLock(lockItemId);
    AtomicBoolean holderClosed = new AtomicBoolean();
    AtomicInteger opened = new AtomicInteger();
    ConnectionProvider busyProvider = () -> {
      opened.incrementAndGet();
      return baseProvider.getConnection();
    };
    AuctionServiceImplement service = service(new ItemDAO(busyProvider));

    try {
      AuctionService.ServerBusyException failure = assertThrows(
          AuctionService.ServerBusyException.class,
          () -> service.deleteItem(SELLER_ID, targetItemId));

      assertNotNull(failure.getCause());
      assertEquals(3, opened.get());
    } finally {
      closeLockHolder(holder, holderClosed);
    }

    Item persisted = itemDao.findById(targetItemId).orElseThrow();
    assertEquals(ORIGINAL_NAME, persisted.getName());
    assertTrue(persisted.isActive());
  }

  @Test
  void commitFailureRollsBackItemUpdateWithoutRetrying() throws Exception {
    long targetItemId = createItem(ORIGINAL_NAME, true);
    AtomicInteger opened = new AtomicInteger();
    AtomicBoolean rollbackCalled = new AtomicBoolean();
    ConnectionProvider failingCommitProvider = () -> {
      opened.incrementAndGet();
      return failOnCommit(baseProvider.getConnection(), rollbackCalled);
    };
    AuctionServiceImplement service = service(new ItemDAO(failingCommitProvider));

    IllegalStateException failure = assertThrows(
        IllegalStateException.class,
        () -> service.updateItem(
            SELLER_ID, targetItemId, update("Uncommitted Name")));

    assertTrue(failure.getMessage().contains("Failed to update item"));
    assertTrue(failure.getMessage().contains("operation was not retried"));
    assertEquals(1, opened.get());
    assertTrue(rollbackCalled.get());

    Item persisted = itemDao.findById(targetItemId).orElseThrow();
    assertEquals(ORIGINAL_NAME, persisted.getName());
    assertEquals(ORIGINAL_DESCRIPTION, persisted.getDescription());
    assertTrue(persisted.isActive());
  }

  @Test
  void postCommitCleanupFailureIsNotRetriedAndReportsCommittedOutcome() throws Exception {
    long targetItemId = createItem(ORIGINAL_NAME, true);
    AtomicInteger opened = new AtomicInteger();
    AtomicBoolean closeAttempted = new AtomicBoolean();
    ConnectionProvider closeFailingProvider = () -> {
      opened.incrementAndGet();
      return failOnClose(baseProvider.getConnection(), closeAttempted);
    };
    AuctionServiceImplement service = service(new ItemDAO(closeFailingProvider));

    IllegalStateException failure = assertThrows(
        IllegalStateException.class,
        () -> service.updateItem(
            SELLER_ID, targetItemId, update("Committed Despite Close Failure")));

    assertEquals(1, opened.get());
    assertTrue(closeAttempted.get());
    assertTrue(failure.getMessage().contains("committed but connection cleanup failed"));

    Item persisted = itemDao.findById(targetItemId).orElseThrow();
    assertEquals("Committed Despite Close Failure", persisted.getName());
    assertEquals("Replacement Description", persisted.getDescription());
    assertTrue(persisted.isActive());
  }

  @Test
  void constraintFailureIsNotRetriedAndPreservesOriginalValues() throws Exception {
    long targetItemId = createItem(ORIGINAL_NAME, true);
    try (Connection connection = baseProvider.getConnection();
         Statement statement = connection.createStatement()) {
      statement.execute(
          "CREATE TRIGGER test_abort_item_update BEFORE UPDATE ON ITEMS "
              + "WHEN NEW.name = 'trigger-conflict' "
              + "BEGIN SELECT RAISE(ABORT, "
              + "'CHECK constraint failed: test_abort_item_update'); END");
    }
    AtomicInteger opened = new AtomicInteger();
    ConnectionProvider countingProvider = () -> {
      opened.incrementAndGet();
      return baseProvider.getConnection();
    };
    AuctionServiceImplement service = service(new ItemDAO(countingProvider));

    AuctionService.ItemConflictException failure = assertThrows(
        AuctionService.ItemConflictException.class,
        () -> service.updateItem(
            SELLER_ID, targetItemId, update("trigger-conflict")));

    assertEquals("Item modification violates auction integrity.", failure.getMessage());
    assertEquals(1, opened.get());

    Item persisted = itemDao.findById(targetItemId).orElseThrow();
    assertEquals(ORIGINAL_NAME, persisted.getName());
    assertEquals(ORIGINAL_DESCRIPTION, persisted.getDescription());
    assertTrue(persisted.isActive());
  }

  @Test
  void gatewayMapsExhaustedBusyContentionToServerBusyError() throws Exception {
    long lockItemId = createItem("Lock Holder", true);
    long targetItemId = createItem(ORIGINAL_NAME, true);
    Connection holder = acquireWriteLock(lockItemId);
    AtomicBoolean holderClosed = new AtomicBoolean();
    AuctionServiceImplement service = service(itemDao);
    AuctionServiceGateway gateway = new AuctionServiceGatewayImpl(service, null, null);

    try {
      AuctionServiceGateway.ServiceException updateFailure = assertThrows(
          AuctionServiceGateway.ServiceException.class,
          () -> gateway.updateItem(
              SELLER_ID,
              targetItemId,
              "Busy Name",
              null,
              "ART",
              null,
              null,
              "Seller",
              "seller@example.com",
              "0900000000"));
      assertEquals(AuctionMessage.ERR_SERVER_BUSY, updateFailure.getErrorCode());

      AuctionServiceGateway.ServiceException deleteFailure = assertThrows(
          AuctionServiceGateway.ServiceException.class,
          () -> gateway.deleteItem(SELLER_ID, targetItemId));
      assertEquals(AuctionMessage.ERR_SERVER_BUSY, deleteFailure.getErrorCode());

      Instant start = Instant.now().plusSeconds(3_600);
      AuctionServiceGateway.ServiceException createFailure = assertThrows(
          AuctionServiceGateway.ServiceException.class,
          () -> gateway.createAuction(
              SELLER_ID,
              targetItemId,
              null,
              100_000L,
              start.toString(),
              start.plusSeconds(3_600).toString()));
      assertEquals(AuctionMessage.ERR_SERVER_BUSY, createFailure.getErrorCode());
    } finally {
      closeLockHolder(holder, holderClosed);
    }

    Item persisted = itemDao.findById(targetItemId).orElseThrow();
    assertEquals(ORIGINAL_NAME, persisted.getName());
    assertTrue(persisted.isActive());
    assertEquals(0, countRows("AUCTIONS"));
  }

  private AuctionServiceImplement service(ItemDAO items) {
    return new AuctionServiceImplement(auctionDao, bidDao, items, sessionDao);
  }

  private static AuctionService.ItemUpdate update(String name) {
    return new AuctionService.ItemUpdate(
        name,
        "Replacement Description",
        ItemType.JEWELRY,
        "Da Nang",
        "/images/replacement.jpg",
        "Seller",
        "seller@example.com",
        "0900000000");
  }

  private long createItem(String name, boolean active) throws SQLException {
    Item item = ItemFactory.createItem(
        name,
        SELLER_ID,
        ORIGINAL_DESCRIPTION,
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

  private Connection acquireWriteLock(long itemId) throws SQLException {
    Connection holder = baseProvider.getConnection();
    holder.setAutoCommit(false);
    try (Statement statement = holder.createStatement()) {
      assertEquals(
          1,
          statement.executeUpdate("UPDATE ITEMS SET name = name WHERE item_id = " + itemId));
    }
    return holder;
  }

  private static void closeLockHolder(Connection holder, AtomicBoolean holderClosed)
      throws SQLException {
    if (!holderClosed.compareAndSet(false, true)) {
      return;
    }
    try {
      holder.rollback();
    } finally {
      holder.close();
    }
  }

  private static Connection failOnCommit(
      Connection delegate, AtomicBoolean rollbackCalled) {
    return (Connection) Proxy.newProxyInstance(
        Connection.class.getClassLoader(),
        new Class<?>[] {Connection.class},
        (proxy, method, args) -> {
          if ("createStatement".equals(method.getName())) {
            try {
              Statement statement = (Statement) method.invoke(delegate, args);
              return observeTransactionControl(statement, rollbackCalled);
            } catch (InvocationTargetException invocation) {
              throw invocation.getCause();
            }
          }
          try {
            return method.invoke(delegate, args);
          } catch (InvocationTargetException invocation) {
            throw invocation.getCause();
          }
        });
  }

  private static Statement observeTransactionControl(
      Statement delegate, AtomicBoolean rollbackCalled) {
    return (Statement) Proxy.newProxyInstance(
        Statement.class.getClassLoader(),
        new Class<?>[] {Statement.class},
        (proxy, method, args) -> {
          if (args != null && args.length > 0 && args[0] instanceof String sql) {
            String control = sql.trim();
            if ("COMMIT".equalsIgnoreCase(control)) {
              throw new SQLException("database is locked", "SQLITE_BUSY", 5);
            }
            if ("ROLLBACK".equalsIgnoreCase(control)) {
              rollbackCalled.set(true);
            }
          }
          try {
            return method.invoke(delegate, args);
          } catch (InvocationTargetException invocation) {
            throw invocation.getCause();
          }
        });
  }

  private static Connection failOnClose(
      Connection delegate, AtomicBoolean closeAttempted) {
    return (Connection) Proxy.newProxyInstance(
        Connection.class.getClassLoader(),
        new Class<?>[] {Connection.class},
        (proxy, method, args) -> {
          if ("close".equals(method.getName())) {
            closeAttempted.set(true);
            try {
              method.invoke(delegate, args);
            } catch (InvocationTargetException invocation) {
              throw invocation.getCause();
            }
            throw new SQLException("injected close failure");
          }
          try {
            return method.invoke(delegate, args);
          } catch (InvocationTargetException invocation) {
            throw invocation.getCause();
          }
        });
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
}
