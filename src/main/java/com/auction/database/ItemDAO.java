package com.auction.database;

import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Item;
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

/** Provides SQLite persistence operations for items. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class ItemDAO {

  private final ConnectionProvider connectionProvider;

  /**
   * Creates an item DAO with a connection provider.
   *
   * @param connectionProvider source of owned SQLite connections
   */
  public ItemDAO(ConnectionProvider connectionProvider) {
    this.connectionProvider =
        Objects.requireNonNull(connectionProvider, "connectionProvider");
  }
  // CHECKSTYLE.ON: AbbreviationAsWordInName

  /**
   * Creates an item and assigns its generated database ID after commit.
   *
   * @param item new item with a null ID
   * @return generated positive item ID
   * @throws SQLException if insertion or transaction management fails
   * @throws IllegalArgumentException if item is null or has a preassigned ID
   */
  public Long createItem(Item item) throws SQLException {
    validateNewItem(item);

    try (Connection connection = connectionProvider.getConnection()) {
      try {
        connection.setAutoCommit(false);
        long generatedId = insert(connection, item);
        connection.commit();
        item.setItemId(generatedId);
        return generatedId;
      } catch (SQLException | RuntimeException failure) {
        rollback(connection, failure);
        throw failure;
      }
    }
  }

  /**
   * Inserts a new item using a caller-owned connection and transaction.
   *
   * <p>This method does not open, commit, roll back, or close the supplied connection,
   * and it does not mutate the item. The caller should assign the returned ID to the item
   * only after successfully committing its transaction.</p>
   *
   * @param connection connection participating in the caller's transaction
   * @param item new item with a null ID
   * @return generated positive item ID
   * @throws SQLException if insertion or generated-ID retrieval fails
   * @throws IllegalArgumentException if item is null or has a preassigned ID
   */
  public long insert(Connection connection, Item item) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    if (connection.getAutoCommit()) {
      throw new SQLException("Caller-owned transaction is required");
    }
    validateNewItem(item);

    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            INSERT INTO ITEMS (
                owner_id, name, description, location, image_path, category,
                created_at_utc, is_active, owner_name, owner_email, owner_phone
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            Statement.RETURN_GENERATED_KEYS)) {
      statement.setLong(1, item.getOwnerId());
      statement.setString(2, item.getName());
      statement.setString(3, item.getDescription());
      statement.setString(4, item.getLocation());
      statement.setString(5, item.getImagePath());
      statement.setString(6, item.getCategory().name());
      statement.setString(7, item.getCreatedAtUtc().toString());
      statement.setInt(8, item.isActive() ? 1 : 0);
      statement.setString(9, item.getOwnerName());
      statement.setString(10, item.getOwnerEmail());
      statement.setString(11, item.getOwnerPhone());
      statement.executeUpdate();
      return readGeneratedId(connection, statement);
    }
  }

  /**
   * Retrieves an item by generated ID.
   *
   * @param id positive persisted item ID
   * @return item if found, otherwise empty
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if id is null or not positive
   */
  public Optional<Item> findById(Long id) throws SQLException {
    validateId(id, "Item id");

    try (Connection connection = connectionProvider.getConnection()) {
      return findById(connection, id);
    }
  }

  /** Retrieves an item by ID using a caller-provided connection. */
  public Optional<Item> findById(Connection connection, Long id) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validateId(id, "Item id");
    try (PreparedStatement statement =
            connection.prepareStatement(
                """
                SELECT item_id, owner_id, name, description, location, image_path, category,
                       created_at_utc, is_active, owner_name, owner_email, owner_phone
                FROM ITEMS
                WHERE item_id = ?
                """)) {
      statement.setLong(1, id);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          return Optional.empty();
        }
        return Optional.of(mapItem(resultSet));
      }
    }
  }

  /**
   * Retrieves all items in generated-ID order.
   *
   * @return all persisted items
   * @throws SQLException if lookup fails
   */
  public List<Item> findAll() throws SQLException {
    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                SELECT item_id, owner_id, name, description, location, image_path, category,
                       created_at_utc, is_active, owner_name, owner_email, owner_phone
                FROM ITEMS
                ORDER BY item_id
                """);
        ResultSet resultSet = statement.executeQuery()) {
      List<Item> items = new ArrayList<>();
      while (resultSet.next()) {
        items.add(mapItem(resultSet));
      }
      return items;
    }
  }

  /**
   * Retrieves all items belonging to an owner in generated-ID order.
   *
   * @param ownerId positive owner ID
   * @return items belonging to the owner
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if ownerId is null or not positive
   */
  public List<Item> findByOwnerId(Long ownerId) throws SQLException {
    validateId(ownerId, "Owner id");

    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                SELECT item_id, owner_id, name, description, location, image_path, category,
                       created_at_utc, is_active, owner_name, owner_email, owner_phone
                FROM ITEMS
                WHERE owner_id = ?
                ORDER BY item_id
                """)) {
      statement.setLong(1, ownerId);
      try (ResultSet resultSet = statement.executeQuery()) {
        List<Item> items = new ArrayList<>();
        while (resultSet.next()) {
          items.add(mapItem(resultSet));
        }
        return items;
      }
    }
  }

  /**
   * Updates the mutable fields of a persisted item.
   *
   * @param item item with a positive persisted ID
   * @return whether a row was updated
   * @throws SQLException if update fails
   * @throws IllegalArgumentException if item is null or has no positive ID
   */
  public boolean updateItem(Item item) throws SQLException {
    if (item == null) {
      throw new IllegalArgumentException("Item must not be null");
    }
    validateId(item.getId(), "Item id");

    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                UPDATE ITEMS
                SET owner_id = ?, name = ?, description = ?,
                    location = ?, image_path = ?, category = ?, is_active = ?,
                    owner_name = ?, owner_email = ?, owner_phone = ?
                WHERE item_id = ?
                """)) {
      statement.setLong(1, item.getOwnerId());
      statement.setString(2, item.getName());
      statement.setString(3, item.getDescription());
      statement.setString(4, item.getLocation());
      statement.setString(5, item.getImagePath());
      statement.setString(6, item.getCategory().name());
      statement.setInt(7, item.isActive() ? 1 : 0);
      statement.setString(8, item.getOwnerName());
      statement.setString(9, item.getOwnerEmail());
      statement.setString(10, item.getOwnerPhone());
      statement.setLong(11, item.getId());
      return statement.executeUpdate() > 0;
    }
  }

  /**
   * Deactivates an item without physically deleting it.
   *
   * @param id positive persisted item ID
   * @return whether an item row was updated
   * @throws SQLException if update fails
   * @throws IllegalArgumentException if id is null or not positive
   */
  public boolean deleteItem(Long id) throws SQLException {
    validateId(id, "Item id");

    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                "UPDATE ITEMS SET is_active = 0 WHERE item_id = ?")) {
      statement.setLong(1, id);
      return statement.executeUpdate() > 0;
    }
  }

  private Item mapItem(ResultSet resultSet) throws SQLException {
    String categoryStr = resultSet.getString("category");
    ItemType category = (categoryStr != null && !categoryStr.isBlank())
            ? ItemType.valueOf(categoryStr.trim().toUpperCase())
            : null;
    Item item = ItemFactory.createItem(
        resultSet.getLong("item_id"),
        resultSet.getString("name"),
        resultSet.getLong("owner_id"),
        resultSet.getString("description"),
        category,
        Instant.parse(resultSet.getString("created_at_utc")),
        resultSet.getInt("is_active") == 1,
        resultSet.getString("location"),
        resultSet.getString("image_path"));
    item.setOwnerName(resultSet.getString("owner_name"));
    item.setOwnerEmail(resultSet.getString("owner_email"));
    item.setOwnerPhone(resultSet.getString("owner_phone"));
    return item;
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
    throw new SQLException("SQLite did not return a generated item id");
  }

  private static void validateId(Long id, String label) {
    if (id == null || id <= 0) {
      throw new IllegalArgumentException(label + " must be positive");
    }
  }

  private static void validateNewItem(Item item) {
    if (item == null) {
      throw new IllegalArgumentException("Item must not be null");
    }
    if (item.getId() != null) {
      throw new IllegalArgumentException(
          "New items must not have a preassigned id");
    }
  }

  private void rollback(
      Connection connection,
      Throwable failure) {
    try {
      connection.rollback();
    } catch (SQLException rollbackFailure) {
      failure.addSuppressed(rollbackFailure);
    }
  }
}