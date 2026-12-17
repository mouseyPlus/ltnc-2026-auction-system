package com.auction.database;

import com.auction.model.Bid;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Provides SQLite persistence operations for bids. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class BidDAO {

  private static final Comparator<Bid> CHRONOLOGICAL_ORDER =
      Comparator.comparing(Bid::getTimestamp).thenComparing(Bid::getBidId);
  private static final Comparator<Bid> HIGHEST_BID_ORDER =
      Comparator.comparing(Bid::getAmount)
          .reversed()
          .thenComparing(Bid::getTimestamp)
          .thenComparing(Bid::getBidId, Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparing(Bid::getBidderId);

  private final ConnectionProvider connectionProvider;

  /**
   * Creates a bid DAO with a connection provider.
   *
   * @param connectionProvider source of owned SQLite connections
   */
  public BidDAO(ConnectionProvider connectionProvider) {
    this.connectionProvider =
        Objects.requireNonNull(connectionProvider, "connectionProvider");
  }
  // CHECKSTYLE.ON: AbbreviationAsWordInName

  /**
   * Persists a new bid and assigns its generated ID after commit.
   *
   * @param bid new bid with a null ID
   * @return generated positive bid ID
   * @throws SQLException if insertion or transaction management fails
   * @throws IllegalArgumentException if bid is null or has a preassigned ID
   */
  public Long createBid(Bid bid) throws SQLException {
    if (bid == null) {
      throw new IllegalArgumentException("Bid must not be null");
    }
    if (bid.getBidId() != null) {
      throw new IllegalArgumentException("New bids must not have a preassigned id");
    }

    try (Connection connection = connectionProvider.getConnection()) {
      try {
        connection.setAutoCommit(false);

        long generatedId;
        try (PreparedStatement statement =
            connection.prepareStatement(
                """
                INSERT INTO BIDS (auction_id, bidder_id, amount_vnd, bid_time_utc)
                VALUES (?, ?, ?, ?)
                """,
                Statement.RETURN_GENERATED_KEYS)) {
          statement.setLong(1, bid.getAuctionId());
          statement.setLong(2, bid.getBidderId());
          statement.setLong(3, bid.getAmount());
          statement.setString(4, bid.getTimestamp().toString());
          statement.executeUpdate();
          generatedId = readGeneratedId(connection, statement);
        }

        connection.commit();
        bid.assignGeneratedId(generatedId);
        return generatedId;
      } catch (SQLException | RuntimeException failure) {
        rollback(connection, failure);
        throw failure;
      }
    }
  }

  /**
   * Retrieves a bid by generated ID.
   *
   * @param bidId positive persisted bid ID
   * @return bid if found, otherwise empty
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if bidId is null or not positive
   */
  public Optional<Bid> findById(Long bidId) throws SQLException {
    validateId(bidId, "Bid id");

    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                SELECT bid_id, auction_id, bidder_id, amount_vnd, bid_time_utc
                FROM BIDS
                WHERE bid_id = ?
                """)) {
      statement.setLong(1, bidId);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          return Optional.empty();
        }
        return Optional.of(mapBid(resultSet));
      }
    }
  }

  /**
   * Retrieves an auction's bids in chronological order.
   *
   * @param auctionId positive auction ID
   * @return matching bids ordered by timestamp and then bid ID
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if auctionId is null or not positive
   */
  public List<Bid> findByAuctionId(Long auctionId) throws SQLException {
    validateId(auctionId, "Auction id");
    return findBids("auction_id", auctionId, CHRONOLOGICAL_ORDER);
  }

  /** Retrieves an auction's bids using a caller-provided connection. */
  public List<Bid> findByAuctionId(Connection connection, Long auctionId) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validateId(auctionId, "Auction id");
    return findBids(connection, "auction_id", auctionId, CHRONOLOGICAL_ORDER);
  }

  /**
   * Retrieves a bidder's bids in chronological order.
   *
   * @param bidderId positive bidder ID
   * @return matching bids ordered by timestamp and then bid ID
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if bidderId is null or not positive
   */
  public List<Bid> findByBidderId(Long bidderId) throws SQLException {
    validateId(bidderId, "Bidder id");
    return findBids("bidder_id", bidderId, CHRONOLOGICAL_ORDER);
  }

  /**
   * Retrieves the highest bid for an auction using deterministic tie-breakers.
   *
   * @param auctionId positive auction ID
   * @return highest bid if one exists, otherwise empty
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if auctionId is null or not positive
   */
  public Optional<Bid> findHighestBid(Long auctionId) throws SQLException {
    validateId(auctionId, "Auction id");
    List<Bid> bids = findBids("auction_id", auctionId, HIGHEST_BID_ORDER);
    return bids.isEmpty() ? Optional.empty() : Optional.of(bids.get(0));
  }

  /**
   * Returns the deterministic ordering used to select an auction's winning bid.
   *
   * <p>Higher amounts win, followed by earlier timestamps and lower persisted bid IDs.
   * Unpersisted bids sort after persisted bids, then by bidder ID, when all other fields are
   * equal.</p>
   */
  public static Comparator<Bid> highestBidOrder() {
    return HIGHEST_BID_ORDER;
  }

  private List<Bid> findBids(
      String columnName,
      Long id,
      Comparator<Bid> order) throws SQLException {
    try (Connection connection = connectionProvider.getConnection()) {
      return findBids(connection, columnName, id, order);
    }
  }

  private List<Bid> findBids(
      Connection connection,
      String columnName,
      Long id,
      Comparator<Bid> order) throws SQLException {
    String sql =
        """
        SELECT bid_id, auction_id, bidder_id, amount_vnd, bid_time_utc
        FROM BIDS
        WHERE %s = ?
        """.formatted(columnName);
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setLong(1, id);
      try (ResultSet resultSet = statement.executeQuery()) {
        List<Bid> bids = new ArrayList<>();
        while (resultSet.next()) {
          bids.add(mapBid(resultSet));
        }
        bids.sort(order);
        return bids;
      }
    }
  }

  private Bid mapBid(ResultSet resultSet) throws SQLException {
    return new Bid(
        resultSet.getLong("bid_id"),
        resultSet.getLong("bidder_id"),
        resultSet.getLong("auction_id"),
        resultSet.getLong("amount_vnd"),
        Instant.parse(resultSet.getString("bid_time_utc")));
  }

  private long readGeneratedId(
      Connection connection,
      PreparedStatement insertStatement) throws SQLException {
    try (ResultSet generatedKeys = insertStatement.getGeneratedKeys()) {
      if (generatedKeys.next()) {
        long id = generatedKeys.getLong(1);
        if (id > 0) {
          return id;
        }
      }
    }

    try (Statement statement = connection.createStatement();
        ResultSet resultSet =
            statement.executeQuery("SELECT last_insert_rowid()")) {
      if (resultSet.next()) {
        long id = resultSet.getLong(1);
        if (id > 0) {
          return id;
        }
      }
    }
    throw new SQLException("SQLite did not return a generated bid id");
  }

  private static void validateId(Long id, String label) {
    if (id == null || id <= 0) {
      throw new IllegalArgumentException(label + " must be positive");
    }
  }

  private void rollback(Connection connection, Throwable failure) {
    try {
      connection.rollback();
    } catch (SQLException rollbackFailure) {
      failure.addSuppressed(rollbackFailure);
    }
  }
}
