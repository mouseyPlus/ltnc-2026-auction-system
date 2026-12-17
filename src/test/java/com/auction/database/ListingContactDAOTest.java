package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.enums.AuctionStatus;
import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Auction;
import com.auction.model.Item;
import com.auction.model.ListingContact;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ListingContactDAOTest {

  private static final Instant CREATED_AT = Instant.parse("2026-01-02T03:04:05Z");

  @Test
  void insertsAndReadsBackListingContact(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long auctionId = fixture.createAuction();
    ListingContact contact =
        new ListingContact("Nguyen Van A", "seller@example.com", "+84", "0901234567");

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      fixture.dao.insert(connection, auctionId, contact);
      connection.commit();

      assertEquals(Optional.of(contact), fixture.dao.findByAuctionId(connection, auctionId));
    }
  }

  @Test
  void returnsEmptyWhenRowIsMissing(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long auctionId = fixture.createAuction();

    try (Connection connection = fixture.support.openConnection()) {
      assertTrue(fixture.dao.findByAuctionId(connection, auctionId).isEmpty());
      assertTrue(fixture.dao.findByAuctionId(connection, 999999L).isEmpty());
    }
  }

  @Test
  void rejectsDuplicatePrimaryKey(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long auctionId = fixture.createAuction();
    ListingContact contact =
        new ListingContact("Nguyen Van A", "seller@example.com", "+84", "0901234567");

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      fixture.dao.insert(connection, auctionId, contact);
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(connection, auctionId, contact));
      connection.rollback();
    }
  }

  @Test
  void rejectsForeignKeyViolation(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    ListingContact contact =
        new ListingContact("Nguyen Van A", "seller@example.com", "+84", "0901234567");

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(connection, 999999L, contact));
      connection.rollback();
    }
  }

  @Test
  void rejectsCheckConstraintViolations(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long auctionId = fixture.createAuction();

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(
              connection,
              auctionId,
              new ListingContact("   ", "a@b.c", "+84", "0901234567")));
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(
              connection,
              auctionId,
              new ListingContact("Seller", "ab", "+84", "0901234567")));
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(
              connection,
              auctionId,
              new ListingContact("Seller", "a@b.c", "84", "0901234567")));
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(
              connection,
              auctionId,
              new ListingContact("Seller", "a@b.c", "+84", "123456")));
      connection.rollback();
    }
  }

  @Test
  void usesCallerTransactionWithoutCommittingClosingOrChangingAutoCommit(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long auctionId = fixture.createAuction();
    ListingContact contact =
        new ListingContact("Nguyen Van A", "seller@example.com", "+84", "0901234567");

    try (Connection writer = fixture.support.openConnection();
         Connection reader = fixture.support.openConnection()) {
      writer.setAutoCommit(false);
      fixture.dao.insert(writer, auctionId, contact);

      assertFalse(writer.isClosed());
      assertFalse(writer.getAutoCommit());
      assertEquals(Optional.of(contact), fixture.dao.findByAuctionId(writer, auctionId));
      assertFalse(writer.isClosed());
      assertFalse(writer.getAutoCommit());

      // Not committed yet: another connection cannot see the row.
      assertTrue(reader.getAutoCommit());
      assertTrue(fixture.dao.findByAuctionId(reader, auctionId).isEmpty());
      assertFalse(reader.isClosed());
      assertTrue(reader.getAutoCommit());

      writer.commit();
      assertEquals(Optional.of(contact), fixture.dao.findByAuctionId(reader, auctionId));
    }
  }

  @Test
  void rollbackRemovesInsertedRows(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long auctionId = fixture.createAuction();
    ListingContact contact =
        new ListingContact("Nguyen Van A", "seller@example.com", "+84", "0901234567");

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      fixture.dao.insert(connection, auctionId, contact);
      assertTrue(fixture.dao.findByAuctionId(connection, auctionId).isPresent());
      connection.rollback();
      assertTrue(fixture.dao.findByAuctionId(connection, auctionId).isEmpty());
    }
  }

  @Test
  void rejectsInvalidArgumentsAndAutoCommitOnInsert(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    long auctionId = fixture.createAuction();
    ListingContact contact =
        new ListingContact("Nguyen Van A", "seller@example.com", "+84", "0901234567");

    assertThrows(
        NullPointerException.class,
        () -> fixture.dao.insert(null, auctionId, contact));
    assertThrows(
        NullPointerException.class,
        () -> fixture.dao.findByAuctionId(null, auctionId));

    try (Connection connection = fixture.support.openConnection()) {
      assertTrue(connection.getAutoCommit());
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insert(connection, auctionId, contact));

      connection.setAutoCommit(false);
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.dao.insert(connection, 0L, contact));
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.dao.insert(connection, -1L, contact));
      assertThrows(
          NullPointerException.class,
          () -> fixture.dao.insert(connection, auctionId, null));
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.dao.findByAuctionId(connection, 0L));
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.dao.findByAuctionId(connection, -5L));
    }
  }

  private static final class Fixture {
    private final DatabaseTestSupport support;
    private final ListingContactDAO dao;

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
      dao = new ListingContactDAO();
    }

    private long createAuction() throws Exception {
      ItemDAO itemDao = new ItemDAO(support::openConnection);
      Item item = ItemFactory.createItem(
          null, "Auction item", 1L, null, ItemType.ART, CREATED_AT, true);
      long itemId = itemDao.createItem(item);

      AuctionDAO auctionDao = new AuctionDAO(support::openConnection);
      Auction auction = new Auction(
          itemId,
          1L,
          1_000_000L,
          CREATED_AT,
          CREATED_AT.plusSeconds(3600),
          AuctionStatus.OPEN);
      return auctionDao.createAuction(auction);
    }
  }
}
