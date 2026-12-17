package com.auction.database;

import com.auction.enums.AuctionStatus;
import com.auction.model.Auction;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Provides SQLite persistence operations for auctions. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class AuctionDAO {

  private final ConnectionProvider connectionProvider;

  /**
   * Creates an auction DAO with a connection provider.
   *
   * @param connectionProvider source of owned SQLite connections
   */
  public AuctionDAO(ConnectionProvider connectionProvider) {
    this.connectionProvider =
        Objects.requireNonNull(connectionProvider, "connectionProvider");
  }
  // CHECKSTYLE.ON: AbbreviationAsWordInName

  /**
   * Persists a new auction and assigns its generated ID after commit.
   *
   * @param auction new auction with a null ID
   * @return generated positive auction ID
   * @throws SQLException if insertion or transaction management fails
   * @throws IllegalArgumentException if auction is null or has a preassigned ID
   */
  public Long createAuction(Auction auction) throws SQLException {
    return createAuction(auction, auction == null ? null : auction.getSessionId());
  }

  /**
   * Persists a new auction, optionally linking it to an auction session.
   *
   * @param auction new auction with a null ID
   * @param sessionId session ID, or null for a sessionless auction
   * @return generated positive auction ID
   * @throws SQLException if insertion or transaction management fails
   * @throws IllegalArgumentException if auction is null or has a preassigned ID
   */
  public Long createAuction(Auction auction, Long sessionId) throws SQLException {
    if (auction == null) {
      throw new IllegalArgumentException("Auction must not be null");
    }
    if (auction.getId() != null) {
      throw new IllegalArgumentException(
          "New auctions must not have a preassigned id");
    }

    try (Connection connection = connectionProvider.getConnection()) {
      try {
        connection.setAutoCommit(false);

        long generatedId;
        try (PreparedStatement statement =
                 connection.prepareStatement(
                     """
                     INSERT INTO AUCTIONS (
                         item_id, seller_id, starting_price_vnd,
                         start_time_utc, end_time_utc, status, session_id
                     ) VALUES (?, ?, ?, ?, ?, ?, ?)
                     """,
                     Statement.RETURN_GENERATED_KEYS)) {
          statement.setLong(1, auction.getItemId());
          statement.setLong(2, auction.getSellerId());
          statement.setLong(3, auction.getStartingPrice());
          statement.setString(4, auction.getStartTimeUtc().toString());
          statement.setString(5, auction.getEndTimeUtc().toString());
          statement.setString(6, auction.getStatus().name());
          if (sessionId == null) {
            statement.setNull(7, java.sql.Types.INTEGER);
          } else {
            statement.setLong(7, sessionId);
          }
          statement.executeUpdate();
          generatedId = readGeneratedId(connection, statement);
        }

        connection.commit();
        auction.setSessionId(sessionId);
        auction.assignGeneratedId(generatedId);
        return generatedId;
      } catch (SQLException | RuntimeException failure) {
        rollback(connection, failure);
        throw failure;
      }
    }
  }

  /**
   * Retrieves an auction by generated ID without loading bid history.
   *
   * @param id positive persisted auction ID
   * @return auction if found, otherwise empty
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if id is null or not positive
   */
  public Optional<Auction> findById(Long id) throws SQLException {
    validateId(id, "Auction id");

    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT auction_id, item_id, seller_id, starting_price_vnd,
                        start_time_utc, end_time_utc, status, session_id
                 FROM AUCTIONS
                 WHERE auction_id = ?
                 """)) {
      statement.setLong(1, id);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          return Optional.empty();
        }
        return Optional.of(mapAuction(resultSet));
      }
    }
  }

  /**
   * Retrieves all auctions in generated-ID order.
   *
   * @return all persisted auctions
   * @throws SQLException if lookup fails
   */
  public List<Auction> findAll() throws SQLException {
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT auction_id, item_id, seller_id, starting_price_vnd,
                        start_time_utc, end_time_utc, status, session_id
                 FROM AUCTIONS
                 ORDER BY auction_id ASC
                 """);
         ResultSet resultSet = statement.executeQuery()) {
      List<Auction> auctions = new ArrayList<>();
      while (resultSet.next()) {
        auctions.add(mapAuction(resultSet));
      }
      return auctions;
    }
  }

  /**
   * Retrieves auctions for an item in generated-ID order.
   *
   * @param itemId positive item ID
   * @return matching persisted auctions
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if itemId is null or not positive
   */
  public List<Auction> findByItemId(Long itemId) throws SQLException {
    validateId(itemId, "Item id");

    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT auction_id, item_id, seller_id, starting_price_vnd,
                        start_time_utc, end_time_utc, status, session_id
                 FROM AUCTIONS
                 WHERE item_id = ?
                 ORDER BY auction_id ASC
                 """)) {
      statement.setLong(1, itemId);
      try (ResultSet resultSet = statement.executeQuery()) {
        List<Auction> auctions = new ArrayList<>();
        while (resultSet.next()) {
          auctions.add(mapAuction(resultSet));
        }
        return auctions;
      }
    }
  }

  /**
   * Retrieves auctions for a seller in generated-ID order.
   *
   * @param sellerId positive seller ID
   * @return matching persisted auctions
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if sellerId is null or not positive
   */
  public List<Auction> findBySellerId(Long sellerId) throws SQLException {
    validateId(sellerId, "Seller id");

    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT auction_id, item_id, seller_id, starting_price_vnd,
                        start_time_utc, end_time_utc, status, session_id
                 FROM AUCTIONS
                 WHERE seller_id = ?
                 ORDER BY auction_id ASC
                 """)) {
      statement.setLong(1, sellerId);
      try (ResultSet resultSet = statement.executeQuery()) {
        List<Auction> auctions = new ArrayList<>();
        while (resultSet.next()) {
          auctions.add(mapAuction(resultSet));
        }
        return auctions;
      }
    }
  }

  /**
   * Retrieves auctions with the given status in generated-ID order.
   *
   * @param status non-null auction status
   * @return matching persisted auctions
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if status is null
   */
  public List<Auction> findByStatus(AuctionStatus status) throws SQLException {
    if (status == null) {
      throw new IllegalArgumentException("Auction status must not be null");
    }

    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT auction_id, item_id, seller_id, starting_price_vnd,
                        start_time_utc, end_time_utc, status, session_id
                 FROM AUCTIONS
                 WHERE status = ?
                 ORDER BY auction_id ASC
                 """)) {
      statement.setString(1, status.name());
      try (ResultSet resultSet = statement.executeQuery()) {
        List<Auction> auctions = new ArrayList<>();
        while (resultSet.next()) {
          auctions.add(mapAuction(resultSet));
        }
        return auctions;
      }
    }
  }

  /**
   * Updates all persisted fields except the generated ID.
   *
   * @param auction auction with a positive persisted ID
   * @return whether a row was updated
   * @throws SQLException if update fails
   * @throws IllegalArgumentException if auction is null or has no positive ID
   */
  public boolean updateAuction(Auction auction) throws SQLException {
    if (auction == null) {
      throw new IllegalArgumentException("Auction must not be null");
    }
    validateId(auction.getId(), "Auction id");

    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 UPDATE AUCTIONS
                 SET item_id = ?, seller_id = ?, starting_price_vnd = ?,
                     start_time_utc = ?, end_time_utc = ?, status = ?
                 WHERE auction_id = ?
                 """)) {
      statement.setLong(1, auction.getItemId());
      statement.setLong(2, auction.getSellerId());
      statement.setLong(3, auction.getStartingPrice());
      statement.setString(4, auction.getStartTimeUtc().toString());
      statement.setString(5, auction.getEndTimeUtc().toString());
      statement.setString(6, auction.getStatus().name());
      statement.setLong(7, auction.getId());
      return statement.executeUpdate() > 0;
    }
  }

  /**
   * Counts all submitted auctions occupying slots in a specific session.
   *
   * @param sessionId positive session ID
   * @return number of occupied lots in the session
   * @throws SQLException if a database error occurs
   * @throws IllegalArgumentException if sessionId is not positive
   */
  public int countBySessionId(long sessionId) throws SQLException {
    validateId(sessionId, "Session id");
    String sql =
        """
        SELECT COUNT(*)
        FROM AUCTIONS
        WHERE session_id = ?
        """;
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setLong(1, sessionId);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next() ? resultSet.getInt(1) : 0;
      }
    }
  }

  /**
   * Counts submitted auctions occupying slots grouped by session ID.
   *
   * @return map of {@code sessionId -> currentLots}
   * @throws SQLException if a database error occurs
   */
  public Map<Long, Integer> countLotsBySession() throws SQLException {
    String sql =
        """
        SELECT session_id, COUNT(*) AS lot_count
        FROM AUCTIONS
        WHERE session_id IS NOT NULL
        GROUP BY session_id
        """;
    Map<Long, Integer> counts = new HashMap<>();
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement = connection.prepareStatement(sql);
         ResultSet resultSet = statement.executeQuery()) {
      while (resultSet.next()) {
        counts.put(resultSet.getLong("session_id"), resultSet.getInt("lot_count"));
      }
    }
    return counts;
  }

  private Auction mapAuction(ResultSet resultSet) throws SQLException {
    Auction auction =
        new Auction(
            resultSet.getLong("auction_id"),
            resultSet.getLong("item_id"),
            resultSet.getLong("seller_id"),
            resultSet.getLong("starting_price_vnd"),
            Instant.parse(resultSet.getString("start_time_utc")),
            Instant.parse(resultSet.getString("end_time_utc")),
            AuctionStatus.valueOf(resultSet.getString("status")));
    long sessionId = resultSet.getLong("session_id");
    auction.setSessionId(resultSet.wasNull() ? null : sessionId);
    return auction;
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
    throw new SQLException("SQLite did not return a generated auction id");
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