package com.auction.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.FavoriteDAO;
import com.auction.database.ItemDAO;
import com.auction.database.ItemDetailsDAO;
import com.auction.database.ItemMediaDAO;
import com.auction.database.ListingContactDAO;
import com.auction.database.ListingSubmissionDAO;
import com.auction.database.MediaDAO;
import com.auction.database.SessionDAO;
import com.auction.enums.ItemType;
import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.auction.model.Item;
import com.auction.network.AuctionMessage;
import com.auction.network.AuctionServiceGateway;
import com.auction.network.AuctionServiceGatewayImpl;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(value = 30, unit = TimeUnit.SECONDS)
class AuctionServiceListingTest {
  @TempDir
  Path temporaryDirectory;

  private ConnectionProvider provider;
  private MediaDAO mediaDao;
  private List<Long> sellerMedia;
  private List<Long> otherSellerMedia;
  private AuctionServiceImplement service;

  @BeforeEach
  void setUp() throws Exception {
    String jdbcUrl = "jdbc:sqlite:"
        + temporaryDirectory.resolve("listing-service.db").toAbsolutePath();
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
    mediaDao = new MediaDAO(provider);
    sellerMedia = createReadyMedia(1, 4);
    otherSellerMedia = createReadyMedia(2, 3);
    service = createService(FailurePoint.NONE);
  }

  @Test
  void createsGalleryAndAuctionTogetherAndReturnsOriginalOnRetry() throws Exception {
    AuctionService.ListingCommand command = command(
        "00000000-0000-0000-0000-000000000001", "Original title", sellerMedia);

    AuctionService.ListingResult first = service.createListing(1, command);
    AuctionService.ListingResult retry = service.createListing(1, command);

    assertEquals(first.item().getId(), retry.item().getId());
    assertEquals(first.auction().getId(), retry.auction().getId());
    assertEquals(1, count("ITEMS"));
    assertEquals(1, count("AUCTIONS"));
    assertEquals(1, count("LISTING_SUBMISSIONS"));
    assertEquals(3, count("ITEM_MEDIA"));
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "SELECT media_id, position, is_cover FROM ITEM_MEDIA "
                 + "WHERE item_id = ? ORDER BY position")) {
      statement.setLong(1, first.item().getId());
      try (var rows = statement.executeQuery()) {
        for (int position = 0; position < 3; position++) {
          assertTrue(rows.next());
          assertEquals(sellerMedia.get(position), rows.getLong("media_id"));
          assertEquals(position, rows.getInt("position"));
          assertEquals(position == 1 ? 1 : 0, rows.getInt("is_cover"));
        }
        assertTrue(!rows.next());
      }
    }
  }

  @Test
  void changedPayloadConflictsAndSubmissionIdsAreScopedPerUser() throws Exception {
    String key = "00000000-0000-0000-0000-000000000002";
    service.createListing(1, command(key, "First", sellerMedia));
    assertThrows(
        AuctionService.ListingConflictException.class,
        () -> service.createListing(1, command(key, "Changed", sellerMedia)));

    AuctionService.ListingResult otherUser =
        service.createListing(2, command(key, "First", otherSellerMedia));
    assertEquals(2, count("ITEMS"));
    assertEquals(2, count("AUCTIONS"));
    assertEquals(2, count("LISTING_SUBMISSIONS"));
    assertEquals(2L, otherUser.item().getOwnerId());
  }

  @Test
  void rejectsForeignAndPendingMediaWithoutChangingUploadedMedia() throws Exception {
    List<Long> foreignGallery = List.of(
        otherSellerMedia.get(0), sellerMedia.get(0), sellerMedia.get(1));
    assertThrows(
        IllegalArgumentException.class,
        () -> service.createListing(
            1, command("00000000-0000-0000-0000-000000000003", "Foreign", foreignGallery)));

    long pendingId = createPendingMedia(1);
    List<Long> pendingGallery =
        List.of(pendingId, sellerMedia.get(0), sellerMedia.get(1));
    assertThrows(
        IllegalArgumentException.class,
        () -> service.createListing(
            1, command("00000000-0000-0000-0000-000000000004", "Pending", pendingGallery)));

    assertEquals("READY", mediaDao.findById(sellerMedia.get(0)).orElseThrow().state());
    assertEquals("PENDING", mediaDao.findById(pendingId).orElseThrow().state());
    assertNoListingRows();
  }

  @Test
  void rollsBackEveryListingWriteWhenAnyTransactionStageFails() throws Exception {
    for (FailurePoint failurePoint : List.of(
        FailurePoint.ITEM_INSERT,
        FailurePoint.GALLERY_INSERT,
        FailurePoint.AUCTION_INSERT,
        FailurePoint.SUBMISSION_COMPLETE)) {
      service = createService(failurePoint);
      String key = UUID.randomUUID().toString();
      assertThrows(
          IllegalStateException.class,
          () -> service.createListing(1, command(key, "Rollback", sellerMedia)));
      assertNoListingRows();
      assertEquals("READY", mediaDao.findById(sellerMedia.getFirst()).orElseThrow().state());
    }
  }

  @Test
  void gatewayMapsExhaustedListingBusyRetriesToServerBusyError() throws Exception {
    ConnectionProvider busyProvider = () -> {
      Connection connection = provider.getConnection();
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA busy_timeout = 0");
      }
      return connection;
    };
    AuctionServiceImplement busyService = new AuctionServiceImplement(
        new AuctionDAO(provider),
        new BidDAO(provider),
        new ItemDAO(provider),
        new SessionDAO(provider),
        new FavoriteDAO(provider),
        busyProvider,
        mediaDao,
        new ItemMediaDAO(provider),
        new ListingSubmissionDAO());
    AuctionServiceGateway gateway =
        new AuctionServiceGatewayImpl(busyService, null, null);
    String submissionId = "00000000-0000-0000-0000-000000000011";
    Instant start = Instant.now().plusSeconds(3_600);
    Instant end = start.plusSeconds(3_600);

    Connection lockHolder = provider.getConnection();
    AuctionServiceGateway.ServiceException failure;
    try {
      lockHolder.setAutoCommit(false);
      try (Statement statement = lockHolder.createStatement()) {
        assertEquals(1, statement.executeUpdate(
            "UPDATE USERS SET display_name = display_name WHERE user_id = 1"));
      }
      failure = assertThrows(
          AuctionServiceGateway.ServiceException.class,
          () -> gateway.createListing(
              1,
              submissionId,
              "Busy listing",
              "description",
              "ART",
              "Hanoi",
              sellerMedia.subList(0, 3),
              sellerMedia.get(1),
              100L,
              start.toString(),
              end.toString(),
              null,
              null,
              null));
    } finally {
      try {
        lockHolder.rollback();
      } finally {
        lockHolder.close();
      }
    }

    assertEquals(AuctionMessage.ERR_SERVER_BUSY, failure.getErrorCode());
    assertNoListingRows();

    AuctionServiceGateway.ListingSnapshot retried = gateway.createListing(
        1,
        submissionId,
        "Busy listing",
        "description",
        "ART",
        "Hanoi",
        sellerMedia.subList(0, 3),
        sellerMedia.get(1),
        100L,
        start.toString(),
        end.toString(),
        null,
        null,
        null);
    assertEquals(submissionId, retried.submissionId());
    assertEquals(1, count("ITEMS"));
    assertEquals(1, count("AUCTIONS"));
    assertEquals(1, count("LISTING_SUBMISSIONS"));
  }

  @Test
  void concurrentSameKeyRequestsReturnOneCommittedListing() throws Exception {
    AuctionService.ListingCommand command = command(
        "00000000-0000-0000-0000-000000000005", "Concurrent", sellerMedia);
    CountDownLatch start = new CountDownLatch(1);
    try (var executor = Executors.newFixedThreadPool(2)) {
      var first = executor.submit(() -> {
        start.await();
        return service.createListing(1, command);
      });
      var second = executor.submit(() -> {
        start.await();
        return service.createListing(1, command);
      });
      start.countDown();
      AuctionService.ListingResult firstResult = first.get(10, TimeUnit.SECONDS);
      AuctionService.ListingResult secondResult = second.get(10, TimeUnit.SECONDS);
      assertEquals(firstResult.item().getId(), secondResult.item().getId());
      assertEquals(firstResult.auction().getId(), secondResult.auction().getId());
    }
    assertEquals(1, count("ITEMS"));
    assertEquals(1, count("AUCTIONS"));
    assertEquals(1, count("LISTING_SUBMISSIONS"));
  }

  @Test
  void validatesSessionAndCapacityInsideListingTransaction() throws Exception {
    SessionDAO sessions = new SessionDAO(provider);
    Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    Instant start = now.plusSeconds(3_600);
    Instant end = start.plusSeconds(3_600);
    long sessionId = sessions.createSession(new SessionDAO.AuctionSession(
        null,
        "Single lot session",
        null,
        "ART",
        start,
        end,
        now.plusSeconds(1_800),
        1,
        "OPEN",
        now));

    service.createListing(1, new AuctionService.ListingCommand(
        "00000000-0000-0000-0000-000000000006",
        "Session lot",
        null,
        ItemType.ART,
        null,
        sellerMedia.subList(0, 3),
        sellerMedia.getFirst(),
        100,
        start,
        end,
        sessionId));
    assertThrows(
        IllegalStateException.class,
        () -> service.createListing(1, new AuctionService.ListingCommand(
            "00000000-0000-0000-0000-000000000007",
            "Overflow lot",
            null,
            ItemType.ART,
            null,
            sellerMedia.subList(1, 4),
            sellerMedia.get(1),
            100,
            start,
            end,
            sessionId)));
    assertThrows(
        IllegalArgumentException.class,
        () -> service.createListing(1, new AuctionService.ListingCommand(
            "00000000-0000-0000-0000-000000000008",
            "Missing session",
            null,
            ItemType.ART,
            null,
            sellerMedia.subList(1, 4),
            sellerMedia.get(1),
            100,
            start,
            end,
            999L)));
    assertEquals(1, count("ITEMS"));
    assertEquals(1, count("AUCTIONS"));
    assertEquals(1, count("LISTING_SUBMISSIONS"));
  }

  @Test
  void persistsItemDetailsAndListingContactAtomicallyWithNormalization() throws Exception {
    AuctionServiceImplement service = createService(FailurePoint.NONE);
    List<Long> mediaIds = createReadyMedia(1, 3);
    Instant start = Instant.now().plusSeconds(3_600);
    Instant end = start.plusSeconds(3_600);
    String submissionId = "00000000-0000-0000-0000-000000000009";

    AuctionService.ListingResult result = service.createListing(
        1,
        new AuctionService.ListingCommand(
            submissionId,
            "Signed Artwork",
            "Oil on canvas",
            ItemType.ART,
            "Hanoi",
            mediaIds,
            mediaIds.get(0),
            500_000L,
            start,
            end,
            null,
            new ItemDetails("  Artist Name  ", "Not sure", "  Estate  ", "  Mint  "),
            new ListingContact("  Nguyen Van A  ", "seller@example.com", "+84", "0901234567")));

    ItemDetailsDAO detailsDao = new ItemDetailsDAO();
    ListingContactDAO contactDao = new ListingContactDAO();
    ItemDAO itemDao = new ItemDAO(provider);
    try (Connection connection = provider.getConnection()) {
      assertEquals(
          new ItemDetails("Artist Name", "NOT_SURE", "Estate", "Mint"),
          detailsDao.findByItemId(connection, result.item().getId()).orElseThrow());
      assertEquals(
          new ListingContact("Nguyen Van A", "seller@example.com", "+84", "0901234567"),
          contactDao.findByAuctionId(connection, result.auction().getId()).orElseThrow());
      Item persistedItem =
          itemDao.findById(connection, result.item().getId()).orElseThrow();
      assertEquals("Nguyen Van A", persistedItem.getOwnerName());
      assertEquals("seller@example.com", persistedItem.getOwnerEmail());
      assertEquals("0901234567", persistedItem.getOwnerPhone());
    }

    assertThrows(
        AuctionService.ListingConflictException.class,
        () -> service.createListing(
            1,
            new AuctionService.ListingCommand(
                submissionId,
                "Signed Artwork",
                "Oil on canvas",
                ItemType.ART,
                "Hanoi",
                mediaIds,
                mediaIds.get(0),
                500_000L,
                start,
                end,
                null,
                new ItemDetails("Different Artist", "SIGNED", "Estate", "Mint"),
                new ListingContact("Nguyen Van A", "seller@example.com", "+84", "0901234567"))));
  }

  @Test
  void legacyFingerprintReplaysExistingListingWithoutCreatingNewRows() throws Exception {
    String submissionId = "00000000-0000-0000-0000-000000000010";
    List<Long> mediaIds = List.copyOf(sellerMedia.subList(0, 3));
    Instant start = Instant.now()
        .plusSeconds(3_600)
        .truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    Instant end = start.plusSeconds(3_600);
    AuctionService.ListingCommand legacyCommand = new AuctionService.ListingCommand(
        submissionId,
        "Legacy listing",
        "description",
        ItemType.ART,
        "Hanoi",
        mediaIds,
        mediaIds.get(1),
        100L,
        start,
        end,
        null);
    AuctionService.ListingResult original = service.createListing(1, legacyCommand);
    String legacyHash = legacyFingerprint(legacyCommand);
    updateStoredFingerprint(1, submissionId, legacyHash);

    AuctionService.ListingResult replay = service.createListing(1, legacyCommand);

    assertEquals(original.item().getId(), replay.item().getId());
    assertEquals(original.auction().getId(), replay.auction().getId());
    assertEquals(submissionId, replay.submissionId());
    assertEquals(legacyHash, storedFingerprint(1, submissionId));
    assertLegacyReplayRows();

    AuctionService.ListingCommand paddedLegacyCommand = new AuctionService.ListingCommand(
        submissionId,
        "  Legacy listing  ",
        "  description  ",
        ItemType.ART,
        "  Hanoi  ",
        mediaIds,
        mediaIds.get(1),
        100L,
        start,
        end,
        null);
    AuctionService.ListingResult normalizedReplay = service.createListing(1, paddedLegacyCommand);
    assertEquals(original.item().getId(), normalizedReplay.item().getId());
    assertEquals(original.auction().getId(), normalizedReplay.auction().getId());

    List<AuctionService.ListingCommand> changedCorePayloads = List.of(
        new AuctionService.ListingCommand(
            submissionId, "Changed name", "description", ItemType.ART, "Hanoi",
            mediaIds, mediaIds.get(1), 100L, start, end, null),
        new AuctionService.ListingCommand(
            submissionId, "Legacy listing", "description", ItemType.ART, "Saigon",
            mediaIds, mediaIds.get(1), 100L, start, end, null),
        new AuctionService.ListingCommand(
            submissionId, "Legacy listing", "description", ItemType.ART, "Hanoi",
            List.of(mediaIds.get(1), mediaIds.get(0), mediaIds.get(2)),
            mediaIds.get(1), 100L, start, end, null),
        new AuctionService.ListingCommand(
            submissionId, "Legacy listing", "description", ItemType.ART, "Hanoi",
            mediaIds, mediaIds.get(0), 100L, start, end, null));
    for (AuctionService.ListingCommand changed : changedCorePayloads) {
      assertThrows(
          AuctionService.ListingConflictException.class,
          () -> service.createListing(1, changed));
    }

    AuctionService.ListingCommand withNewDetails = new AuctionService.ListingCommand(
        submissionId, "Legacy listing", "description", ItemType.ART, "Hanoi",
        mediaIds, mediaIds.get(1), 100L, start, end, null,
        new ItemDetails("New detail", null, null, null), null);
    assertThrows(
        AuctionService.ListingConflictException.class,
        () -> service.createListing(1, withNewDetails));

    AuctionService.ListingCommand withNewContact = new AuctionService.ListingCommand(
        submissionId, "Legacy listing", "description", ItemType.ART, "Hanoi",
        mediaIds, mediaIds.get(1), 100L, start, end, null,
        null,
        new ListingContact("New Contact", "new@example.com", "+84", "0900000000"));
    assertThrows(
        AuctionService.ListingConflictException.class,
        () -> service.createListing(1, withNewContact));

    assertEquals(legacyHash, storedFingerprint(1, submissionId));
    assertLegacyReplayRows();
  }

  private AuctionServiceImplement createService(FailurePoint failurePoint) {
    ItemDAO items = new ItemDAO(provider) {
      @Override
      public long insert(Connection connection, Item item) throws SQLException {
        if (failurePoint == FailurePoint.ITEM_INSERT) {
          throw new SQLException("injected item insertion failure");
        }
        return super.insert(connection, item);
      }
    };
    AuctionDAO auctions = new AuctionDAO(provider) {
      @Override
      public long insert(
          Connection connection, com.auction.model.Auction auction, Long sessionId)
          throws SQLException {
        long id = super.insert(connection, auction, sessionId);
        if (failurePoint == FailurePoint.AUCTION_INSERT) {
          throw new SQLException("injected auction insertion failure");
        }
        return id;
      }
    };
    ItemMediaDAO galleries = new ItemMediaDAO(provider) {
      @Override
      public void insertOrderedGallery(
          Connection connection, long itemId, List<Long> mediaIds, long coverMediaId)
          throws SQLException {
        super.insertOrderedGallery(connection, itemId, mediaIds, coverMediaId);
        if (failurePoint == FailurePoint.GALLERY_INSERT) {
          throw new SQLException("injected gallery insertion failure");
        }
      }
    };
    ListingSubmissionDAO submissions = new ListingSubmissionDAO() {
      @Override
      public void complete(
          Connection connection,
          long userId,
          String submissionId,
          long itemId,
          long auctionId) throws SQLException {
        super.complete(connection, userId, submissionId, itemId, auctionId);
        if (failurePoint == FailurePoint.SUBMISSION_COMPLETE) {
          throw new SQLException("injected idempotency completion failure");
        }
      }
    };
    return new AuctionServiceImplement(
        auctions,
        new BidDAO(provider),
        items,
        new SessionDAO(provider),
        new FavoriteDAO(provider),
        provider,
        mediaDao,
        galleries,
        submissions);
  }

  private AuctionService.ListingCommand command(
      String submissionId, String name, List<Long> mediaIds) {
    return new AuctionService.ListingCommand(
        submissionId,
        name,
        "description",
        ItemType.ART,
        "Hanoi",
        mediaIds.subList(0, 3),
        mediaIds.get(1),
        100,
        Instant.now().plusSeconds(3_600),
        Instant.now().plusSeconds(7_200),
        null);
  }

  private List<Long> createReadyMedia(long ownerId, int count) throws Exception {
    List<Long> ids = new ArrayList<>();
    String sha256 = "a".repeat(64);
    for (int index = 0; index < count; index++) {
      long id = createPendingMedia(ownerId);
      try (Connection connection = provider.getConnection()) {
        connection.setAutoCommit(false);
        mediaDao.recordChunkAndAdvance(
            connection, id, 0, 100, sha256, Instant.now());
        assertTrue(mediaDao.markReady(
            connection, id, 100, "image/png", sha256, Instant.now()));
        connection.commit();
      }
      ids.add(id);
    }
    return ids;
  }

  private long createPendingMedia(long ownerId) throws Exception {
    Instant now = Instant.now();
    return mediaDao.createPending(
        UUID.randomUUID().toString(),
        ownerId,
        UUID.randomUUID().toString(),
        100,
        now,
        now.plusSeconds(3_600));
  }

  private void seedUser(long id, String username) throws Exception {
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
                 + "display_name, created_at_utc) VALUES (?, ?, ?, ?, 'hash', ?, ?)")) {
      statement.setLong(1, id);
      statement.setString(2, username);
      statement.setString(3, username + "@example.test");
      statement.setString(4, "09000000" + id);
      statement.setString(5, username);
      statement.setString(6, Instant.now().toString());
      statement.executeUpdate();
    }
  }

  private int count(String table) throws Exception {
    try (Connection connection = provider.getConnection();
         Statement statement = connection.createStatement();
         var rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
      assertTrue(rows.next());
      return rows.getInt(1);
    }
  }

  private void assertLegacyReplayRows() throws Exception {
    assertEquals(1, count("ITEMS"));
    assertEquals(1, count("AUCTIONS"));
    assertEquals(3, count("ITEM_MEDIA"));
    assertEquals(1, count("LISTING_SUBMISSIONS"));
  }

  private void updateStoredFingerprint(long userId, String submissionId, String fingerprint)
      throws Exception {
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "UPDATE LISTING_SUBMISSIONS SET payload_sha256 = ? "
                 + "WHERE user_id = ? AND submission_id = ?")) {
      statement.setString(1, fingerprint);
      statement.setLong(2, userId);
      statement.setString(3, submissionId);
      assertEquals(1, statement.executeUpdate());
    }
  }

  private String storedFingerprint(long userId, String submissionId) throws Exception {
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "SELECT payload_sha256 FROM LISTING_SUBMISSIONS "
                 + "WHERE user_id = ? AND submission_id = ?")) {
      statement.setLong(1, userId);
      statement.setString(2, submissionId);
      try (var rows = statement.executeQuery()) {
        assertTrue(rows.next());
        return rows.getString(1);
      }
    }
  }

  private static String legacyFingerprint(AuctionService.ListingCommand command) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream output = new DataOutputStream(bytes)) {
      output.writeUTF(command.name());
      writeLegacyNullableString(output, command.description());
      output.writeUTF(command.category().name());
      writeLegacyNullableString(output, command.location());
      output.writeLong(command.startingPrice());
      output.writeUTF(command.startTimeUtc().toString());
      output.writeUTF(command.endTimeUtc().toString());
      output.writeBoolean(command.sessionId() != null);
      if (command.sessionId() != null) {
        output.writeLong(command.sessionId());
      }
      output.writeInt(command.mediaIds().size());
      for (Long mediaId : command.mediaIds()) {
        output.writeLong(mediaId);
      }
      output.writeLong(command.coverMediaId());
    }
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
    return HexFormat.of().formatHex(digest);
  }

  private static void writeLegacyNullableString(DataOutputStream output, String value)
      throws IOException {
    output.writeBoolean(value != null);
    if (value != null) {
      output.writeUTF(value);
    }
  }

  private void assertNoListingRows() throws Exception {
    assertEquals(0, count("ITEMS"));
    assertEquals(0, count("AUCTIONS"));
    assertEquals(0, count("ITEM_MEDIA"));
    assertEquals(0, count("LISTING_SUBMISSIONS"));
  }

  private enum FailurePoint {
    NONE,
    ITEM_INSERT,
    GALLERY_INSERT,
    AUCTION_INSERT,
    SUBMISSION_COMPLETE
  }
}
