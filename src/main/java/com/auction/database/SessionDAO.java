package com.auction.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Provides SQLite persistence operations for auction sessions. */
public class SessionDAO {

  private final ConnectionProvider connectionProvider;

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
              ? """
                INSERT INTO AUCTION_SESSIONS (
                    name, description, category, start_time_utc, end_time_utc,
                    submission_deadline_utc, status, created_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """
              : """
                INSERT INTO AUCTION_SESSIONS (
                    name, description, category, start_time_utc, end_time_utc,
                    submission_deadline_utc, max_lots, status, created_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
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

  public Optional<AuctionSession> findById(Long id) throws SQLException {
    validateId(id);
    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                SELECT session_id, name, description, category, start_time_utc,
                       end_time_utc, submission_deadline_utc, max_lots, status,
                       created_at_utc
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

  public List<AuctionSession> findAll() throws SQLException {
    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                SELECT session_id, name, description, category, start_time_utc,
                       end_time_utc, submission_deadline_utc, max_lots, status,
                       created_at_utc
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

  public boolean updateSession(AuctionSession session) throws SQLException {
    Objects.requireNonNull(session, "session");
    validateId(session.id());
    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                UPDATE AUCTION_SESSIONS
                SET name = ?, description = ?, category = ?, start_time_utc = ?,
                    end_time_utc = ?, submission_deadline_utc = ?, max_lots = ?,
                    status = ?, created_at_utc = ?
                WHERE session_id = ?
                """)) {
      bindSession(statement, session, 1);
      statement.setInt(
          7, session.maxLots() == null ? 15 : session.maxLots());
      statement.setString(8, session.status());
      statement.setString(9, session.createdAtUtc().toString());
      statement.setLong(10, session.id());
      return statement.executeUpdate() > 0;
    }
  }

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

  private static int bindSession(
      PreparedStatement statement,
      AuctionSession session,
      int firstParameter) throws SQLException {
    statement.setString(firstParameter, session.name());
    statement.setString(firstParameter + 1, session.description());
    statement.setString(firstParameter + 2, session.category());
    statement.setString(firstParameter + 3, session.startTimeUtc().toString());
    statement.setString(firstParameter + 4, session.endTimeUtc().toString());
    statement.setString(
        firstParameter + 5, session.submissionDeadlineUtc().toString());
    return firstParameter + 6;
  }

  private static AuctionSession mapSession(ResultSet resultSet)
      throws SQLException {
    return new AuctionSession(
        resultSet.getLong("session_id"),
        resultSet.getString("name"),
        resultSet.getString("description"),
        resultSet.getString("category"),
        Instant.parse(resultSet.getString("start_time_utc")),
        Instant.parse(resultSet.getString("end_time_utc")),
        Instant.parse(resultSet.getString("submission_deadline_utc")),
        resultSet.getInt("max_lots"),
        resultSet.getString("status"),
        Instant.parse(resultSet.getString("created_at_utc")));
  }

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
      String category,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Instant submissionDeadlineUtc,
      Integer maxLots,
      String status,
      Instant createdAtUtc) {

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
          category,
          startTimeUtc,
          endTimeUtc,
          submissionDeadlineUtc,
          null,
          status,
          createdAtUtc);
    }
  }
}
