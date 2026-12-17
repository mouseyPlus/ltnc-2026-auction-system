package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Item;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ItemDAOTest {

  private static final Instant CREATED_AT =
      Instant.parse("2026-01-02T03:04:05Z");

  @Test
  void createItemPersistsFieldsAndAssignsGeneratedId(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    Item item = createItem(1L, "Painting", "Oil on canvas", "ART", true);

    Long id = dao.createItem(item);

    assertNotNull(id);
    assertTrue(id > 0);
    assertEquals(id, item.getId());
    try (Connection connection = support.openConnection();
        Statement statement = connection.createStatement();
        ResultSet resultSet =
            statement.executeQuery(
                "SELECT item_id, owner_id, name, description, category, "
                    + "location, image_path, created_at_utc, is_active "
                    + "FROM ITEMS WHERE item_id = "
                    + id)) {
      assertTrue(resultSet.next());
      assertEquals(id, resultSet.getLong("item_id"));
      assertEquals(1L, resultSet.getLong("owner_id"));
      assertEquals("Painting", resultSet.getString("name"));
      assertEquals("Oil on canvas", resultSet.getString("description"));
      assertEquals("ART", resultSet.getString("category"));
      assertNull(resultSet.getString("location"));
      assertNull(resultSet.getString("image_path"));
      assertEquals(CREATED_AT.toString(), resultSet.getString("created_at_utc"));
      assertEquals(1, resultSet.getInt("is_active"));
    }
  }

  @Test
  void insertUsesCallerTransactionAndLeavesItemUnassignedOnRollback(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    Item item = createItem(1L, "Transactional painting", null, "ART", true);
    long generatedId;

    try (Connection connection = support.openConnection()) {
      connection.setAutoCommit(false);
      generatedId = dao.insert(connection, item);

      assertTrue(generatedId > 0);
      assertNull(item.getId());
      try (var statement = connection.prepareStatement(
          "SELECT COUNT(*) FROM ITEMS WHERE item_id = ?")) {
        statement.setLong(1, generatedId);
        try (ResultSet resultSet = statement.executeQuery()) {
          assertTrue(resultSet.next());
          assertEquals(1, resultSet.getInt(1));
        }
      }

      connection.rollback();
      assertNull(item.getId());
    }

    assertTrue(dao.findById(generatedId).isEmpty());
  }

  @Test
  void insertDoesNotCommitOrMutateItemAfterReturningGeneratedId(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    Item item = createItem(1L, "Uncommitted painting", null, "ART", true);

    try (Connection connection = support.openConnection()) {
      connection.setAutoCommit(false);
      long generatedId = dao.insert(connection, item);

      assertTrue(generatedId > 0);
      assertFalse(connection.getAutoCommit());
      assertNull(item.getId());
      connection.commit();
      assertNull(item.getId());
      assertTrue(dao.findById(generatedId).isPresent());
    }
  }

  @Test
  void createItemRejectsNullAndPreassignedId(
      @TempDir Path temporaryDirectory) throws Exception {
    ItemDAO dao = new ItemDAO(new DatabaseTestSupport(temporaryDirectory)::openConnection);
    Item persisted = ItemFactory.createItem(
            7L,
            "Painting",
            1L,
            null,
            ItemType.ART,
            CREATED_AT,
            true);

    assertThrows(IllegalArgumentException.class, () -> dao.createItem(null));
    assertThrows(IllegalArgumentException.class, () -> dao.createItem(persisted));
  }

  @Test
  void findByIdReturnsExistingAndMissingItems(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    Item source = createItem(1L, "Painting", "Oil on canvas", "ART", false);
    Long id = dao.createItem(source);

    Optional<Item> found = dao.findById(id);

    assertTrue(found.isPresent());
    Item restored = found.orElseThrow();
    assertEquals(id, restored.getId());
    assertEquals(1L, restored.getOwnerId());
    assertEquals("Painting", restored.getName());
    assertEquals("Oil on canvas", restored.getDescription());
    assertEquals(ItemType.ART, restored.getCategory());
    assertEquals(CREATED_AT, restored.getCreatedAtUtc());
    assertFalse(restored.isActive());
    assertNull(restored.getLocation());
    assertNull(restored.getImagePath());
    assertEquals(Optional.empty(), dao.findById(999999L));
  }

  @Test
  void optionalMetadataPersistsThroughAllFindMethods(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    Item source = ItemFactory.createItem(
        null,
        "Located painting",
        1L,
        "Description",
        ItemType.ART,
        CREATED_AT,
        true,
        "Hanoi",
        "images/painting.jpg");

    Long id = dao.createItem(source);

    Item byId = dao.findById(id).orElseThrow();
    assertOptionalMetadata(byId, "Hanoi", "images/painting.jpg");
    assertOptionalMetadata(dao.findAll().get(0), "Hanoi", "images/painting.jpg");
    assertOptionalMetadata(
        dao.findByOwnerId(1L).get(0), "Hanoi", "images/painting.jpg");
  }

  @Test
  void ownerContactPersistsThroughInsertFindAndUpdate(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    insertUser(support, 2);
    Item source = createItem(1L, "Owned painting", "Oil on canvas", "ART", true);
    source.setOwnerName("Nguyen Van A");
    source.setOwnerEmail("owner@example.com");
    source.setOwnerPhone("0901234567");

    long id;
    try (Connection connection = support.openConnection()) {
      connection.setAutoCommit(false);
      id = dao.insert(connection, source);
      connection.commit();
    }

    assertOwnerContact(
        dao.findById(id).orElseThrow(),
        "Nguyen Van A", "owner@example.com", "0901234567");
    assertOwnerContact(
        dao.findAll().get(0),
        "Nguyen Van A", "owner@example.com", "0901234567");
    assertOwnerContact(
        dao.findByOwnerId(1L).get(0),
        "Nguyen Van A", "owner@example.com", "0901234567");

    Item persisted = dao.findById(id).orElseThrow();
    persisted.setOwnerName("Tran Van B");
    persisted.setOwnerEmail("new-owner@example.com");
    persisted.setOwnerPhone("0907654321");
    assertTrue(dao.updateItem(persisted));
    assertOwnerContact(
        dao.findById(id).orElseThrow(),
        "Tran Van B", "new-owner@example.com", "0907654321");

    persisted.setOwnerName(null);
    persisted.setOwnerEmail(null);
    persisted.setOwnerPhone(null);
    assertTrue(dao.updateItem(persisted));
    Item cleared = dao.findById(id).orElseThrow();
    assertNull(cleared.getOwnerName());
    assertNull(cleared.getOwnerEmail());
    assertNull(cleared.getOwnerPhone());
  }

  @Test
  void findAllReturnsItemsInIdOrder(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    dao.createItem(createItem(1L, "First", null, "ART", true));
    dao.createItem(createItem(1L, "Second", null, "VEHICLE", true));

    List<Item> items = dao.findAll();

    assertEquals(2, items.size());
    assertEquals("First", items.get(0).getName());
    assertEquals("Second", items.get(1).getName());
    assertTrue(items.get(0).getId() < items.get(1).getId());
  }

  @Test
  void findByOwnerIdReturnsOnlyMatchingItems(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    insertUser(support, 2);
    dao.createItem(createItem(1L, "Owner one item", null, "ART" ,true));
    dao.createItem(createItem(2L, "Owner two item", null, "VEHICLE", true));
    dao.createItem(createItem(1L, "Owner one item two", null, "ART", true));

    List<Item> items = dao.findByOwnerId(1L);

    assertEquals(2, items.size());
    assertEquals("Owner one item", items.get(0).getName());
    assertEquals("Owner one item two", items.get(1).getName());
    assertNull(items.get(0).getLocation());
    assertNull(items.get(0).getImagePath());
  }

  @Test
  void updateItemUpdatesExistingItemAndReturnsFalseForMissing(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    insertUser(support, 2);
    Item item = createItem(1L, "Original", "Original description", "VEHICLE", true);
    Long id = dao.createItem(item);
    item.setOwnerId(2L);
    item.setName("Updated");
    item.setDescription(null);
    item.setLocation("Da Nang");
    item.setImagePath("images/car.jpg");
    item.setCategory(ItemType.JEWELRY);
    item.deactivate();

    assertTrue(dao.updateItem(item));

    Item updated = dao.findById(id).orElseThrow();
    assertEquals(2L, updated.getOwnerId());
    assertEquals("Updated", updated.getName());
    assertNull(updated.getDescription());
    assertEquals("Da Nang", updated.getLocation());
    assertEquals("images/car.jpg", updated.getImagePath());
    assertEquals(ItemType.JEWELRY, updated.getCategory());
    assertEquals(CREATED_AT, updated.getCreatedAtUtc());
    assertFalse(updated.isActive());

    item.setLocation(null);
    item.setImagePath(null);
    assertTrue(dao.updateItem(item));
    Item cleared = dao.findById(id).orElseThrow();
    assertNull(cleared.getLocation());
    assertNull(cleared.getImagePath());

    Item missing =
        ItemFactory.createItem(
            999999L,
            "Missing",
            1L,
            null,
            ItemType.ART,
            CREATED_AT,
            true);
    assertFalse(dao.updateItem(missing));
  }

  @Test
  void deleteItemDeactivatesWithoutRemovingRow(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    Long id = dao.createItem(createItem(1L, "Painting", null, "VEHICLE", true));

    assertTrue(dao.deleteItem(id));
    assertFalse(dao.findById(id).orElseThrow().isActive());
    assertFalse(dao.deleteItem(999999L));
    assertEquals(1, dao.findAll().size());
  }

  @Test
  void methodsRejectInvalidIdsAndInvalidItems(
      @TempDir Path temporaryDirectory) throws Exception {
    ItemDAO dao = new ItemDAO(new DatabaseTestSupport(temporaryDirectory)::openConnection);

    assertThrows(IllegalArgumentException.class, () -> dao.findById(null));
    assertThrows(IllegalArgumentException.class, () -> dao.findById(0L));
    assertThrows(IllegalArgumentException.class, () -> dao.findById(-1L));
    assertThrows(IllegalArgumentException.class, () -> dao.findByOwnerId(null));
    assertThrows(IllegalArgumentException.class, () -> dao.findByOwnerId(0L));
    assertThrows(IllegalArgumentException.class, () -> dao.findByOwnerId(-1L));
    assertThrows(IllegalArgumentException.class, () -> dao.deleteItem(null));
    assertThrows(IllegalArgumentException.class, () -> dao.deleteItem(0L));
    assertThrows(IllegalArgumentException.class, () -> dao.deleteItem(-1L));
    assertThrows(IllegalArgumentException.class, () -> dao.updateItem(null));
    assertThrows(
            IllegalArgumentException.class,
            () ->
                    dao.updateItem(
                            ItemFactory.createItem(
                                    null,
                                    "Unsaved",
                                    1L,
                                    null,
                                    ItemType.ART,
                                    Instant.now(),
                                    true
                            )
                    )
    );
  }

  @Test
  void createItemRejectsNonexistentOwnerAndLeavesIdUnassigned(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    Item item = createItem(999L, "Orphan", null, "ART", true);

    assertThrows(SQLException.class, () -> dao.createItem(item));
    assertNull(item.getId());
    assertTrue(dao.findAll().isEmpty());
  }

  @Test
  void nullableDescriptionAndInactiveStatePersist(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    ItemDAO dao = new ItemDAO(support::openConnection);
    insertUser(support, 1);
    Item item = createItem(1L, "Inactive item", null, "VEHICLE", false);
    Long id = dao.createItem(item);

    Item restored = dao.findById(id).orElseThrow();

    assertNull(restored.getDescription());
    assertFalse(restored.isActive());
    assertEquals(1, dao.findByOwnerId(1L).size());
  }

  private Item createItem(
      Long ownerId,
      String name,
      String description,
      String category,
      boolean isActive) {
    return ItemFactory.createItem(
        null,
        name,
        ownerId,
        description,
        ItemType.valueOf(category.toUpperCase()),
        CREATED_AT,
        isActive);
  }

  private void assertOptionalMetadata(Item item, String location, String imagePath) {
    assertEquals(location, item.getLocation());
    assertEquals(imagePath, item.getImagePath());
  }

  private void assertOwnerContact(
      Item item, String ownerName, String ownerEmail, String ownerPhone) {
    assertEquals(ownerName, item.getOwnerName());
    assertEquals(ownerEmail, item.getOwnerEmail());
    assertEquals(ownerPhone, item.getOwnerPhone());
  }


  private void insertUser(DatabaseTestSupport support, int userId)
      throws SQLException {
    try (Connection connection = support.openConnection();
        Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO USERS (
              user_id, username, email, phone, password_hash,
              display_name, created_at_utc
          ) VALUES (
              %d, 'user%d', 'user%d@example.com', '09000000%02d',
              'hash', 'User %d', '2026-01-01T00:00:00Z'
          )
          """.formatted(userId, userId, userId, userId, userId));
    }
  }
}
