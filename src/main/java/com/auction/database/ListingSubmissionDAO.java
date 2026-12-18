package com.auction.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;

/** SQL operations for atomic listing-submission idempotency records. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class ListingSubmissionDAO {

  /**
   * Reserves an idempotency key in the caller's transaction.
   *
   * @return true when this transaction inserted the claim
   */
  public boolean insertClaim(
      Connection connection,
      long userId,
      String submissionId,
      String payloadSha256,
      String createdAtUtc) throws SQLException {
    requireTransaction(connection);
    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 INSERT INTO LISTING_SUBMISSIONS (
                     user_id, submission_id, payload_sha256, item_id, auction_id, created_at_utc
                 ) VALUES (?, ?, ?, NULL, NULL, ?)
                 ON CONFLICT (user_id, submission_id) DO NOTHING
                 """)) {
      statement.setLong(1, userId);
      statement.setString(2, submissionId);
      statement.setString(3, payloadSha256);
      statement.setString(4, createdAtUtc);
      return statement.executeUpdate() == 1;
    }
  }

  /** Loads an idempotency record using a caller-provided connection. */
  public Optional<SubmissionRecord> find(
      Connection connection, long userId, String submissionId) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT payload_sha256, item_id, auction_id, created_at_utc
                 FROM LISTING_SUBMISSIONS
                 WHERE user_id = ? AND submission_id = ?
                 """)) {
      statement.setLong(1, userId);
      statement.setString(2, submissionId);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          return Optional.empty();
        }
        long itemId = resultSet.getLong("item_id");
        Long item = resultSet.wasNull() ? null : itemId;
        long auctionId = resultSet.getLong("auction_id");
        Long auction = resultSet.wasNull() ? null : auctionId;
        return Optional.of(new SubmissionRecord(
            resultSet.getString("payload_sha256"),
            item,
            auction,
            resultSet.getString("created_at_utc")));
      }
    }
  }

  /** Completes a claim; both generated IDs are written atomically. */
  public void complete(
      Connection connection,
      long userId,
      String submissionId,
      long itemId,
      long auctionId) throws SQLException {
    requireTransaction(connection);
    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 UPDATE LISTING_SUBMISSIONS
                 SET item_id = ?, auction_id = ?
                 WHERE user_id = ? AND submission_id = ?
                   AND item_id IS NULL AND auction_id IS NULL
                 """)) {
      statement.setLong(1, itemId);
      statement.setLong(2, auctionId);
      statement.setLong(3, userId);
      statement.setString(4, submissionId);
      if (statement.executeUpdate() != 1) {
        throw new SQLException("Listing submission claim could not be completed");
      }
    }
  }

  private static void requireTransaction(Connection connection) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    if (connection.getAutoCommit()) {
      throw new SQLException("Caller-owned transaction is required");
    }
  }

  /** Persisted idempotency receipt. */
  public record SubmissionRecord(
      String payloadSha256, Long itemId, Long auctionId, String createdAtUtc) {}
}
