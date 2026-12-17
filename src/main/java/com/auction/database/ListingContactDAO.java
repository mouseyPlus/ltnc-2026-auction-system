package com.auction.database;

import com.auction.model.ListingContact;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;

/** Provides SQLite persistence operations for auction listing contacts. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class ListingContactDAO {
  // CHECKSTYLE.ON: AbbreviationAsWordInName

  /**
   * Inserts a listing contact in a caller-owned transaction.
   *
   * <p>This method never opens, commits, rolls back, or closes the supplied connection.
   *
   * @param connection caller-owned transaction connection
   * @param auctionId positive persisted auction ID
   * @param contact seller contact details to persist
   * @throws SQLException if insertion fails or the connection is not in a transaction
   * @throws IllegalArgumentException if {@code auctionId} is not positive
   * @throws NullPointerException if {@code connection} or {@code contact} is {@code null}
   */
  public void insert(Connection connection, long auctionId, ListingContact contact)
      throws SQLException {
    requireTransaction(connection);
    validatePositiveId(auctionId, "Auction ID");
    Objects.requireNonNull(contact, "contact");

    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            INSERT INTO LISTING_CONTACTS (
                auction_id, full_name, email, country_code, phone
            ) VALUES (?, ?, ?, ?, ?)
            """)) {
      statement.setLong(1, auctionId);
      statement.setString(2, contact.fullName());
      statement.setString(3, contact.email());
      statement.setString(4, contact.countryCode());
      statement.setString(5, contact.phone());
      statement.executeUpdate();
    }
  }

  /**
   * Retrieves a listing contact by auction ID using a caller-provided connection.
   *
   * @param connection caller-provided connection
   * @param auctionId positive auction ID
   * @return listing contact if present, otherwise empty
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if {@code auctionId} is not positive
   * @throws NullPointerException if {@code connection} is {@code null}
   */
  public Optional<ListingContact> findByAuctionId(Connection connection, long auctionId)
      throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validatePositiveId(auctionId, "Auction ID");

    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            SELECT full_name, email, country_code, phone
            FROM LISTING_CONTACTS
            WHERE auction_id = ?
            """)) {
      statement.setLong(1, auctionId);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          return Optional.empty();
        }
        return Optional.of(
            new ListingContact(
                resultSet.getString("full_name"),
                resultSet.getString("email"),
                resultSet.getString("country_code"),
                resultSet.getString("phone")));
      }
    }
  }

  private static void requireTransaction(Connection connection) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    if (connection.getAutoCommit()) {
      throw new SQLException("Caller-owned transaction is required");
    }
  }

  private static void validatePositiveId(long id, String label) {
    if (id <= 0) {
      throw new IllegalArgumentException(label + " must be positive");
    }
  }
}
