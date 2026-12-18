package com.auction.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.FavoriteDAO;
import com.auction.database.ItemDAO;
import com.auction.enums.AuctionStatus;
import com.auction.model.Auction;
import com.auction.model.Bid;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionServiceWonLotsTest {
  private static final Instant BID_TIME_ONE = Instant.parse("2026-01-02T10:00:00Z");
  private static final Instant BID_TIME_TWO = Instant.parse("2026-01-02T10:00:01Z");
  private static final Instant AUCTION_START = Instant.parse("2026-01-01T00:00:00Z");

  @TempDir
  Path temporaryDirectory;

  private AuctionDAO auctionDao;
  private BidDAO bidDao;
  private AuctionServiceImplement service;

  @BeforeEach
  void setUp() throws Exception {
    String jdbcUrl =
        "jdbc:sqlite:" + temporaryDirectory.resolve("won-lots.db").toAbsolutePath();
    ConnectionProvider provider = () -> {
      Connection connection = DriverManager.getConnection(jdbcUrl);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA foreign_keys = ON");
      }
      return connection;
    };
    try (Connection connection = provider.getConnection()) {
      DatabaseInitializer.initialize(connection);
    }
    seedUsers(provider);
    auctionDao = new AuctionDAO(provider);
    bidDao = new BidDAO(provider);
    service = new AuctionServiceImplement(
        auctionDao, bidDao, new ItemDAO(provider), null, new FavoriteDAO(provider));
  }

  @Test
  void returnsOnlyFinishedAuctionsWonByTheUserUsingTheExistingTieBreakRule()
      throws Exception {
    insertAuction(101, "FINISHED", "2026-01-08T00:00:00Z", true);
    insertBid(1001, 101, 1, 1_000, BID_TIME_ONE);
    insertBid(1002, 101, 2, 900, BID_TIME_TWO);

    insertAuction(102, "FINISHED", "2026-01-07T00:00:00Z", true);
    insertBid(1003, 102, 1, 1_000, BID_TIME_ONE);
    insertBid(1004, 102, 2, 1_100, BID_TIME_TWO);

    insertAuction(103, "RUNNING", "2026-01-12T00:00:00Z", true);
    insertBid(1005, 103, 1, 2_000, BID_TIME_ONE);
    insertAuction(104, "OPEN", "2026-01-13T00:00:00Z", true);
    insertBid(1006, 104, 1, 2_000, BID_TIME_ONE);
    insertAuction(105, "CANCELED", "2026-01-14T00:00:00Z", true);
    insertBid(1007, 105, 1, 3_000, BID_TIME_ONE);
    insertAuction(106, "FINISHED", "2026-01-06T00:00:00Z", true);

    insertAuction(107, "FINISHED", "2026-01-11T00:00:00Z", true);
    insertBid(1008, 107, 1, 1_200, BID_TIME_ONE);
    insertBid(1009, 107, 2, 1_500, BID_TIME_TWO);

    insertAuction(108, "FINISHED", "2026-01-09T00:00:00Z", true);
    insertBid(1010, 108, 1, 5_000, BID_TIME_ONE);

    insertAuction(109, "FINISHED", "2026-01-10T00:00:00Z", true);
    insertBid(1011, 109, 2, 6_000, BID_TIME_ONE);
    insertBid(1012, 109, 1, 6_000, BID_TIME_TWO);

    insertAuction(110, "FINISHED", "2026-01-10T00:00:00Z", false);
    insertBid(1110, 110, 1, 7_000, BID_TIME_ONE);
    insertBid(1111, 110, 2, 7_000, BID_TIME_ONE);

    List<AuctionService.WonLotEntry> wonLots = service.listWonLots(1);

    assertEquals(List.of(110L, 108L, 101L),
        wonLots.stream().map(lot -> lot.auction().getId()).toList());
    assertEquals(7_000L, wonLots.getFirst().winningAmountVnd());
    assertEquals(BID_TIME_ONE, wonLots.getFirst().winningBidTimeUtc());
    assertEquals("Item 110", wonLots.getFirst().item().getName());
    assertFalse(wonLots.getFirst().item().isActive());
    assertEquals(AuctionStatus.FINISHED, wonLots.getFirst().auction().getStatus());

    Auction tiedAuction = service.findAuction(110L);
    assertEquals(1L, service.getHighestBid(tiedAuction).getBidderId());
    assertEquals(1110L, service.getHighestBid(tiedAuction).getBidId());
    assertEquals(
        bidDao.findHighestBid(110L).orElseThrow().getBidId(),
        service.getHighestBid(tiedAuction).getBidId());
    Auction timestampTiedAuction = service.findAuction(109L);
    assertEquals(2L, service.getHighestBid(timestampTiedAuction).getBidderId());
    assertEquals(
        bidDao.findHighestBid(109L).orElseThrow().getBidId(),
        service.getHighestBid(timestampTiedAuction).getBidId());
  }

  @Test
  void returnsEmptyWhenUserHasNoFinishedWinningAuctions() throws Exception {
    insertAuction(201, "FINISHED", "2026-01-08T00:00:00Z", true);
    insertBid(2001, 201, 2, 1_000, BID_TIME_ONE);
    insertAuction(202, "RUNNING", "2026-01-09T00:00:00Z", true);
    insertBid(2002, 202, 1, 1_000, BID_TIME_ONE);

    assertTrue(service.listWonLots(1).isEmpty());
    assertTrue(service.listWonLots(2).size() == 1);
    assertFalse(service.listWonLots(1).stream()
        .anyMatch(lot -> lot.auction().getStatus() != AuctionStatus.FINISHED));
  }

  @Test
  void ranksPersistedBidsByInstantPrecisionAndUsesBidIdOnlyForExactTimestampTies()
      throws Exception {
    insertAuction(301, "FINISHED", "2026-01-08T00:00:00Z", true);
    insertBidTimestamp(3001, 301, 2, 1_000, "2026-01-02T10:00:00.100Z");
    insertBidTimestamp(3002, 301, 1, 1_000, "2026-01-02T10:00:00Z");

    insertAuction(302, "FINISHED", "2026-01-09T00:00:00Z", true);
    insertBidTimestamp(3003, 302, 2, 1_000, "2026-01-02T10:00:00.123456789Z");
    insertBidTimestamp(3004, 302, 1, 1_000, "2026-01-02T10:00:00.123456788Z");

    insertAuction(303, "FINISHED", "2026-01-10T00:00:00Z", true);
    insertBidTimestamp(3006, 303, 1, 1_000, "2026-01-02T10:00:00.100000000Z");
    insertBidTimestamp(3005, 303, 2, 1_000, "2026-01-02T10:00:00.1Z");

    List<AuctionService.WonLotEntry> wonLots = service.listWonLots(1);
    assertEquals(List.of(302L, 301L),
        wonLots.stream().map(lot -> lot.auction().getId()).toList());

    for (long auctionId : List.of(301L, 302L, 303L)) {
      Bid serviceWinner = service.getHighestBid(service.findAuction(auctionId));
      Bid daoWinner = bidDao.findHighestBid(auctionId).orElseThrow();
      assertEquals(daoWinner.getBidId(), serviceWinner.getBidId());
    }
    assertEquals(3002L, service.getHighestBid(service.findAuction(301L)).getBidId());
    assertEquals(3004L, service.getHighestBid(service.findAuction(302L)).getBidId());
    assertEquals(3005L, service.getHighestBid(service.findAuction(303L)).getBidId());
    assertEquals(
        Instant.parse("2026-01-02T10:00:00.123456788Z"),
        wonLots.getFirst().winningBidTimeUtc());
    assertEquals(
        Instant.parse("2026-01-02T10:00:00Z"),
        wonLots.get(1).winningBidTimeUtc());
  }

  @Test
  void unpersistedExactTiesUseBidderIdInsteadOfEncounterOrder() {
    Auction firstOrder = new Auction(
        401L, 1L, 3L, 0L, AUCTION_START, AUCTION_START.plusSeconds(60), AuctionStatus.RUNNING);
    firstOrder.addBid(new Bid(null, 9L, 401L, 1_000L, BID_TIME_ONE));
    firstOrder.addBid(new Bid(null, 4L, 401L, 1_000L, BID_TIME_ONE));

    Auction reverseOrder = new Auction(
        402L, 1L, 3L, 0L, AUCTION_START, AUCTION_START.plusSeconds(60), AuctionStatus.RUNNING);
    reverseOrder.addBid(new Bid(null, 4L, 402L, 1_000L, BID_TIME_ONE));
    reverseOrder.addBid(new Bid(null, 9L, 402L, 1_000L, BID_TIME_ONE));

    assertEquals(4L, service.determineWinner(firstOrder).getBidderId());
    assertEquals(4L, service.determineWinner(reverseOrder).getBidderId());
  }

  private void insertAuction(
      long auctionId, String status, String endTimeUtc, boolean activeItem) throws Exception {
    try (Connection connection = connection();
         PreparedStatement item = connection.prepareStatement(
             "INSERT INTO ITEMS (item_id, owner_id, name, description, location, "
                 + "category, created_at_utc, is_active) "
                 + "VALUES (?, 3, ?, 'Won-lot item', 'Hanoi', 'ART', ?, ?)")) {
      item.setLong(1, auctionId + 1_000);
      item.setString(2, "Item " + auctionId);
      item.setString(3, AUCTION_START.toString());
      item.setInt(4, activeItem ? 1 : 0);
      item.executeUpdate();
    }
    try (Connection connection = connection();
         PreparedStatement auction = connection.prepareStatement(
             "INSERT INTO AUCTIONS (auction_id, item_id, seller_id, starting_price_vnd, "
                 + "start_time_utc, end_time_utc, status) VALUES (?, ?, 3, 100, ?, ?, ?)")) {
      auction.setLong(1, auctionId);
      auction.setLong(2, auctionId + 1_000);
      auction.setString(3, AUCTION_START.toString());
      auction.setString(4, endTimeUtc);
      auction.setString(5, status);
      auction.executeUpdate();
    }
  }

  private void insertBid(
      long bidId, long auctionId, long bidderId, long amount, Instant timestamp)
      throws Exception {
    insertBidTimestamp(bidId, auctionId, bidderId, amount, timestamp.toString());
  }

  private void insertBidTimestamp(
      long bidId, long auctionId, long bidderId, long amount, String timestamp)
      throws Exception {
    try (Connection connection = connection();
         PreparedStatement bid = connection.prepareStatement(
             "INSERT INTO BIDS (bid_id, auction_id, bidder_id, amount_vnd, bid_time_utc) "
                 + "VALUES (?, ?, ?, ?, ?)")) {
      bid.setLong(1, bidId);
      bid.setLong(2, auctionId);
      bid.setLong(3, bidderId);
      bid.setLong(4, amount);
      bid.setString(5, timestamp);
      bid.executeUpdate();
    }
  }

  private void seedUsers(ConnectionProvider provider) throws Exception {
    try (Connection connection = provider.getConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES "
              + "(1, 'bidder-one', 'one@example.test', '0900000001', 'hash', 'One', "
              + "'2026-01-01T00:00:00Z'), "
              + "(2, 'bidder-two', 'two@example.test', '0900000002', 'hash', 'Two', "
              + "'2026-01-01T00:00:00Z'), "
              + "(3, 'seller', 'seller@example.test', '0900000003', 'hash', 'Seller', "
              + "'2026-01-01T00:00:00Z')");
    }
  }

  private Connection connection() throws Exception {
    return DriverManager.getConnection(
        "jdbc:sqlite:" + temporaryDirectory.resolve("won-lots.db").toAbsolutePath());
  }
}
