package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FavoriteDAOTest {
  @TempDir
  Path temporaryDirectory;

  private DatabaseTestSupport database;
  private FavoriteDAO favoriteDao;

  @BeforeEach
  void setUp() throws Exception {
    database = new DatabaseTestSupport(temporaryDirectory);
    favoriteDao = new FavoriteDAO(database::openConnection);
    try (Connection connection = database.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES "
              + "(1, 'user-one', 'one@example.test', '0900000001', 'hash', 'One', "
              + "'2026-01-01T00:00:00Z'), "
              + "(2, 'user-two', 'two@example.test', '0900000002', 'hash', 'Two', "
              + "'2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO ITEMS (item_id, owner_id, name, category, created_at_utc, is_active) "
              + "VALUES (10, 1, 'Inactive', 'ART', '2026-01-01T00:00:00Z', 0), "
              + "(11, 1, 'Active one', 'ART', '2026-01-01T00:00:00Z', 1), "
              + "(12, 2, 'Active two', 'VEHICLE', '2026-01-01T00:00:00Z', 1)");
    }
  }

  @Test
  void addAndRemoveAreIdempotentAndUsersHaveIndependentRelationships() throws Exception {
    assertTrue(favoriteDao.addFavorite(1, 10));
    assertFalse(favoriteDao.addFavorite(1, 10));
    assertTrue(favoriteDao.addFavorite(2, 10));

    assertEquals(1, favoriteDao.findFavoritesByUserId(1).size());
    assertEquals(1, favoriteDao.findFavoritesByUserId(2).size());
    assertTrue(favoriteDao.removeFavorite(1, 10));
    assertFalse(favoriteDao.removeFavorite(1, 10));
    assertTrue(favoriteDao.findFavoritesByUserId(1).isEmpty());
    assertEquals(1, favoriteDao.findFavoritesByUserId(2).size());
  }

  @Test
  void favoritesAreNewestFirstThenItemIdAndIncludeInactiveItems() throws Exception {
    insertFavorite(1, 10, "2026-02-02T00:00:00.000000000Z");
    insertFavorite(1, 11, "2026-02-02T00:00:00.000000000Z");
    insertFavorite(1, 12, "2026-02-01T23:59:59.999999999Z");

    var favorites = favoriteDao.findFavoritesByUserId(1);

    assertEquals(java.util.List.of(10L, 11L, 12L),
        favorites.stream().map(favorite -> favorite.item().getId()).toList());
    assertFalse(favorites.get(0).item().isActive());
    assertEquals("2026-02-02T00:00:00.000000000Z", favorites.get(0).favoritedAtUtc());
    assertNull(favorites.get(0).item().getImagePath());
  }

  @Test
  void rejectsInvalidAndMissingIdsAndEnforcesForeignKeys() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> favoriteDao.addFavorite(0, 10));
    assertThrows(FavoriteDAO.ItemNotFoundException.class,
        () -> favoriteDao.addFavorite(1, 999));
    assertThrows(FavoriteDAO.ItemNotFoundException.class,
        () -> favoriteDao.removeFavorite(1, 999));
    assertThrows(SQLException.class, () -> favoriteDao.addFavorite(999, 10));

    assertTrue(favoriteDao.addFavorite(1, 10));
    try (Connection connection = database.openConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO USER_FAVORITES (user_id, item_id, created_at_utc) "
                 + "VALUES (1, 999, '2026-02-02T00:00:00.000000000Z')")) {
      assertThrows(SQLException.class, statement::executeUpdate);
    }
    try (Connection connection = database.openConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO USER_FAVORITES (user_id, item_id, created_at_utc) "
                 + "VALUES (999, 10, '2026-02-02T00:00:00.000000000Z')")) {
      assertThrows(SQLException.class, statement::executeUpdate);
    }
    try (Connection connection = database.openConnection();
         Statement statement = connection.createStatement()) {
      assertThrows(SQLException.class,
          () -> statement.executeUpdate("DELETE FROM ITEMS WHERE item_id = 10"));
      assertThrows(SQLException.class,
          () -> statement.executeUpdate("DELETE FROM USERS WHERE user_id = 1"));
    }
  }

  private void insertFavorite(long userId, long itemId, String createdAtUtc)
      throws Exception {
    try (Connection connection = database.openConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO USER_FAVORITES (user_id, item_id, created_at_utc) "
                 + "VALUES (?, ?, ?)")) {
      statement.setLong(1, userId);
      statement.setLong(2, itemId);
      statement.setString(3, createdAtUtc);
      statement.executeUpdate();
    }
  }
}
