package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.model.Bid;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BidDAOTest {

  private static final Instant BASE_TIME =
      Instant.parse("2026-01-02T03:04:05Z");

  @Test
  void createBidPersistsFieldsAndAssignsGeneratedId(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);
    Instant timestamp = Instant.parse("2026-01-02T03:04:05.123456Z");
    Bid bid = createBid(1L, 10L, 250L, timestamp);

    Long id = dao.createBid(bid);

    assertTrue(id > 0);
    assertEquals(id, bid.getBidId());
    try (Connection connection = support.openConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                SELECT auction_id, bidder_id, amount_vnd, bid_time_utc
                FROM BIDS WHERE bid_id = ?
                """)) {
      statement.setLong(1, id);
      try (ResultSet resultSet = statement.executeQuery()) {
        assertTrue(resultSet.next());
        assertEquals(10L, resultSet.getLong("auction_id"));
        assertEquals(1L, resultSet.getLong("bidder_id"));
        assertEquals(250L, resultSet.getLong("amount_vnd"));
        assertEquals(timestamp.toString(), resultSet.getString("bid_time_utc"));
      }
    }
  }

  @Test
  void createBidRejectsNullAndPreassignedId(
      @TempDir Path temporaryDirectory) throws Exception {
    BidDAO dao =
        new BidDAO(new DatabaseTestSupport(temporaryDirectory)::openConnection);
    Bid persisted = new Bid(7L, 1L, 10L, 100L, BASE_TIME);

    assertThrows(IllegalArgumentException.class, () -> dao.createBid(null));
    assertThrows(IllegalArgumentException.class, () -> dao.createBid(persisted));
  }

  @Test
  void failedInsertionLeavesBidIdUnassigned(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    Bid bid = createBid(999L, 999L, 100L, BASE_TIME);

    assertThrows(SQLException.class, () -> dao.createBid(bid));

    assertNull(bid.getBidId());
    assertTrue(dao.findByAuctionId(999L).isEmpty());
  }

  @Test
  void createBidPropagatesForeignKeyViolations(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);
    Bid missingAuction = createBid(1L, 999L, 100L, BASE_TIME);
    Bid missingBidder = createBid(999L, 10L, 100L, BASE_TIME);

    assertThrows(SQLException.class, () -> dao.createBid(missingAuction));
    assertThrows(SQLException.class, () -> dao.createBid(missingBidder));

    assertNull(missingAuction.getBidId());
    assertNull(missingBidder.getBidId());
    assertTrue(dao.findByAuctionId(10L).isEmpty());
  }

  @Test
  void findByIdReturnsExistingAndMissingBids(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);
    Bid source = createBid(1L, 10L, 250L, BASE_TIME);
    Long id = dao.createBid(source);

    Optional<Bid> found = dao.findById(id);

    assertTrue(found.isPresent());
    assertBidFields(found.orElseThrow(), id, 1L, 10L, 250L, BASE_TIME);
    assertEquals(Optional.empty(), dao.findById(999999L));
  }

  @Test
  void lookupsRejectInvalidIds(
      @TempDir Path temporaryDirectory) throws Exception {
    BidDAO dao =
        new BidDAO(new DatabaseTestSupport(temporaryDirectory)::openConnection);

    assertThrows(IllegalArgumentException.class, () -> dao.findById(null));
    assertThrows(IllegalArgumentException.class, () -> dao.findById(0L));
    assertThrows(IllegalArgumentException.class, () -> dao.findById(-1L));
    assertThrows(IllegalArgumentException.class, () -> dao.findByAuctionId(null));
    assertThrows(IllegalArgumentException.class, () -> dao.findByAuctionId(0L));
    assertThrows(IllegalArgumentException.class, () -> dao.findByAuctionId(-1L));
    assertThrows(IllegalArgumentException.class, () -> dao.findByBidderId(null));
    assertThrows(IllegalArgumentException.class, () -> dao.findByBidderId(0L));
    assertThrows(IllegalArgumentException.class, () -> dao.findByBidderId(-1L));
    assertThrows(IllegalArgumentException.class, () -> dao.findHighestBid(null));
    assertThrows(IllegalArgumentException.class, () -> dao.findHighestBid(0L));
    assertThrows(IllegalArgumentException.class, () -> dao.findHighestBid(-1L));
  }

  @Test
  void findByAuctionIdFiltersAndOrdersChronologically(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);
    prepareAuction(support, 11, 2);
    insertBidRow(support, 30, 10, 1, 100, "2026-01-02T03:04:07Z");
    insertBidRow(support, 20, 10, 1, 100, "2026-01-02T03:04:06Z");
    insertBidRow(support, 10, 10, 1, 100, "2026-01-02T03:04:06Z");
    insertBidRow(support, 40, 11, 2, 100, "2026-01-02T03:04:05Z");

    List<Bid> bids = dao.findByAuctionId(10L);

    assertEquals(List.of(10L, 20L, 30L), bids.stream().map(Bid::getBidId).toList());
    assertTrue(dao.findByAuctionId(999L).isEmpty());
  }

  @Test
  void findByBidderIdFiltersAndOrdersChronologically(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);
    prepareAuction(support, 11, 2);
    insertBidRow(support, 30, 10, 1, 100, "2026-01-02T03:04:07Z");
    insertBidRow(support, 20, 11, 1, 100, "2026-01-02T03:04:06Z");
    insertBidRow(support, 10, 10, 1, 100, "2026-01-02T03:04:06Z");
    insertBidRow(support, 40, 10, 2, 100, "2026-01-02T03:04:05Z");

    List<Bid> bids = dao.findByBidderId(1L);

    assertEquals(List.of(10L, 20L, 30L), bids.stream().map(Bid::getBidId).toList());
    assertTrue(dao.findByBidderId(999L).isEmpty());
  }

  @Test
  void findHighestBidReturnsLargestAmount(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);
    insertBidRow(support, 1, 10, 1, 100, "2026-01-02T03:04:05Z");
    insertBidRow(support, 2, 10, 1, 300, "2026-01-02T03:04:06Z");
    insertBidRow(support, 3, 10, 1, 200, "2026-01-02T03:04:04Z");

    assertEquals(2L, dao.findHighestBid(10L).orElseThrow().getBidId());
  }

  @Test
  void findHighestBidUsesEarliestTimestampToBreakAmountTies(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);
    insertBidRow(support, 1, 10, 1, 300, "2026-01-02T03:04:06Z");
    insertBidRow(support, 2, 10, 1, 300, "2026-01-02T03:04:05Z");

    assertEquals(2L, dao.findHighestBid(10L).orElseThrow().getBidId());
  }

  @Test
  void findHighestBidUsesLowestBidIdForRemainingTies(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);
    insertBidRow(support, 2, 10, 1, 300, "2026-01-02T03:04:05Z");
    insertBidRow(support, 1, 10, 1, 300, "2026-01-02T03:04:05Z");

    assertEquals(1L, dao.findHighestBid(10L).orElseThrow().getBidId());
  }

  @Test
  void findHighestBidReturnsEmptyForAuctionWithoutBids(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);

    assertEquals(Optional.empty(), dao.findHighestBid(10L));
  }

  @Test
  void chronologicalOrderingParsesTextualPrecisionAsInstants(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    BidDAO dao = new BidDAO(support::openConnection);
    prepareAuction(support, 10, 1);
    insertBidRow(support, 2, 10, 1, 100, "2026-01-02T03:04:05.000000000Z");
    insertBidRow(support, 1, 10, 1, 100, "2026-01-02T03:04:05Z");

    List<Bid> bids = dao.findByAuctionId(10L);

    assertEquals(List.of(1L, 2L), bids.stream().map(Bid::getBidId).toList());
  }

  private Bid createBid(
      Long bidderId,
      Long auctionId,
      Long amount,
      Instant timestamp) {
    return new Bid(null, bidderId, auctionId, amount, timestamp);
  }

  private void assertBidFields(
      Bid bid,
      Long bidId,
      Long bidderId,
      Long auctionId,
      Long amount,
      Instant timestamp) {
    assertEquals(bidId, bid.getBidId());
    assertEquals(bidderId, bid.getBidderId());
    assertEquals(auctionId, bid.getAuctionId());
    assertEquals(amount, bid.getAmount());
    assertEquals(timestamp, bid.getTimestamp());
  }

  private void prepareAuction(
      DatabaseTestSupport support,
      int auctionId,
      int bidderId) throws SQLException {
    insertUser(support, bidderId);
    insertItem(support, auctionId, bidderId);
    try (Connection connection = support.openConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                INSERT INTO AUCTIONS (
                    auction_id, item_id, seller_id, starting_price_vnd,
                    start_time_utc, end_time_utc, status
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """)) {
      statement.setInt(1, auctionId);
      statement.setInt(2, auctionId);
      statement.setInt(3, bidderId);
      statement.setLong(4, 0);
      statement.setString(5, "2026-01-01T00:00:00Z");
      statement.setString(6, "2026-01-03T00:00:00Z");
      statement.setString(7, "FINISHED");
      statement.executeUpdate();
    }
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

  private void insertBidRow(
      DatabaseTestSupport support,
      int bidId,
      int auctionId,
      int bidderId,
      long amount,
      String timestamp) throws SQLException {
    try (Connection connection = support.openConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                INSERT INTO BIDS (
                    bid_id, auction_id, bidder_id, amount_vnd, bid_time_utc
                ) VALUES (?, ?, ?, ?, ?)
                """)) {
      statement.setInt(1, bidId);
      statement.setInt(2, auctionId);
      statement.setInt(3, bidderId);
      statement.setLong(4, amount);
      statement.setString(5, timestamp);
      statement.executeUpdate();
    }
  }
}
