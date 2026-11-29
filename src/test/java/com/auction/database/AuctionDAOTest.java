package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.enums.AuctionStatus;
import com.auction.model.Auction;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionDAOTest {

  private static final Instant START_TIME =
      Instant.parse("2026-01-02T03:04:05Z");
  private static final Instant END_TIME =
      Instant.parse("2026-01-03T03:04:05Z");

  @Test
  void createAuctionPersistsFieldsAssignsIdAndAcceptsZeroPrice(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    insertUser(support, 1);
    insertItem(support, 10, 1);
    Auction auction =
        createAuction(10L, 1L, 0L, AuctionStatus.OPEN);

    Long id = dao.createAuction(auction);

    assertNotNull(id);
    assertTrue(id > 0);
    assertEquals(id, auction.getId());
    try (Connection connection = support.openConnection();
        Statement statement = connection.createStatement();
        ResultSet resultSet =
            statement.executeQuery(
                """
                SELECT auction_id, item_id, seller_id, starting_price_vnd,
                       start_time_utc, end_time_utc, status
                FROM AUCTIONS WHERE auction_id = %d
                """.formatted(id))) {
      assertTrue(resultSet.next());
      assertEquals(id, resultSet.getLong("auction_id"));
      assertEquals(10L, resultSet.getLong("item_id"));
      assertEquals(1L, resultSet.getLong("seller_id"));
      assertEquals(0L, resultSet.getLong("starting_price_vnd"));
      assertEquals(START_TIME.toString(), resultSet.getString("start_time_utc"));
      assertEquals(END_TIME.toString(), resultSet.getString("end_time_utc"));
      assertEquals("OPEN", resultSet.getString("status"));
    }
  }

  @Test
  void createAuctionRejectsNullAndPreassignedId(
      @TempDir Path temporaryDirectory) throws Exception {
    AuctionDAO dao =
        new AuctionDAO(new DatabaseTestSupport(temporaryDirectory)::openConnection);
    Auction persisted =
        new Auction(7L, 10L, 1L, 100L, START_TIME, END_TIME, AuctionStatus.OPEN);

    assertThrows(IllegalArgumentException.class, () -> dao.createAuction(null));
    assertThrows(
        IllegalArgumentException.class, () -> dao.createAuction(persisted));
  }

  @Test
  void failedCreateLeavesGeneratedIdUnassigned(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    Auction auction = createAuction(999L, 999L, 100L, AuctionStatus.OPEN);

    assertThrows(SQLException.class, () -> dao.createAuction(auction));

    assertNull(auction.getId());
    assertTrue(dao.findAll().isEmpty());
  }

  @Test
  void findByIdReturnsExistingAndMissingAuctions(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    insertUser(support, 1);
    insertItem(support, 10, 1);
    Auction source = createAuction(10L, 1L, 100L, AuctionStatus.RUNNING);
    Long id = dao.createAuction(source);

    Optional<Auction> found = dao.findById(id);

    assertTrue(found.isPresent());
    Auction restored = found.orElseThrow();
    assertAuctionFields(restored, id, 10L, 1L, 100L, AuctionStatus.RUNNING);
    assertTrue(restored.getBids().isEmpty());
    assertEquals(Optional.empty(), dao.findById(999999L));
  }

  @Test
  void findByIdRejectsInvalidIds(
      @TempDir Path temporaryDirectory) throws Exception {
    AuctionDAO dao =
        new AuctionDAO(new DatabaseTestSupport(temporaryDirectory)::openConnection);

    assertThrows(IllegalArgumentException.class, () -> dao.findById(null));
    assertThrows(IllegalArgumentException.class, () -> dao.findById(0L));
    assertThrows(IllegalArgumentException.class, () -> dao.findById(-1L));
  }

  @Test
  void findAllReturnsAuctionsInIdOrder(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    insertUser(support, 1);
    insertItem(support, 10, 1);
    dao.createAuction(createAuction(10L, 1L, 100L, AuctionStatus.FINISHED));
    dao.createAuction(createAuction(10L, 1L, 200L, AuctionStatus.CANCELED));

    List<Auction> auctions = dao.findAll();

    assertEquals(2, auctions.size());
    assertTrue(auctions.get(0).getId() < auctions.get(1).getId());
  }

  @Test
  void findByItemIdReturnsOnlyMatchingAuctionsInIdOrder(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    insertUser(support, 1);
    insertItem(support, 10, 1);
    insertItem(support, 11, 1);
    dao.createAuction(createAuction(10L, 1L, 100L, AuctionStatus.FINISHED));
    dao.createAuction(createAuction(11L, 1L, 200L, AuctionStatus.FINISHED));
    dao.createAuction(createAuction(10L, 1L, 300L, AuctionStatus.CANCELED));

    List<Auction> auctions = dao.findByItemId(10L);

    assertEquals(2, auctions.size());
    assertEquals(10L, auctions.get(0).getItemId());
    assertEquals(10L, auctions.get(1).getItemId());
    assertTrue(auctions.get(0).getId() < auctions.get(1).getId());
    assertEquals(1, dao.findByItemId(11L).size());
    assertTrue(dao.findByItemId(999L).isEmpty());
    assertThrows(IllegalArgumentException.class, () -> dao.findByItemId(null));
    assertThrows(IllegalArgumentException.class, () -> dao.findByItemId(0L));
  }

  @Test
  void findBySellerIdReturnsOnlyMatchingAuctionsInIdOrder(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    insertUser(support, 1);
    insertUser(support, 2);
    insertItem(support, 10, 1);
    insertItem(support, 11, 2);
    dao.createAuction(createAuction(10L, 1L, 100L, AuctionStatus.FINISHED));
    dao.createAuction(createAuction(11L, 2L, 200L, AuctionStatus.FINISHED));
    dao.createAuction(createAuction(10L, 1L, 300L, AuctionStatus.CANCELED));

    List<Auction> auctions = dao.findBySellerId(1L);

    assertEquals(2, auctions.size());
    assertEquals(1L, auctions.get(0).getSellerId());
    assertEquals(1L, auctions.get(1).getSellerId());
    assertTrue(auctions.get(0).getId() < auctions.get(1).getId());
    assertTrue(dao.findBySellerId(999L).isEmpty());
    assertThrows(IllegalArgumentException.class, () -> dao.findBySellerId(null));
    assertThrows(IllegalArgumentException.class, () -> dao.findBySellerId(0L));
  }

  @Test
  void findByStatusReturnsOnlyMatchingAuctionsInIdOrder(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    insertUser(support, 1);
    insertItem(support, 10, 1);
    dao.createAuction(createAuction(10L, 1L, 100L, AuctionStatus.OPEN));
    dao.createAuction(createAuction(10L, 1L, 200L, AuctionStatus.FINISHED));
    dao.createAuction(createAuction(10L, 1L, 300L, AuctionStatus.FINISHED));

    List<Auction> auctions = dao.findByStatus(AuctionStatus.FINISHED);

    assertEquals(2, auctions.size());
    assertEquals(AuctionStatus.FINISHED, auctions.get(0).getStatus());
    assertEquals(AuctionStatus.FINISHED, auctions.get(1).getStatus());
    assertTrue(auctions.get(0).getId() < auctions.get(1).getId());
    assertTrue(dao.findByStatus(AuctionStatus.CANCELED).isEmpty());
    assertThrows(IllegalArgumentException.class, () -> dao.findByStatus(null));
  }

  @Test
  void updateAuctionUpdatesAllFieldsAndReturnsFalseForMissingId(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    insertUser(support, 1);
    insertUser(support, 2);
    insertItem(support, 10, 1);
    insertItem(support, 11, 2);
    Auction auction =
        createAuction(10L, 1L, 100L, AuctionStatus.OPEN);
    Long id = dao.createAuction(auction);

    auction.setItemId(11L);
    auction.setSellerId(2L);
    auction.setStartingPrice(250L);
    auction.setEndTimeUtc(Instant.parse("2026-02-04T03:04:05Z"));
    auction.setStartTimeUtc(Instant.parse("2026-02-02T03:04:05Z"));
    auction.setStatus(AuctionStatus.FINISHED);

    assertTrue(dao.updateAuction(auction));

    Auction updated = dao.findById(id).orElseThrow();
    assertEquals(11L, updated.getItemId());
    assertEquals(2L, updated.getSellerId());
    assertEquals(250L, updated.getStartingPrice());
    assertEquals(Instant.parse("2026-02-02T03:04:05Z"), updated.getStartTimeUtc());
    assertEquals(Instant.parse("2026-02-04T03:04:05Z"), updated.getEndTimeUtc());
    assertEquals(AuctionStatus.FINISHED, updated.getStatus());

    Auction missing =
        new Auction(999999L, 10L, 1L, 100L, START_TIME, END_TIME, AuctionStatus.OPEN);
    assertFalse(dao.updateAuction(missing));
    assertThrows(IllegalArgumentException.class, () -> dao.updateAuction(null));
    assertThrows(
        IllegalArgumentException.class,
        () -> dao.updateAuction(createAuction(10L, 1L, 100L, AuctionStatus.OPEN)));
  }

  @Test
  void foreignKeyViolationsPropagateAndLeaveIdUnassigned(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    insertUser(support, 1);
    insertItem(support, 10, 1);
    Auction missingItem =
        createAuction(999L, 1L, 100L, AuctionStatus.OPEN);
    Auction missingSeller =
        createAuction(10L, 999L, 100L, AuctionStatus.OPEN);

    assertThrows(SQLException.class, () -> dao.createAuction(missingItem));
    assertThrows(SQLException.class, () -> dao.createAuction(missingSeller));

    assertNull(missingItem.getId());
    assertNull(missingSeller.getId());
    assertTrue(dao.findAll().isEmpty());
  }

  @Test
  void activeAuctionUniqueIndexAllowsOnlyOneOpenOrRunningAuctionPerItem(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    AuctionDAO dao = new AuctionDAO(support::openConnection);
    insertUser(support, 1);
    insertItem(support, 10, 1);
    dao.createAuction(createAuction(10L, 1L, 100L, AuctionStatus.OPEN));
    Auction conflicting =
        createAuction(10L, 1L, 200L, AuctionStatus.RUNNING);

    assertThrows(SQLException.class, () -> dao.createAuction(conflicting));

    assertNull(conflicting.getId());
    Auction historical =
        createAuction(10L, 1L, 300L, AuctionStatus.FINISHED);
    assertNotNull(dao.createAuction(historical));
    assertEquals(2, dao.findByItemId(10L).size());
  }

  private Auction createAuction(
      Long itemId,
      Long sellerId,
      Long startingPrice,
      AuctionStatus status) {
    return new Auction(
        null, itemId, sellerId, startingPrice, START_TIME, END_TIME, status);
  }

  private void assertAuctionFields(
      Auction auction,
      Long id,
      Long itemId,
      Long sellerId,
      Long startingPrice,
      AuctionStatus status) {
    assertEquals(id, auction.getId());
    assertEquals(itemId, auction.getItemId());
    assertEquals(sellerId, auction.getSellerId());
    assertEquals(startingPrice, auction.getStartingPrice());
    assertEquals(START_TIME, auction.getStartTimeUtc());
    assertEquals(END_TIME, auction.getEndTimeUtc());
    assertEquals(status, auction.getStatus());
  }

  private void insertUser(DatabaseTestSupport support, int userId)
      throws SQLException {
    try (Connection connection = support.openConnection();
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO USERS (
              user_id, username, email, phone, password_hash,
              display_name, created_at_utc
          ) VALUES (
              %d, 'user%d', 'user%d@example.com', '09000000%02d',
              'hash', 'User %d', '2026-01-01T00:00:00Z'
          )
          """.formatted(userId, userId, userId, userId, userId));
    }
  }

  private void insertItem(
      DatabaseTestSupport support,
      int itemId,
      int ownerId) throws SQLException {
    try (Connection connection = support.openConnection();
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO ITEMS (
              item_id, owner_id, name, category, created_at_utc
          ) VALUES (
              %d, %d, 'Item %d', 'ART', '2026-01-01T00:00:00Z'
          )
          """.formatted(itemId, ownerId, itemId));
    }
  }
}
