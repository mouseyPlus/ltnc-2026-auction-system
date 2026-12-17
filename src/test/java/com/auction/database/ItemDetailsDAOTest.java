package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Item;
import com.auction.model.ItemDetails;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ItemDetailsDAOTest {

  private static final Instant CREATED_AT = Instant.parse("2026-01-02T03:04:05Z");

  @Test
  void insertsAndReadsBackFullAndPartialDetails(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long itemId1 = fixture.createItem();
    long itemId2 = fixture.createItem();
    ItemDetails full =
        new ItemDetails("Oil Painting", "SIGNED", "Private collection", "Excellent");
    ItemDetails partial = new ItemDetails(null, "NOT_SURE", null, "Minor wear");

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      fixture.dao.insert(connection, itemId1, full);
      fixture.dao.insert(connection, itemId2, partial);
      connection.commit();

      assertEquals(Optional.of(full), fixture.dao.findByItemId(connection, itemId1));
      assertEquals(Optional.of(partial), fixture.dao.findByItemId(connection, itemId2));
    }
  }

  @Test
  void skipsInsertWhenAllFieldsAreNull(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long itemId = fixture.createItem();
    ItemDetails empty = new ItemDetails(null, null, null, null);

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      fixture.dao.insert(connection, itemId, empty);
      connection.commit();

      assertTrue(fixture.dao.findByItemId(connection, itemId).isEmpty());
    }
  }

  @Test
  void returnsEmptyWhenRowIsMissing(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long itemId = fixture.createItem();

    try (Connection connection = fixture.support.openConnection()) {
      assertTrue(fixture.dao.findByItemId(connection, itemId).isEmpty());
      assertTrue(fixture.dao.findByItemId(connection, 999999L).isEmpty());
    }
  }

  @Test
  void rejectsDuplicatePrimaryKey(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long itemId = fixture.createItem();
    ItemDetails details = new ItemDetails("Sculpture", "UNSIGNED", "Estate", "Good");

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      fixture.dao.insert(connection, itemId, details);
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(connection, itemId, details));
      connection.rollback();
    }
  }

  @Test
  void rejectsForeignKeyViolation(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    ItemDetails details = new ItemDetails("Sculpture", "SIGNED", "Gallery", "Mint");

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(connection, 999999L, details));
      connection.rollback();
    }
  }

  @Test
  void rejectsCheckConstraintViolations(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long itemId = fixture.createItem();

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(
              connection, itemId, new ItemDetails("Art", "INVALID_SIG", null, null)));
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(
              connection, itemId, new ItemDetails("   ", null, null, null)));
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(
              connection, itemId, new ItemDetails(null, null, "", null)));
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(
              connection, itemId, new ItemDetails(null, null, null, "   ")));
      connection.rollback();
    }
  }

  @Test
  void usesCallerTransactionWithoutCommittingClosingOrChangingAutoCommit(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long itemId = fixture.createItem();
    ItemDetails details = new ItemDetails("Watch", "SIGNED", "Auction house", "Very good");

    try (Connection writer = fixture.support.openConnection();
         Connection reader = fixture.support.openConnection()) {
      writer.setAutoCommit(false);
      fixture.dao.insert(writer, itemId, details);

      assertFalse(writer.isClosed());
      assertFalse(writer.getAutoCommit());
      assertEquals(Optional.of(details), fixture.dao.findByItemId(writer, itemId));
      assertFalse(writer.isClosed());
      assertFalse(writer.getAutoCommit());

      // Not committed yet: another connection cannot see the row.
      assertTrue(reader.getAutoCommit());
      assertTrue(fixture.dao.findByItemId(reader, itemId).isEmpty());
      assertFalse(reader.isClosed());
      assertTrue(reader.getAutoCommit());

      writer.commit();
      assertEquals(Optional.of(details), fixture.dao.findByItemId(reader, itemId));
    }
  }

  @Test
  void rollbackRemovesInsertedRows(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long itemId = fixture.createItem();
    ItemDetails details = new ItemDetails("Porcelain", "UNSIGNED", "Family", "Fair");

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      fixture.dao.insert(connection, itemId, details);
      assertTrue(fixture.dao.findByItemId(connection, itemId).isPresent());
      connection.rollback();
      assertTrue(fixture.dao.findByItemId(connection, itemId).isEmpty());
    }
  }

  @Test
  void rejectsInvalidArgumentsAndAutoCommitOnInsert(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long itemId = fixture.createItem();
    ItemDetails details = new ItemDetails("Art", "SIGNED", "Gallery", "Good");

    assertThrows(
        NullPointerException.class,
        () -> fixture.dao.insert(null, itemId, details));
    assertThrows(
        NullPointerException.class,
        () -> fixture.dao.findByItemId(null, itemId));

    try (Connection connection = fixture.support.openConnection()) {
      assertTrue(connection.getAutoCommit());
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(connection, itemId, details));

      connection.setAutoCommit(false);
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.dao.insert(connection, 0L, details));
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.dao.insert(connection, -1L, details));
      assertThrows(
          NullPointerException.class,
          () -> fixture.dao.insert(connection, itemId, null));
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.dao.findByItemId(connection, 0L));
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.dao.findByItemId(connection, -5L));
    }
  }

  private static final class Fixture {
    private final DatabaseTestSupport support;
    private final ItemDetailsDAO dao;

    private Fixture(Path temporaryDirectory) throws Exception {
      support = new DatabaseTestSupport(temporaryDirectory);
      try (Connection connection = support.openConnection();
           Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            """
            INSERT INTO USERS (
                user_id, username, email, phone, password_hash,
                display_name, created_at_utc
            ) VALUES (1, 'seller', 'seller@example.com', '0900000001',
                      'hash', 'Seller', '2026-01-01T00:00:00Z')
            """);
      }
      dao = new ItemDetailsDAO();
    }

    private long createItem() throws Exception {
      ItemDAO itemDao = new ItemDAO(support::openConnection);
      Item item = ItemFactory.createItem(
          null, "Gallery item", 1L, null, ItemType.ART, CREATED_AT, true);
      return itemDao.createItem(item);
    }
  }
}
