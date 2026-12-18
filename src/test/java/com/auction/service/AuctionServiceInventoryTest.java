package com.auction.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.ItemDAO;
import com.auction.enums.AuctionStatus;
import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Auction;
import com.auction.model.Item;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionServiceInventoryTest {
  @TempDir
  Path temporaryDirectory;

  private ConnectionProvider provider;
  private ItemDAO itemDao;
  private AuctionDAO auctionDao;
  private AuctionServiceImplement service;

  @BeforeEach
  void setUp() throws Exception {
    Path databaseFile = temporaryDirectory.resolve("seller-inventory.db");
    String jdbcUrl = "jdbc:sqlite:" + databaseFile.toAbsolutePath();
    provider = () -> {
      Connection connection = DriverManager.getConnection(jdbcUrl);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA foreign_keys = ON");
      }
      return connection;
    };
    try (Connection connection = provider.getConnection()) {
      DatabaseInitializer.initialize(connection);
    }
    seedUser(1, "seller-one");
    seedUser(2, "seller-two");

    itemDao = new ItemDAO(provider);
    auctionDao = new AuctionDAO(provider);
    service = new AuctionServiceImplement(auctionDao, new BidDAO(provider), itemDao);
  }

  @Test
  void listsAllOwnedItemsAndOnlyAssociatesAuctionsOwnedBySeller() throws Exception {
    Item withoutAuctions = createItem(1, "Never listed", true);
    Item active = createItem(1, "Active listing", true);
    Item history = createItem(1, "Auction history", true);
    Item inactive = createItem(1, "Inactive inventory", false);
    Item anotherSellerItem = createItem(2, "Other seller item", true);

    createAuction(active, 1, AuctionStatus.RUNNING, null);
    createAuction(history, 1, AuctionStatus.FINISHED, null);
    createAuction(history, 1, AuctionStatus.CANCELED, null);
    createAuction(history, 2, AuctionStatus.CANCELED, null);
    createAuction(anotherSellerItem, 1, AuctionStatus.FINISHED, null);

    List<AuctionService.SellerInventoryItem> inventory = service.listSellerInventory(1);
    Map<Long, AuctionService.SellerInventoryItem> byItemId = inventory.stream()
        .collect(Collectors.toMap(
            item -> item.item().getId(), Function.identity()));

    assertEquals(4, inventory.size());
    assertEquals(List.of(
        withoutAuctions.getId(), active.getId(), history.getId(), inactive.getId()),
        inventory.stream().map(entry -> entry.item().getId()).toList());
    assertTrue(byItemId.get(withoutAuctions.getId()).auctions().isEmpty());
    assertEquals(
        List.of(AuctionStatus.RUNNING),
        byItemId.get(active.getId()).auctions().stream()
            .map(Auction::getStatus).toList());
    assertEquals(
        List.of(AuctionStatus.FINISHED, AuctionStatus.CANCELED),
        byItemId.get(history.getId()).auctions().stream()
            .map(Auction::getStatus).toList());
    assertTrue(byItemId.get(inactive.getId()).auctions().isEmpty());
    assertFalse(byItemId.get(inactive.getId()).item().isActive());
    assertFalse(byItemId.containsKey(anotherSellerItem.getId()));
  }

  @Test
  void emptySellerInventoryReturnsEmptyList() {
    assertTrue(service.listSellerInventory(2).isEmpty());
  }

  private Item createItem(long ownerId, String name, boolean active) throws Exception {
    Item item = ItemFactory.createItem(
        null,
        name,
        ownerId,
        "Inventory test description",
        ItemType.ART,
        Instant.parse("2026-01-01T00:00:00Z"),
        active,
        "Hanoi",
        null);
    itemDao.createItem(item);
    return item;
  }

  private void createAuction(
      Item item, long sellerId, AuctionStatus status, Long sessionId) throws Exception {
    Instant start = Instant.parse("2026-01-02T00:00:00Z");
    Auction auction = new Auction(
        null,
        item.getId(),
        sellerId,
        100_000L,
        start,
        start.plusSeconds(3_600),
        status);
    auctionDao.createAuction(auction, sessionId);
  }

  private void seedUser(long userId, String username) throws Exception {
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
