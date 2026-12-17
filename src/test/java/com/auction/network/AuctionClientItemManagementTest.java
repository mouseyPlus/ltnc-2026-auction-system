package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.ItemDAO;
import com.auction.database.UserDAO;
import com.auction.enums.AuctionStatus;
import com.auction.enums.ItemType;
import com.auction.enums.Role;
import com.auction.factory.ItemFactory;
import com.auction.model.Auction;
import com.auction.model.Bid;
import com.auction.model.Item;
import com.auction.model.User;
import com.auction.service.AuctionScheduler;
import com.auction.service.AuctionService;
import com.auction.service.AuctionServiceImplement;
import com.auction.service.AuthenticationService;
import com.auction.service.AuthenticationServiceImpl;
import com.auction.service.PasswordHasher;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

/**
 * Integration tests for seller-owned item update and soft-delete operations over the real TCP
 * server, gateway, service, and temporary SQLite database.
 */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class AuctionClientItemManagementTest {

  private static final String DEFAULT_PASSWORD = "AuctionPass123!";

  @TempDir
  Path tempDir;

  private UserDAO userDao;
  private ItemDAO itemDao;
  private AuctionDAO auctionDao;
  private BidDAO bidDao;
  private AuctionScheduler scheduler;
  private AuctionServer server;

  private final List<AuctionClient> openedClients = new CopyOnWriteArrayList<>();

  private long sellerId;
  private long otherSellerId;
  private long bidderId;
  private long adminId;
  private long ownedItemId;
  private long otherSellerItemId;
  private long auctionItemId;
  private long auctionId;

  @BeforeEach
  void setUp() throws Exception {
    Path dbFile = tempDir.resolve("item_management_integration.db");
    String jdbcUrl = "jdbc:sqlite:" + dbFile.toAbsolutePath();

    ConnectionProvider provider = () -> openTestConnection(jdbcUrl);

    try (Connection connection = provider.getConnection()) {
      DatabaseInitializer.initialize(connection);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA journal_mode = WAL");
      }
    }

    userDao = new UserDAO(provider);
    itemDao = new ItemDAO(provider);
    auctionDao = new AuctionDAO(provider);
    bidDao = new BidDAO(provider);

    sellerId = seedUser(
        "item_seller",
        "item_seller@auction.local",
        "0904000001",
        "Item Seller",
        Set.of(Role.SELLER));
    otherSellerId = seedUser(
        "item_seller_2",
        "item_seller_2@auction.local",
        "0904000002",
        "Other Item Seller",
        Set.of(Role.SELLER));
    bidderId = seedUser(
        "item_bidder",
        "item_bidder@auction.local",
        "0904000003",
        "Item Bidder",
        Set.of(Role.BIDDER));
    adminId = seedUser(
        "item_admin",
        "item_admin@auction.local",
        "0904000004",
        "Item Admin",
        Set.of(Role.ADMIN));

    ownedItemId = createSeedItem(sellerId, "Seed Painting", ItemType.ART);
    otherSellerItemId = createSeedItem(otherSellerId, "Other Painting", ItemType.ART);
    auctionItemId = createSeedItem(sellerId, "Auctioned Painting", ItemType.ART);

    Instant auctionStart = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        .minus(1, ChronoUnit.HOURS);
    Instant auctionEnd = auctionStart.plus(4, ChronoUnit.HOURS);
    auctionId = auctionDao.createAuction(new Auction(
        null,
        auctionItemId,
        sellerId,
        100_000L,
        auctionStart,
        auctionEnd,
        AuctionStatus.RUNNING));
    bidDao.createBid(new Bid(
        null,
        bidderId,
        auctionId,
        120_000L,
        Instant.now().truncatedTo(ChronoUnit.SECONDS)));

    AuthenticationService authService = new AuthenticationServiceImpl(userDao);
    AuctionService auctionService =
        new AuctionServiceImplement(auctionDao, bidDao, itemDao);
    scheduler = new AuctionScheduler(auctionService, auctionDao);
    AuctionServiceGateway gateway =
        new AuctionServiceGatewayImpl(auctionService, authService, scheduler);

    scheduler.start(100L);
    server = new AuctionServer(0, gateway);
    server.start();

    assertTrue(server.isRunning());
  }

  @AfterEach
  void tearDown() throws Exception {
    for (AuctionClient client : openedClients) {
      client.close();
    }
    openedClients.clear();

    if (scheduler != null) {
      scheduler.close();
    }
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void updateOwnedItemPersistsChangesAndPreservesOwnershipAndCreationTime() throws Exception {
    AuctionClient client = authenticatedClient("item_seller", sellerId);
    Item before = itemDao.findById(ownedItemId).orElseThrow();

    AuctionServiceGateway.ItemSnapshot snapshot = client.updateItem(
        ownedItemId,
        "  Updated Painting  ",
        "  New description  ",
        "JEWELRY",
        "  Da Nang  ",
        "  /images/updated.jpg  ",
        "  Seller Contact  ",
        "  contact@example.com  ",
        "  0912345678  ");

    assertEquals(ownedItemId, snapshot.itemId());
    assertEquals(sellerId, snapshot.ownerId());
    assertEquals("Updated Painting", snapshot.name());
    assertEquals("New description", snapshot.description());
    assertEquals("JEWELRY", snapshot.category());
    assertEquals("Da Nang", snapshot.location());
    assertEquals("/images/updated.jpg", snapshot.imagePath());
    assertEquals("Seller Contact", snapshot.ownerName());
    assertEquals("contact@example.com", snapshot.ownerEmail());
    assertEquals("0912345678", snapshot.ownerPhone());
    assertEquals(before.getCreatedAtUtc().toString(), snapshot.createdAtUtc());
    assertTrue(snapshot.active());

    Item persisted = itemDao.findById(ownedItemId).orElseThrow();
    assertEquals(sellerId, persisted.getOwnerId());
    assertEquals("Updated Painting", persisted.getName());
    assertEquals("New description", persisted.getDescription());
    assertEquals(ItemType.JEWELRY, persisted.getCategory());
    assertEquals("Da Nang", persisted.getLocation());
    assertEquals("/images/updated.jpg", persisted.getImagePath());
    assertEquals("Seller Contact", persisted.getOwnerName());
    assertEquals("contact@example.com", persisted.getOwnerEmail());
    assertEquals("0912345678", persisted.getOwnerPhone());
    assertEquals(before.getCreatedAtUtc(), persisted.getCreatedAtUtc());
    assertTrue(persisted.isActive());
  }

  @Test
  void updateItemClearsOptionalFieldsToNullInSqlite() throws Exception {
    AuctionClient seller = authenticatedClient("item_seller", sellerId);
    seller.updateItem(
        ownedItemId,
        "Populated Painting",
        "Initial description",
        "ART",
        "Hanoi",
        "/images/initial.jpg",
        "Seller Contact",
        "contact@example.com",
        "0912345678");

    AuctionServiceGateway.ItemSnapshot cleared = seller.updateItem(
        ownedItemId,
        "Cleared Painting",
        null,
        "ART",
        "   ",
        "",
        "Seller Contact",
        "contact@example.com",
        "0912345678");

    assertNull(cleared.description());
    assertNull(cleared.location());
    assertNull(cleared.imagePath());
    Item persisted = itemDao.findById(ownedItemId).orElseThrow();
    assertNull(persisted.getDescription());
    assertNull(persisted.getLocation());
    assertNull(persisted.getImagePath());
    String jdbcUrl = "jdbc:sqlite:"
        + tempDir.resolve("item_management_integration.db").toAbsolutePath();
    try (Connection connection = openTestConnection(jdbcUrl);
        PreparedStatement statement = connection.prepareStatement(
            "SELECT description, location, image_path FROM ITEMS WHERE item_id = ?")) {
      statement.setLong(1, ownedItemId);
      try (ResultSet row = statement.executeQuery()) {
        assertTrue(row.next());
        assertNull(row.getString("description"));
        assertTrue(row.wasNull());
        assertNull(row.getString("location"));
        assertTrue(row.wasNull());
        assertNull(row.getString("image_path"));
        assertTrue(row.wasNull());
      }
    }
  }

  @Test
  void deleteOwnedItemSoftDeactivatesRowAndSecondDeleteConflicts() throws Exception {
    AuctionClient client = authenticatedClient("item_seller", sellerId);
    Item before = itemDao.findById(ownedItemId).orElseThrow();

    AuctionServiceGateway.ItemSnapshot snapshot = client.deleteItem(ownedItemId);

    assertEquals(ownedItemId, snapshot.itemId());
    assertEquals(sellerId, snapshot.ownerId());
    assertFalse(snapshot.active());
    Item persisted = itemDao.findById(ownedItemId).orElseThrow();
    assertEquals(before.getOwnerId(), persisted.getOwnerId());
    assertEquals(before.getName(), persisted.getName());
    assertEquals(before.getCategory(), persisted.getCategory());
    assertEquals(before.getCreatedAtUtc(), persisted.getCreatedAtUtc());
    assertFalse(persisted.isActive());

    AuctionClient.ItemOperationException repeated =
        assertItemOperationFailure(
            AuctionMessage.ERR_CONFLICT, () -> client.deleteItem(ownedItemId));
    assertEquals("CONFLICT", repeated.getErrorCode());
    assertFalse(itemDao.findById(ownedItemId).orElseThrow().isActive());
  }

  @Test
  void unauthenticatedUpdateAndDeleteReturnUnauthenticatedWithMatchingRequestId() throws Exception {
    AuctionClient anonymous = newClient(new LinkedBlockingQueue<>());

    String updateRequestId = anonymous.nextRequestId();
    AuctionMessage updateRequest = AuctionMessage.updateItem(
        updateRequestId,
        ownedItemId,
        "Unauthorized",
        null,
        "ART",
        null,
        null,
        "Owner",
        "owner@example.com",
        "0900000000");
    AuctionMessage updateResponse = sendRaw(anonymous, updateRequest);
    assertError(updateResponse, AuctionMessage.ERR_UNAUTHENTICATED);

    String deleteRequestId = anonymous.nextRequestId();
    AuctionMessage deleteRequest = AuctionMessage.deleteItem(deleteRequestId, ownedItemId);
    AuctionMessage deleteResponse = sendRaw(anonymous, deleteRequest);
    assertError(deleteResponse, AuctionMessage.ERR_UNAUTHENTICATED);
    assertNotEquals(updateRequestId, deleteRequestId);

    assertItemOperationFailure(
        AuctionMessage.ERR_UNAUTHENTICATED,
        () -> anonymous.updateItem(
            ownedItemId,
            "Unauthorized",
            null,
            "ART",
            null,
            null,
            "Owner",
            "owner@example.com",
            "0900000000"));
    assertItemOperationFailure(
        AuctionMessage.ERR_UNAUTHENTICATED, () -> anonymous.deleteItem(ownedItemId));

    Item persisted = itemDao.findById(ownedItemId).orElseThrow();
    assertEquals("Seed Painting", persisted.getName());
    assertTrue(persisted.isActive());
  }

  @Test
  void bidderRoleCannotUpdateOrDeleteItems() throws Exception {
    AuctionClient bidder = authenticatedClient("item_bidder", bidderId);

    assertItemOperationFailure(
        AuctionMessage.ERR_FORBIDDEN,
        () -> bidder.updateItem(
            ownedItemId,
            "Bidder Edit",
            null,
            "ART",
            null,
            null,
            "Bidder",
            "bidder@example.com",
            "0900000000"));
    assertItemOperationFailure(
        AuctionMessage.ERR_FORBIDDEN, () -> bidder.deleteItem(ownedItemId));

    Item persisted = itemDao.findById(ownedItemId).orElseThrow();
    assertEquals("Seed Painting", persisted.getName());
    assertTrue(persisted.isActive());
  }

  @Test
  void sellerCannotUpdateOrDeleteAnotherUsersItem() throws Exception {
    AuctionClient otherSeller = authenticatedClient("item_seller_2", otherSellerId);

    assertItemOperationFailure(
        AuctionMessage.ERR_FORBIDDEN,
        () -> otherSeller.updateItem(
            ownedItemId,
            "Stolen Edit",
            null,
            "ART",
            null,
            null,
            "Other",
            "other@example.com",
            "0900000000"));
    assertItemOperationFailure(
        AuctionMessage.ERR_FORBIDDEN, () -> otherSeller.deleteItem(ownedItemId));

    Item persisted = itemDao.findById(ownedItemId).orElseThrow();
    assertEquals("Seed Painting", persisted.getName());
    assertTrue(persisted.isActive());
    assertEquals(
        "Other Painting",
        itemDao.findById(otherSellerItemId).orElseThrow().getName());
  }

  @Test
  void adminCannotUpdateOrDeactivateAnotherUsersItemEvenWithForgedOwnerId() throws Exception {
    AuctionClient admin = authenticatedClient("item_admin", adminId);
    Item before = itemDao.findById(ownedItemId).orElseThrow();

    AuctionMessage updateRequest = AuctionMessage.updateItem(
        admin.nextRequestId(),
        ownedItemId,
        "Admin Forged Update",
        "Forged description",
        "JEWELRY",
        "Hue",
        "/images/forged.jpg",
        "Admin Contact",
        "admin@example.com",
        "0900000000");
    updateRequest.getPayload().addProperty("ownerId", sellerId);
    updateRequest.getPayload().addProperty("sellerId", sellerId);
    AuctionMessage updateResponse = sendRaw(admin, updateRequest);
    assertError(updateResponse, AuctionMessage.ERR_FORBIDDEN);

    AuctionMessage deleteRequest =
        AuctionMessage.deleteItem(admin.nextRequestId(), ownedItemId);
    deleteRequest.getPayload().addProperty("ownerId", sellerId);
    deleteRequest.getPayload().addProperty("sellerId", sellerId);
    AuctionMessage deleteResponse = sendRaw(admin, deleteRequest);
    assertError(deleteResponse, AuctionMessage.ERR_FORBIDDEN);

    Item persisted = itemDao.findById(ownedItemId).orElseThrow();
    assertEquals(before.getOwnerId(), persisted.getOwnerId());
    assertEquals(before.getName(), persisted.getName());
    assertEquals(before.getDescription(), persisted.getDescription());
    assertEquals(before.getCategory(), persisted.getCategory());
    assertEquals(before.getLocation(), persisted.getLocation());
    assertEquals(before.getImagePath(), persisted.getImagePath());
    assertTrue(persisted.isActive());
  }

  @Test
  void invalidIdsAndValidationFailuresReturnInvalidRequestWithCorrelatedRequestIds()
      throws Exception {
    AuctionClient seller = authenticatedClient("item_seller", sellerId);
    assertThrows(IllegalArgumentException.class, () -> seller.deleteItem(0L));
    assertThrows(
        IllegalArgumentException.class,
        () -> seller.updateItem(
            -1L,
            "Name",
            null,
            "ART",
            null,
            null,
            "Owner",
            "owner@example.com",
            "0900000000"));

    AuctionMessage zeroIdUpdate = sendRaw(
        seller,
        AuctionMessage.updateItem(
            seller.nextRequestId(),
            0L,
            "Name",
            null,
            "ART",
            null,
            null,
            "Owner",
            "owner@example.com",
            "0900000000"));
    assertError(zeroIdUpdate, AuctionMessage.ERR_INVALID_REQUEST);

    AuctionMessage negativeIdDelete = sendRaw(
        seller, AuctionMessage.deleteItem(seller.nextRequestId(), -5L));
    assertError(negativeIdDelete, AuctionMessage.ERR_INVALID_REQUEST);

    AuctionMessage missingItemId = sendRaw(
        seller,
        AuctionMessage.request(
            MessageType.UPDATE_ITEM, seller.nextRequestId(), new JsonObject()));
    assertError(missingItemId, AuctionMessage.ERR_INVALID_REQUEST);

    AuctionMessage blankName = sendRaw(
        seller,
        AuctionMessage.updateItem(
            seller.nextRequestId(),
            ownedItemId,
            "   ",
            null,
            "ART",
            null,
            null,
            "Owner",
            "owner@example.com",
            "0900000000"));
    assertError(blankName, AuctionMessage.ERR_INVALID_REQUEST);

    AuctionMessage missingOwnerEmail = sendRaw(
        seller,
        AuctionMessage.request(
            MessageType.UPDATE_ITEM,
            seller.nextRequestId(),
            updatePayload(ownedItemId, "Name", "ART", null)));
    assertError(missingOwnerEmail, AuctionMessage.ERR_INVALID_REQUEST);

    assertItemOperationFailure(
        AuctionMessage.ERR_INVALID_REQUEST,
        () -> seller.updateItem(
            ownedItemId,
            "Name",
            null,
            "UNSUPPORTED",
            null,
            null,
            "Owner",
            "owner@example.com",
            "0900000000"));

    Item persisted = itemDao.findById(ownedItemId).orElseThrow();
    assertEquals("Seed Painting", persisted.getName());
    assertTrue(persisted.isActive());
  }

  @Test
  void missingItemReturnsNotFoundForUpdateAndDelete() throws Exception {
    AuctionClient seller = authenticatedClient("item_seller", sellerId);
    long missingId = 999_999L;

    assertItemOperationFailure(
        AuctionMessage.ERR_NOT_FOUND,
        () -> seller.updateItem(
            missingId,
            "Missing",
            null,
            "ART",
            null,
            null,
            "Owner",
            "owner@example.com",
            "0900000000"));
    assertItemOperationFailure(
        AuctionMessage.ERR_NOT_FOUND, () -> seller.deleteItem(missingId));
  }

  @Test
  void itemAssociatedWithAuctionCannotBeUpdatedOrDeleted() throws Exception {
    AuctionClient seller = authenticatedClient("item_seller", sellerId);
    Item before = itemDao.findById(auctionItemId).orElseThrow();

    assertItemOperationFailure(
        AuctionMessage.ERR_CONFLICT,
        () -> seller.updateItem(
            auctionItemId,
            "Modified Auctioned Painting",
            "Changed",
            "VEHICLE",
            "Hue",
            null,
            "Changed Owner",
            "changed@example.com",
            "0900000001"));
    assertItemOperationFailure(
        AuctionMessage.ERR_CONFLICT, () -> seller.deleteItem(auctionItemId));

    Item persisted = itemDao.findById(auctionItemId).orElseThrow();
    assertEquals(before.getName(), persisted.getName());
    assertEquals(before.getDescription(), persisted.getDescription());
    assertEquals(before.getCategory(), persisted.getCategory());
    assertEquals(before.getOwnerId(), persisted.getOwnerId());
    assertTrue(persisted.isActive());

    Auction auction = auctionDao.findById(auctionId).orElseThrow();
    assertEquals(AuctionStatus.RUNNING, auction.getStatus());
    assertEquals(auctionItemId, auction.getItemId());
    assertEquals(1, bidDao.findByAuctionId(auctionId).size());
  }

  @Test
  void inactiveItemCannotBeUpdatedOrDeleted() throws Exception {
    assertTrue(itemDao.deleteItem(ownedItemId));
    AuctionClient seller = authenticatedClient("item_seller", sellerId);

    assertItemOperationFailure(
        AuctionMessage.ERR_CONFLICT,
        () -> seller.updateItem(
            ownedItemId,
            "Reactivated Name",
            null,
            "ART",
            null,
            null,
            "Owner",
            "owner@example.com",
            "0900000000"));
    assertItemOperationFailure(
        AuctionMessage.ERR_CONFLICT, () -> seller.deleteItem(ownedItemId));

    Item persisted = itemDao.findById(ownedItemId).orElseThrow();
    assertEquals("Seed Painting", persisted.getName());
    assertFalse(persisted.isActive());
  }

  @Test
  void rawUpdateAndDeleteRequestsCorrelateWithDistinctRequestIds() throws Exception {
    AuctionClient seller = authenticatedClient("item_seller", sellerId);
    String updateRequestId = seller.nextRequestId();
    AuctionMessage updateResponse = sendRaw(
        seller,
        AuctionMessage.updateItem(
            updateRequestId,
            ownedItemId,
            "Correlated Update",
            "Description",
            "VEHICLE",
            "Hanoi",
            "/images/car.jpg",
            "Contact",
            "contact@example.com",
            "0900000000"));
    assertEquals(MessageType.ITEM_UPDATED, updateResponse.getType());
    assertEquals(updateRequestId, updateResponse.getRequestId());
    assertEquals(ownedItemId, updateResponse.getPayload().get("itemId").getAsLong());
    assertEquals("Correlated Update", updateResponse.getPayload().get("name").getAsString());
    assertTrue(updateResponse.getPayload().get("active").getAsBoolean());

    String deleteRequestId = seller.nextRequestId();
    assertNotEquals(updateRequestId, deleteRequestId);
    AuctionMessage deleteResponse = sendRaw(
        seller, AuctionMessage.deleteItem(deleteRequestId, ownedItemId));
    assertEquals(MessageType.ITEM_DELETED, deleteResponse.getType());
    assertEquals(deleteRequestId, deleteResponse.getRequestId());
    assertEquals(ownedItemId, deleteResponse.getPayload().get("itemId").getAsLong());
    assertFalse(deleteResponse.getPayload().get("active").getAsBoolean());
  }

  // HELPERS

  private static Connection openTestConnection(String jdbcUrl) throws SQLException {
    Connection connection = DriverManager.getConnection(jdbcUrl);
    try (Statement statement = connection.createStatement()) {
      statement.execute("PRAGMA foreign_keys = ON");
      statement.execute("PRAGMA busy_timeout = 5000");
    }
    return connection;
  }

  private AuctionClient newClient(BlockingQueue<AuctionMessage> inbox) throws IOException {
    return connectClient(server.getLocalPort(), inbox::offer);
  }

  private AuctionClient connectClient(int port, Consumer<AuctionMessage> listener)
      throws IOException {
    AuctionClient client = new AuctionClient();
    openedClients.add(client);
    client.connect("127.0.0.1", port, listener);
    return client;
  }

  private AuctionClient authenticatedClient(String username, long expectedUserId)
      throws Exception {
    AuctionClient client = newClient(new LinkedBlockingQueue<>());
    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), username, DEFAULT_PASSWORD),
        3,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUTH_RESULT, response.getType());
    assertTrue(
        response.getPayload().get("authenticated").getAsBoolean(),
        "Auth failed for '" + username + "': " + response.getPayload());
    assertEquals(expectedUserId, response.getPayload().get("userId").getAsLong());
    return client;
  }

  private long seedUser(
      String username,
      String email,
      String phone,
      String displayName,
      Set<Role> roles)
      throws SQLException {
    User user = new User(
        username,
        email,
        phone,
        PasswordHasher.hash(DEFAULT_PASSWORD),
        displayName,
        Instant.now(),
        true,
        roles);
    return userDao.createUser(user);
  }

  private long createSeedItem(long ownerId, String name, ItemType category)
      throws SQLException {
    Item item = ItemFactory.createItem(
        name,
        ownerId,
        "Seed description",
        category,
        "Hanoi",
        null);
    item.setOwnerName("Seed Owner");
    item.setOwnerEmail("seed@example.com");
    item.setOwnerPhone("0900000000");
    return itemDao.createItem(item);
  }

  private static AuctionClient.ItemOperationException assertItemOperationFailure(
      String expectedCode, Executable executable) {
    AuctionClient.ItemOperationException failure =
        assertThrows(AuctionClient.ItemOperationException.class, executable);
    assertNotNull(failure);
    assertEquals(expectedCode, failure.getErrorCode());
    return failure;
  }

  private static AuctionMessage sendRaw(AuctionClient client, AuctionMessage request)
      throws Exception {
    AuctionMessage response = client.sendAndAwait(request, 3, TimeUnit.SECONDS);
    assertEquals(request.getRequestId(), response.getRequestId());
    return response;
  }

  private static void assertError(AuctionMessage response, String expectedCode) {
    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(expectedCode, response.getPayload().get("code").getAsString());
  }

  private static JsonObject updatePayload(
      long itemId, String name, String category, String description) {
    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", itemId);
    payload.addProperty("name", name);
    payload.addProperty("category", category);
    if (description != null) {
      payload.addProperty("description", description);
    }
    payload.addProperty("ownerName", "Owner");
    payload.addProperty("ownerPhone", "0900000000");
    return payload;
  }
}
