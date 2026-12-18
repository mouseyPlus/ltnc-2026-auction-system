package com.auction.database;

import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Item;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Provides SQLite persistence operations for user favorites. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class FavoriteDAO {
  // CHECKSTYLE.ON: AbbreviationAsWordInName
  private static final DateTimeFormatter UTC_TIMESTAMP_FORMAT =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSSSS'Z'")
          .withZone(ZoneOffset.UTC);

  private final ConnectionProvider connectionProvider;

  /** Creates a favorite DAO with the given connection provider. */
  public FavoriteDAO(ConnectionProvider connectionProvider) {
    this.connectionProvider =
        Objects.requireNonNull(connectionProvider, "connectionProvider");
  }

  /**
   * Adds an item to a user's favorites.
   *
   * @return true if this call inserted a favorite, false if it already existed
   * @throws SQLException if persistence fails
   * @throws IllegalArgumentException if either identifier is invalid
   * @throws ItemNotFoundException if the item does not exist
   */
  public boolean addFavorite(long userId, long itemId) throws SQLException {
    validateId(userId, "User ID");
    validateId(itemId, "Item ID");

    try (Connection connection = connectionProvider.getConnection()) {
      requireItemExists(connection, itemId);
      try (PreparedStatement statement =
          connection.prepareStatement(
              """
              INSERT INTO USER_FAVORITES (user_id, item_id, created_at_utc)
              VALUES (?, ?, ?)
              ON CONFLICT (user_id, item_id) DO NOTHING
              """)) {
        statement.setLong(1, userId);
        statement.setLong(2, itemId);
        statement.setString(3, UTC_TIMESTAMP_FORMAT.format(Instant.now()));
        return statement.executeUpdate() == 1;
      }
    }
  }

  /**
   * Removes an item from a user's favorites.
   *
   * @return true if a favorite was removed, false if it was not present
   * @throws SQLException if persistence fails
   * @throws IllegalArgumentException if either identifier is invalid
   * @throws ItemNotFoundException if the item does not exist
   */
  public boolean removeFavorite(long userId, long itemId) throws SQLException {
    validateId(userId, "User ID");
    validateId(itemId, "Item ID");

    try (Connection connection = connectionProvider.getConnection()) {
      requireItemExists(connection, itemId);
      try (PreparedStatement statement =
          connection.prepareStatement(
              "DELETE FROM USER_FAVORITES WHERE user_id = ? AND item_id = ?")) {
        statement.setLong(1, userId);
        statement.setLong(2, itemId);
        return statement.executeUpdate() == 1;
      }
    }
  }

  /**
   * Lists a user's favorites newest-first, with item ID as a deterministic tie-breaker.
   *
   * @param userId positive user ID
   * @return current item data and the favorite timestamp for each saved item
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if userId is not positive
   */
  public List<FavoriteItem> findFavoritesByUserId(long userId) throws SQLException {
    validateId(userId, "User ID");

    String sql =
        """
        SELECT i.item_id, i.owner_id, i.name, i.description, i.category,
               i.created_at_utc, i.is_active, i.location, i.image_path,
               f.created_at_utc AS favorited_at_utc
        FROM USER_FAVORITES f
        JOIN ITEMS i ON i.item_id = f.item_id
        WHERE f.user_id = ?
        ORDER BY f.created_at_utc DESC, i.item_id ASC
        """;
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setLong(1, userId);
      try (ResultSet resultSet = statement.executeQuery()) {
        List<FavoriteItem> favorites = new ArrayList<>();
        while (resultSet.next()) {
          Item item = ItemFactory.createItem(
              resultSet.getLong("item_id"),
              resultSet.getString("name"),
              resultSet.getLong("owner_id"),
              resultSet.getString("description"),
              ItemType.valueOf(resultSet.getString("category")),
              Instant.parse(resultSet.getString("created_at_utc")),
              resultSet.getInt("is_active") != 0,
              resultSet.getString("location"),
              resultSet.getString("image_path"));
          favorites.add(new FavoriteItem(
              item, resultSet.getString("favorited_at_utc")));
        }
        return List.copyOf(favorites);
      }
    }
  }

  /**
   * Adds an auction session to a user's favorites.
   *
   * @return true if this call inserted a favorite, false if it already existed
   * @throws SQLException if persistence fails
   * @throws IllegalArgumentException if either identifier is invalid
   * @throws SessionNotFoundException if the session does not exist
   */
  public boolean addSessionFavorite(long userId, long sessionId) throws SQLException {
    validateId(userId, "User ID");
    validateId(sessionId, "Session ID");

    try (Connection connection = connectionProvider.getConnection()) {
      requireSessionExists(connection, sessionId);
      try (PreparedStatement statement =
          connection.prepareStatement(
              """
              INSERT INTO USER_SESSION_FAVORITES (user_id, session_id, created_at_utc)
              VALUES (?, ?, ?)
              ON CONFLICT (user_id, session_id) DO NOTHING
              """)) {
        statement.setLong(1, userId);
        statement.setLong(2, sessionId);
        statement.setString(3, UTC_TIMESTAMP_FORMAT.format(Instant.now()));
        return statement.executeUpdate() == 1;
      }
    }
  }

  /**
   * Removes an auction session from a user's favorites.
   *
   * @return true if a favorite was removed, false if it was not present
   * @throws SQLException if persistence fails
   * @throws IllegalArgumentException if either identifier is invalid
   * @throws SessionNotFoundException if the session does not exist
   */
  public boolean removeSessionFavorite(long userId, long sessionId) throws SQLException {
    validateId(userId, "User ID");
    validateId(sessionId, "Session ID");

    try (Connection connection = connectionProvider.getConnection()) {
      requireSessionExists(connection, sessionId);
      try (PreparedStatement statement =
          connection.prepareStatement(
              "DELETE FROM USER_SESSION_FAVORITES WHERE user_id = ? AND session_id = ?")) {
        statement.setLong(1, userId);
        statement.setLong(2, sessionId);
        return statement.executeUpdate() == 1;
      }
    }
  }

  /**
   * Lists a user's saved auction sessions newest-first, with session ID as a
   * deterministic tie-breaker.
   *
   * @param userId positive user ID
   * @return current session data and the favorite timestamp for each saved session
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if userId is not positive
   */
  public List<SessionFavoriteItem> findSessionFavoritesByUserId(long userId)
      throws SQLException {
    validateId(userId, "User ID");

    String sql =
        """
        SELECT s.session_id, s.name, s.description, s.location, s.viewing_time,
               s.category, s.start_time_utc, s.end_time_utc,
               s.submission_deadline_utc, s.max_lots, s.status, s.created_at_utc,
               f.created_at_utc AS favorited_at_utc
        FROM USER_SESSION_FAVORITES f
        JOIN AUCTION_SESSIONS s ON s.session_id = f.session_id
        WHERE f.user_id = ?
        ORDER BY f.created_at_utc DESC, s.session_id ASC
        """;
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setLong(1, userId);
      try (ResultSet resultSet = statement.executeQuery()) {
        List<SessionFavoriteItem> favorites = new ArrayList<>();
        while (resultSet.next()) {
          favorites.add(new SessionFavoriteItem(
              SessionDAO.mapSession(resultSet),
              resultSet.getString("favorited_at_utc")));
        }
        return List.copyOf(favorites);
      }
    }
  }

  private static void requireItemExists(Connection connection, long itemId)
      throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT 1 FROM ITEMS WHERE item_id = ?")) {
      statement.setLong(1, itemId);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          throw new ItemNotFoundException(itemId);
        }
      }
    }
  }

  private static void requireSessionExists(Connection connection, long sessionId)
      throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT 1 FROM AUCTION_SESSIONS WHERE session_id = ?")) {
      statement.setLong(1, sessionId);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          throw new SessionNotFoundException(sessionId);
        }
      }
    }
  }

  private static void validateId(long id, String label) {
    if (id <= 0) {
      throw new IllegalArgumentException(label + " must be positive");
    }
  }

  /** Indicates that a favorite operation referenced a missing item. */
  public static final class ItemNotFoundException extends IllegalArgumentException {
    /** Creates an exception for the missing item ID. */
    public ItemNotFoundException(long itemId) {
      super("Item " + itemId + " does not exist.");
    }
  }

  /** Indicates that a favorite operation referenced a missing auction session. */
  public static final class SessionNotFoundException extends IllegalArgumentException {
    /** Creates an exception for the missing session ID. */
    public SessionNotFoundException(long sessionId) {
      super("Auction session " + sessionId + " does not exist.");
    }
  }

  /** An item as currently stored, paired with when the user favorited it. */
  public record FavoriteItem(Item item, String favoritedAtUtc) {
    /** Validates non-null item and timestamp. */
    public FavoriteItem {
      Objects.requireNonNull(item, "item");
      Objects.requireNonNull(favoritedAtUtc, "favoritedAtUtc");
    }
  }

  /** An auction session as currently stored, paired with when the user favorited it. */
  public record SessionFavoriteItem(
      SessionDAO.AuctionSession session, String favoritedAtUtc) {
    /** Validates non-null session and timestamp. */
    public SessionFavoriteItem {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(favoritedAtUtc, "favoritedAtUtc");
    }
  }
}
