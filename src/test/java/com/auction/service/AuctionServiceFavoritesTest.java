package com.auction.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.FavoriteDAO;
import com.auction.database.ItemDAO;
import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Item;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionServiceFavoritesTest {
  @TempDir
  Path temporaryDirectory;

  private ItemDAO itemDao;
  private AuctionServiceImplement service;

  @BeforeEach
  void setUp() throws Exception {
    Path databaseFile = temporaryDirectory.resolve("favorite-service.db");
    String jdbcUrl = "jdbc:sqlite:" + databaseFile.toAbsolutePath();
    ConnectionProvider provider = () -> {
      Connection connection = DriverManager.getConnection(jdbcUrl);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA foreign_keys = ON");
      }
      return connection;
    };
    try (Connection connection = provider.getConnection()) {
      DatabaseInitializer.initialize(connection);
    }
    seedUser(provider, 1, "user-one");
    seedUser(provider, 2, "user-two");
    itemDao = new ItemDAO(provider);
    service = new AuctionServiceImplement(
        new AuctionDAO(provider),
        new BidDAO(provider),
        itemDao,
        null,
        new FavoriteDAO(provider));
  }

  @Test
  void managesOnlyTheSuppliedUsersFavoritesAndRetainsInactiveItems() throws Exception {
    Item inactive = ItemFactory.createItem(
        null,
        "Inactive favorite",
        2L,
        "Still saved",
        ItemType.ART,
        Instant.parse("2026-01-01T00:00:00Z"),
        false,
        "Hanoi",
        "must-not-be-exposed.jpg");
    itemDao.createItem(inactive);

    assertTrue(service.addFavorite(1, inactive.getId()));
    assertFalse(service.addFavorite(1, inactive.getId()));
    assertFalse(service.listFavorites(1).getFirst().item().isActive());
    assertTrue(service.listFavorites(2).isEmpty());

    assertFalse(service.removeFavorite(2, inactive.getId()));
    assertEquals(1, service.listFavorites(1).size());
    assertTrue(service.removeFavorite(1, inactive.getId()));
    assertFalse(service.removeFavorite(1, inactive.getId()));
    assertTrue(service.listFavorites(1).isEmpty());
  }

  private static void seedUser(ConnectionProvider provider, long userId, String username)
      throws Exception {
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
                 + "display_name, created_at_utc) VALUES (?, ?, ?, ?, 'hash', ?, ?)")) {
      statement.setLong(1, userId);
      statement.setString(2, username);
      statement.setString(3, username + "@example.test");
      statement.setString(4, "09000000" + userId);
      statement.setString(5, username);
      statement.setString(6, Instant.now().toString());
      statement.executeUpdate();
    }
  }
}
