package com.auction.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** Provides SQLite persistence operations for auction sessions. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class SessionDAO {

  private final ConnectionProvider connectionProvider;

  /**
   * Creates a session DAO using the specified connection provider.
   *
   * @param connectionProvider provider used to obtain database connections
   */
  public SessionDAO(ConnectionProvider connectionProvider) {
    this.connectionProvider =
        Objects.requireNonNull(connectionProvider, "connectionProvider");
  }

  /**
   * Creates a session and returns its generated database ID.
   *
   * @param session session with a null ID
   * @return generated session ID
   * @throws SQLException if insertion fails
   */
  public Long createSession(AuctionSession session) throws SQLException {
    Objects.requireNonNull(session, "session");
    if (session.id() != null) {
      throw new IllegalArgumentException("New sessions must not have a preassigned id");
    }

    try (Connection connection = connectionProvider.getConnection()) {
      String insertSql =
          session.maxLots() == null
              ?
                """
                INSERT INTO AUCTION_SESSIONS (
                    name, description, location, viewing_time, category,
                    start_time_utc, end_time_utc,
                    submission_deadline_utc, status, created_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """
              :
                """
                INSERT INTO AUCTION_SESSIONS (
                    name, description, location, viewing_time, category,
                    start_time_utc, end_time_utc,
                    submission_deadline_utc, max_lots, status, created_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
      try (PreparedStatement statement =
               connection.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS)) {
        int nextParameter = bindSession(statement, session, 1);
        if (session.maxLots() != null) {
          statement.setInt(nextParameter++, session.maxLots());
        }
        statement.setString(nextParameter++, session.status());
        statement.setString(nextParameter, session.createdAtUtc().toString());
        statement.executeUpdate();
        try (ResultSet keys = statement.getGeneratedKeys()) {
          if (keys.next() && keys.getLong(1) > 0) {
            return keys.getLong(1);
          }
        }
        try (Statement fallback = connection.createStatement();
             ResultSet resultSet =
                 fallback.executeQuery("SELECT last_insert_rowid()")) {
          if (resultSet.next() && resultSet.getLong(1) > 0) {
            return resultSet.getLong(1);
          }
        }
      }
      throw new SQLException("SQLite did not return a generated session id");
    }
  }

  /**
   * Finds an auction session by its database ID.
   *
   * @param id positive database ID of the session
   * @return an optional containing the session if it exists, or empty otherwise
   * @throws SQLException if a database access error occurs
   * @throws IllegalArgumentException if the ID is null or not positive
   */
  public Optional<AuctionSession> findById(Long id) throws SQLException {
    validateId(id);
    try (Connection connection = connectionProvider.getConnection()) {
      return findById(connection, id);
    }
  }

  /** Finds an auction session using a caller-provided connection. */
  public Optional<AuctionSession> findById(Connection connection, Long id)
      throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validateId(id);
    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT session_id, name, description, location, viewing_time,
                        category, start_time_utc, end_time_utc,
                        submission_deadline_utc, max_lots, status, created_at_utc
                 FROM AUCTION_SESSIONS
                 WHERE session_id = ?
                 """)) {
      statement.setLong(1, id);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next()
            ? Optional.of(mapSession(resultSet))
            : Optional.empty();
      }
    }
  }

  /**
   * Seeds default open auction sessions for each category when the table is empty.
   *
   * @return number of sessions inserted (0 if sessions already exist)
   * @throws SQLException if checking or inserting sessions fails
   */
  public int seedDefaultSessionsIfEmpty() throws SQLException {
    try (Connection connection = connectionProvider.getConnection();
         Statement countStmt = connection.createStatement();
         ResultSet countRs = countStmt.executeQuery("SELECT COUNT(*) FROM AUCTION_SESSIONS")) {
      if (countRs.next() && countRs.getInt(1) > 0) {
        return 0;
      }
    }

    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    Instant deadline = now.plus(2, ChronoUnit.DAYS);
    Instant start = now.plus(3, ChronoUnit.DAYS);
    Instant end = now.plus(5, ChronoUnit.DAYS);
    List<AuctionSession> defaults = List.of(
        new AuctionSession(
            null,
            "Fine Art Showcase",
            "Curated paintings, prints, and sculptures",
            "ART",
            start,
            end,
            deadline,
            15,
            "OPEN",
            now),
        new AuctionSession(
            null,
            "Luxury Jewelry & Watches",
            "Certified fine jewelry and timepieces",
            "JEWELRY",
            start,
            end,
            deadline,
            15,
            "OPEN",
            now),
        new AuctionSession(
            null,
            "Collector Vehicles Auction",
            "Classic and luxury automobiles",
            "VEHICLE",
            start,
            end,
            deadline,
            15,
            "OPEN",
            now));
    for (AuctionSession session : defaults) {
      createSession(session);
    }
    return defaults.size();
  }

  /**
   * Retrieves all auction sessions from the database.
   *
   * <p>Sessions are ordered by their database IDs in ascending order.</p>
   *
   * @return list of all persisted auction sessions; never {@code null}
   * @throws SQLException if a database access error occurs
   */
  public List<AuctionSession> findAll() throws SQLException {
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT session_id, name, description, location, viewing_time,
                        category, start_time_utc, end_time_utc,
                        submission_deadline_utc, max_lots, status, created_at_utc
                 FROM AUCTION_SESSIONS
                 ORDER BY session_id
                 """);
         ResultSet resultSet = statement.executeQuery()) {
      List<AuctionSession> sessions = new ArrayList<>();
      while (resultSet.next()) {
        sessions.add(mapSession(resultSet));
      }
      return sessions;
    }
  }

  /**
   * Updates an existing auction session in the database.
   *
   * @param session session containing the updated values and an existing ID
   * @return {@code true} if a database row was updated; {@code false} otherwise
   * @throws SQLException if a database access error occurs
   * @throws IllegalArgumentException if the session ID is null or not positive
   * @throws NullPointerException if the session is {@code null}
   */
  public boolean updateSession(AuctionSession session) throws SQLException {
    Objects.requireNonNull(session, "session");
    validateId(session.id());
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 UPDATE AUCTION_SESSIONS
                 SET name = ?, description = ?, location = ?, viewing_time = ?,
                     category = ?, start_time_utc = ?, end_time_utc = ?,
                     submission_deadline_utc = ?, max_lots = ?, status = ?,
                     created_at_utc = ?
                 WHERE session_id = ?
                 """)) {
      bindSession(statement, session, 1);
      statement.setInt(
          9, session.maxLots() == null ? 15 : session.maxLots());
      statement.setString(10, session.status());
      statement.setString(11, session.createdAtUtc().toString());
      statement.setLong(12, session.id());
      return statement.executeUpdate() > 0;
    }
  }

  /**
   * Deletes an auction session by its database ID.
   *
   * @param id positive database ID of the session to delete
   * @return {@code true} if a row was deleted; {@code false} if no row matched
   * @throws SQLException if a database access error occurs
   * @throws IllegalArgumentException if the ID is null or not positive
   */
  public boolean deleteSession(Long id) throws SQLException {
    validateId(id);
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 "DELETE FROM AUCTION_SESSIONS WHERE session_id = ?")) {
      statement.setLong(1, id);
      return statement.executeUpdate() > 0;
    }
  }

  /**
   * Binds the common auction session fields to a prepared SQL statement.
   *
   * <p>The ID, maximum lot count, status, and creation timestamp are not
   * bound by this helper.</p>
   *
   * @param statement prepared statement receiving the values
   * @param session session containing the values to bind
   * @param firstParameter index of the first SQL parameter
   * @return index of the next unbound SQL parameter
   * @throws SQLException if a parameter cannot be bound
   */
  private static int bindSession(
      PreparedStatement statement,
      AuctionSession session,
      int firstParameter) throws SQLException {
    statement.setString(firstParameter, session.name());
    statement.setString(firstParameter + 1, session.description());
    statement.setString(firstParameter + 2, session.location());
    statement.setString(firstParameter + 3, session.viewingTime());
    statement.setString(firstParameter + 4, session.category());
    statement.setString(firstParameter + 5, session.startTimeUtc().toString());
    statement.setString(firstParameter + 6, session.endTimeUtc().toString());
    statement.setString(
        firstParameter + 7, session.submissionDeadlineUtc().toString());
    return firstParameter + 8;
  }

  /**
   * Converts the current result set row into an auction session record.
   *
   * <p>Package-private so favorite queries can reuse the exact session mapping.</p>
   *
   * @param resultSet result set positioned at the row to convert
   * @return auction session represented by the current row
   * @throws SQLException if a column cannot be read
   */
  static AuctionSession mapSession(ResultSet resultSet)
      throws SQLException {
    return new AuctionSession(
        resultSet.getLong("session_id"),
        resultSet.getString("name"),
        resultSet.getString("description"),
        resultSet.getString("location"),
        resultSet.getString("viewing_time"),
        resultSet.getString("category"),
        Instant.parse(resultSet.getString("start_time_utc")),
        Instant.parse(resultSet.getString("end_time_utc")),
        Instant.parse(resultSet.getString("submission_deadline_utc")),
        resultSet.getInt("max_lots"),
        resultSet.getString("status"),
        Instant.parse(resultSet.getString("created_at_utc")));
  }

  /**
   * Validates that a session database ID is present and positive.
   *
   * @param id database ID to validate
   * @throws IllegalArgumentException if the ID is null or not positive
   */
  private static void validateId(Long id) {
    if (id == null || id <= 0) {
      throw new IllegalArgumentException("Session id must be positive");
    }
  }

  /** Database representation of an auction session. */
  public record AuctionSession(
      Long id,
      String name,
      String description,
      String location,
      String viewingTime,
      String category,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Instant submissionDeadlineUtc,
      Integer maxLots,
      String status,
      Instant createdAtUtc) {

    /**
     * Database representation of an auction session.
     *
     * <p>This record stores the session's identifying information, category,
     * schedule, optional lot limit, status, and creation timestamp.</p>
     *
     * @param id database ID; {@code null} for a new session
     * @param name session name
     * @param description session description
     * @param location optional session-level location; may be {@code null}
     * @param viewingTime optional session-level viewing-time information;
     *     may be {@code null}
     * @param category session category
     * @param startTimeUtc scheduled session start time in UTC
     * @param endTimeUtc scheduled session end time in UTC
     * @param submissionDeadlineUtc deadline for submitting items to the session
     * @param maxLots optional maximum lot count
     * @param status current session status
     * @param createdAtUtc timestamp when the session was created
     */
    public AuctionSession {
    }

    /**
     * Creates a session without location or viewing-time data.
     *
     * @param id database ID; {@code null} for a new session
     * @param name session name
     * @param description session description
     * @param category session category
     * @param startTimeUtc scheduled session start time in UTC
     * @param endTimeUtc scheduled session start time in UTC
     * @param submissionDeadlineUtc deadline for submitting items to the session
     * @param maxLots optional maximum lot count
     * @param status current session status
     * @param createdAtUtc timestamp when the session was created
     */
    public AuctionSession(
        Long id,
        String name,
        String description,
        String category,
        Instant startTimeUtc,
        Instant endTimeUtc,
        Instant submissionDeadlineUtc,
        Integer maxLots,
        String status,
        Instant createdAtUtc) {
      this(
          id,
          name,
          description,
          null,
          null,
          category,
          startTimeUtc,
          endTimeUtc,
          submissionDeadlineUtc,
          maxLots,
          status,
          createdAtUtc);
    }

    /**
     * Database representation of an auction session without location or
     * viewing-time data.
     *
     * @param id database ID; {@code null} for a new session
     * @param name session name
     * @param description session description
     * @param category session category
     * @param startTimeUtc scheduled session start time in UTC
     * @param endTimeUtc scheduled session end time in UTC
     * @param submissionDeadlineUtc deadline for submitting items to the session
     * @param status current session status
     * @param createdAtUtc timestamp when the session was created
     */
    public AuctionSession(
        Long id,
        String name,
        String description,
        String category,
        Instant startTimeUtc,
        Instant endTimeUtc,
        Instant submissionDeadlineUtc,
        String status,
        Instant createdAtUtc) {
      this(
          id,
          name,
          description,
          null,
          null,
          category,
          startTimeUtc,
          endTimeUtc,
          submissionDeadlineUtc,
          null,
          status,
          createdAtUtc);
    }

    /**
     * Returns whether the session is visible to buyers.
     *
     * <p>Public visibility is an explicit allow-list of buyer-facing lifecycle
     * statuses: {@code OPEN}, {@code CLOSED}, {@code COMPLETED}, and
     * {@code CANCELED}. {@code DRAFT} sessions stay private, as do sessions with
     * a missing or unrecognized status. Visibility is independent of the
     * submission deadline and of seller submission eligibility.</p>
     *
     * @return true if the session may be displayed publicly
     */
    public boolean isPubliclyVisible() {
      if (status == null) {
        return false;
      }
      return switch (status.trim().toUpperCase(Locale.ENGLISH)) {
        case "OPEN", "CLOSED", "COMPLETED", "CANCELED" -> true;
        case "DRAFT" -> false;
        default -> false;
      };
    }
  }
}