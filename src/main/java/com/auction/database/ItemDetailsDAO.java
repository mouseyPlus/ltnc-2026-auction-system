package com.auction.database;

import com.auction.model.ItemDetails;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;

/** Provides SQLite persistence operations for optional item details. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class ItemDetailsDAO {
  // CHECKSTYLE.ON: AbbreviationAsWordInName

  /**
   * Inserts optional item details in a caller-owned transaction.
   *
   * <p>This method never opens, commits, rolls back, or closes the supplied connection. If all
   * detail fields in {@code details} are {@code null}, no row is inserted.
   *
   * @param connection caller-owned transaction connection
   * @param itemId positive persisted item ID
   * @param details item details to persist
   * @throws SQLException if insertion fails or the connection is not in a transaction
   * @throws IllegalArgumentException if {@code itemId} is not positive
   * @throws NullPointerException if {@code connection} or {@code details} is {@code null}
   */
  public void insert(Connection connection, long itemId, ItemDetails details)
      throws SQLException {
    requireTransaction(connection);
    validatePositiveId(itemId, "Item ID");
    Objects.requireNonNull(details, "details");

    if (details.categoryDetail() == null
        && details.signature() == null
        && details.provenance() == null
        && details.condition() == null) {
      return;
    }

    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            INSERT INTO ITEM_DETAILS (
                item_id, category_detail, signature, provenance, item_condition
            ) VALUES (?, ?, ?, ?, ?)
            """)) {
      statement.setLong(1, itemId);
      statement.setString(2, details.categoryDetail());
      statement.setString(3, details.signature());
      statement.setString(4, details.provenance());
      statement.setString(5, details.condition());
      statement.executeUpdate();
    }
  }

  /**
   * Retrieves item details by item ID using a caller-provided connection.
   *
   * @param connection caller-provided connection
   * @param itemId positive item ID
   * @return item details if present, otherwise empty
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if {@code itemId} is not positive
   * @throws NullPointerException if {@code connection} is {@code null}
   */
  public Optional<ItemDetails> findByItemId(Connection connection, long itemId)
      throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validatePositiveId(itemId, "Item ID");

    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            SELECT category_detail, signature, provenance, item_condition
            FROM ITEM_DETAILS
            WHERE item_id = ?
            """)) {
      statement.setLong(1, itemId);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          return Optional.empty();
        }
        return Optional.of(
            new ItemDetails(
                resultSet.getString("category_detail"),
                resultSet.getString("signature"),
                resultSet.getString("provenance"),
                resultSet.getString("item_condition")));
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
