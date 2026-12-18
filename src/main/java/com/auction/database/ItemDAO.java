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

  /**
   * Checks ownership and auction integrity, then updates an owned item in one transaction.
   *
   * <p>The owner ID, creation timestamp, and active state are preserved. Items referenced by
   * any auction (and therefore by session or bid history) are never modified.</p>
   *
   * @param ownerId authenticated owner ID
   * @param itemId positive persisted item ID
   * @param updated candidate editable fields
   * @return guarded mutation outcome
   * @throws SQLException if the transaction or update fails
   * @throws IllegalArgumentException if identifiers or candidate fields are invalid
   */
  public GuardedMutation updateOwnedItem(long ownerId, long itemId, Item updated)
      throws SQLException {
    validateGuardArguments(ownerId, itemId, updated);
    return SqliteTransactionSupport.executeInImmediateTransaction(
        connectionProvider,
        "Item update",
        connection -> updateOwnedItemAttempt(connection, ownerId, itemId, updated),
        GuardedMutation::succeeded);
  }

  private GuardedMutation updateOwnedItemAttempt(
      Connection connection, long ownerId, long itemId, Item updated) throws SQLException {
    Optional<Item> existing = findById(connection, itemId);
    if (existing.isEmpty()) {
      return mutationFailure(GuardedMutationStatus.NOT_FOUND, "Item not found: " + itemId);
    }
    Item current = existing.get();
    if (!Objects.equals(current.getOwnerId(), ownerId)) {
      return mutationFailure(
          GuardedMutationStatus.FORBIDDEN,
          "Authenticated user does not own item: " + itemId);
    }
    if (!current.isActive()) {
      return mutationFailure(
          GuardedMutationStatus.CONFLICT,
          "Inactive item cannot be modified: " + itemId);
    }
    if (hasAuctionAssociation(connection, itemId)) {
      return mutationFailure(
          GuardedMutationStatus.CONFLICT,
          "Item is associated with an auction and cannot be modified: " + itemId);
    }

    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            UPDATE ITEMS
            SET name = ?, description = ?, location = ?, image_path = ?,
                category = ?, owner_name = ?, owner_email = ?, owner_phone = ?
            WHERE item_id = ? AND owner_id = ? AND is_active = 1
            """)) {
      statement.setString(1, updated.getName());
      statement.setString(2, updated.getDescription());
      statement.setString(3, updated.getLocation());
      statement.setString(4, updated.getImagePath());
      statement.setString(5, updated.getCategory().name());
      statement.setString(6, updated.getOwnerName());
      statement.setString(7, updated.getOwnerEmail());
      statement.setString(8, updated.getOwnerPhone());
      statement.setLong(9, itemId);
      statement.setLong(10, ownerId);
      if (statement.executeUpdate() == 0) {
        return mutationFailure(
            GuardedMutationStatus.CONFLICT,
            "Item changed concurrently and cannot be modified: " + itemId);
      }
    }

    Item result = findById(connection, itemId)
        .orElseThrow(() -> new SQLException("Updated item disappeared: " + itemId));
    return new GuardedMutation(GuardedMutationStatus.SUCCESS, result, null);
  }

  /**
   * Soft-deactivates an owned item after verifying ownership and auction integrity.
   *
   * <p>Rows are never physically removed, preserving foreign-key and history integrity.</p>
   *
   * @param ownerId authenticated owner ID
   * @param itemId positive persisted item ID
   * @return guarded mutation outcome with the deactivated item on success
   * @throws SQLException if the transaction or update fails
   * @throws IllegalArgumentException if ownerId or itemId is not positive
   */
  public GuardedMutation deactivateOwnedItem(long ownerId, long itemId) throws SQLException {
    if (ownerId <= 0) {
      throw new IllegalArgumentException("Owner id must be positive");
    }
    validateId(itemId, "Item id");
    return SqliteTransactionSupport.executeInImmediateTransaction(
        connectionProvider,
        "Item deletion",
        connection -> deactivateOwnedItemAttempt(connection, ownerId, itemId),
        GuardedMutation::succeeded);
  }

  private GuardedMutation deactivateOwnedItemAttempt(
      Connection connection, long ownerId, long itemId) throws SQLException {
    Optional<Item> existing = findById(connection, itemId);
    if (existing.isEmpty()) {
      return mutationFailure(GuardedMutationStatus.NOT_FOUND, "Item not found: " + itemId);
    }
    Item current = existing.get();
    if (!Objects.equals(current.getOwnerId(), ownerId)) {
      return mutationFailure(
          GuardedMutationStatus.FORBIDDEN,
          "Authenticated user does not own item: " + itemId);
    }
    if (!current.isActive()) {
      return mutationFailure(
          GuardedMutationStatus.CONFLICT,
          "Item is already inactive: " + itemId);
    }
    if (hasAuctionAssociation(connection, itemId)) {
      return mutationFailure(
          GuardedMutationStatus.CONFLICT,
          "Item is associated with an auction and cannot be deleted: " + itemId);
    }

    try (PreparedStatement statement =
        connection.prepareStatement(
            "UPDATE ITEMS SET is_active = 0 "
                + "WHERE item_id = ? AND owner_id = ? AND is_active = 1")) {
      statement.setLong(1, itemId);
      statement.setLong(2, ownerId);
      if (statement.executeUpdate() == 0) {
        return mutationFailure(
            GuardedMutationStatus.CONFLICT,
            "Item changed concurrently and cannot be deleted: " + itemId);
      }
    }

    Item result = findById(connection, itemId)
        .orElseThrow(() -> new SQLException("Deactivated item disappeared: " + itemId));
    return new GuardedMutation(GuardedMutationStatus.SUCCESS, result, null);
  }

  private static void validateGuardArguments(long ownerId, long itemId, Item updated) {
    if (ownerId <= 0) {
      throw new IllegalArgumentException("Owner id must be positive");
    }
    validateId(itemId, "Item id");
    if (updated == null) {
      throw new IllegalArgumentException("Item must not be null");
    }
    if (updated.getCategory() == null) {
      throw new IllegalArgumentException("Item category must not be null");
    }
  }

  private static GuardedMutation mutationFailure(
      GuardedMutationStatus status, String message) {
    return new GuardedMutation(status, null, message);
  }

  private boolean hasAuctionAssociation(Connection connection, long itemId)
      throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT 1 FROM AUCTIONS WHERE item_id = ? LIMIT 1")) {
      statement.setLong(1, itemId);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next();
      }
    }
  }

  /** Outcome category for guarded seller-owned item mutations. */
  public enum GuardedMutationStatus {
    SUCCESS,
    NOT_FOUND,
    FORBIDDEN,
    CONFLICT
  }

  /**
   * Result of a guarded item update or soft-deactivation attempt.
   *
   * @param status outcome category
   * @param item mutated item on success, otherwise {@code null}
   * @param message human-readable failure detail on conflict or permission errors
   */
  public record GuardedMutation(
      GuardedMutationStatus status, Item item, String message) {

    /** Returns whether the mutation committed successfully. */
    public boolean succeeded() {
      return status == GuardedMutationStatus.SUCCESS;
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