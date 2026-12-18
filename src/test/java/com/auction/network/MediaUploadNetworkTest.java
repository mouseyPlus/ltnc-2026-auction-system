package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import com.auction.database.UserDAO;
import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.auction.enums.Role;
import com.auction.model.User;
import com.auction.service.AuctionScheduler;
import com.auction.service.AuctionServiceImplement;
import com.auction.service.AuthenticationService;
import com.auction.service.AuthenticationServiceImpl;
import com.auction.service.MediaStorageService;
import com.auction.service.PasswordHasher;
import com.auction.ui.service.SocketAuctionService;
import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(value = 30, unit = TimeUnit.SECONDS)
class MediaUploadNetworkTest {
  private static final String PASSWORD = "MediaTest@2026";

  @TempDir
  Path temporaryDirectory;

  private final List<AuctionClient> clients = new ArrayList<>();
  private ConnectionProvider provider;
  private MediaDAO mediaDao;
  private ItemMediaDAO itemMediaDao;
  private AuctionServiceImplement auctionService;
  private BidDAO bidDao;
  private Path storageRoot;
  private AuctionServer server;
  private AuctionScheduler scheduler;
  private long sellerOneId;
  private long sellerTwoId;
  private long bidderId;

  @BeforeEach
  void setUp() throws Exception {
    Path databaseFile = temporaryDirectory.resolve("media-upload-network.db");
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

    UserDAO userDao = new UserDAO(provider);
    mediaDao = new MediaDAO(provider);
    sellerOneId = seedUser(userDao, "seller-one", "seller-one@example.test", "0901000001");
    sellerTwoId = seedUser(userDao, "seller-two", "seller-two@example.test", "0901000002");
    bidderId =
        seedUser(userDao, "bidder", "bidder@example.test", "0901000003", Set.of(Role.BIDDER));

    AuctionDAO auctionDao = new AuctionDAO(provider);
    bidDao = new BidDAO(provider);
    ItemDAO itemDao = new ItemDAO(provider);
    itemMediaDao = new ItemMediaDAO(provider);
    AuthenticationService authService = new AuthenticationServiceImpl(userDao);
    auctionService = new AuctionServiceImplement(
        auctionDao,
        bidDao,
        itemDao,
        new SessionDAO(provider),
        new FavoriteDAO(provider),
        provider,
        mediaDao,
        itemMediaDao,
        new ListingSubmissionDAO());
    scheduler = new AuctionScheduler(auctionService, auctionDao);
    storageRoot = temporaryDirectory.resolve("isolated-media");
    MediaStorageService storage = new MediaStorageService(mediaDao, provider, storageRoot);
    storage.recover();
    AuctionServiceGateway gateway =
        new AuctionServiceGatewayImpl(auctionService, authService, scheduler, storage);
    server = new AuctionServer(0, gateway);
    server.start();
  }

  @AfterEach
  void tearDown() {
    clients.forEach(AuctionClient::close);
    if (server != null) {
      server.stop();
    }
    if (scheduler != null) {
      scheduler.close();
    }
  }

  @Test
  void clientUploadsImageThroughTcpAndServerPersistsReadyObject() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    byte[] image = pngImage();

    AuctionClient.CompletedMedia completed = seller.uploadMedia(image);

    MediaDAO.MediaRecord stored = mediaDao.findById(completed.mediaId()).orElseThrow();
    Path finalObject = storageRoot.resolve("objects").resolve(stored.storageKey() + ".media");
    assertEquals("READY", stored.state());
    assertEquals("image/png", completed.contentType());
    assertEquals(image.length, completed.sizeBytes());
    assertEquals(sha256(image), completed.sha256());
    assertTrue(Files.isRegularFile(finalObject));
    assertTrue(java.util.Arrays.equals(image, Files.readAllBytes(finalObject)));
    assertFalse(Files.exists(
        storageRoot.resolve("staging").resolve(completed.uploadId() + ".part")));
  }

  private static String sha256(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  @Test
  void avatarMetadataSurvivesReloginAndOnlyOwnerCanDownloadAvatar()
      throws Exception {

    // 1. User A đăng nhập và upload Avatar.
    AuctionClient userA = newClient();
    authenticate(userA, "seller-one");

    byte[] originalAvatar = pngImage(64, 64);
    AuctionClient.CompletedMedia uploaded = userA.uploadMedia(originalAvatar);

    // 2. User A cập nhật Avatar.
    AuctionMessage updateResponse = userA.sendAndAwait(
        AuctionMessage.updateCurrentUserAvatar(
            userA.nextRequestId(), uploaded.mediaId()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.USER_PROFILE, updateResponse.getType());

    JsonObject updatedProfile = updateResponse.getPayload();
    assertEquals(
        uploaded.mediaId(),
        updatedProfile.get("avatarMediaId").getAsLong());

    JsonObject updatedMetadata =
        updatedProfile.getAsJsonObject("avatarMetadata");

    assertNotNull(updatedMetadata);
    assertEquals(uploaded.mediaId(), updatedMetadata.get("mediaId").getAsLong());
    assertEquals(originalAvatar.length, updatedMetadata.get("sizeBytes").getAsLong());
    assertEquals("image/png", updatedMetadata.get("contentType").getAsString());
    assertEquals(uploaded.sha256(), updatedMetadata.get("sha256").getAsString());

    // 3. Đóng kết nối cũ, mô phỏng User A đăng nhập lại.
    userA.close();

    AuctionClient userARelogin = newClient();
    authenticate(userARelogin, "seller-one");

    // 4. Lấy lại profile sau khi đăng nhập.
    AuctionMessage profileResponse = userARelogin.sendAndAwait(
        AuctionMessage.getCurrentUserProfile(userARelogin.nextRequestId()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.USER_PROFILE, profileResponse.getType());

    JsonObject profile = profileResponse.getPayload();

    assertEquals(
        uploaded.mediaId(),
        profile.get("avatarMediaId").getAsLong());

    JsonObject avatarMetadata = profile.getAsJsonObject("avatarMetadata");

    assertNotNull(avatarMetadata);
    assertEquals(uploaded.mediaId(), avatarMetadata.get("mediaId").getAsLong());
    assertEquals(originalAvatar.length, avatarMetadata.get("sizeBytes").getAsLong());
    assertEquals("image/png", avatarMetadata.get("contentType").getAsString());
    assertEquals(uploaded.sha256(), avatarMetadata.get("sha256").getAsString());

    // 5. User A tải Avatar sau khi đăng nhập lại.
    AuctionClient.MediaMetadata downloadMetadata =
        new AuctionClient.MediaMetadata(
            uploaded.mediaId(),
            0,
            false,
            avatarMetadata.get("contentType").getAsString(),
            avatarMetadata.get("sizeBytes").getAsLong(),
            avatarMetadata.get("sha256").getAsString());

    AuctionClient.DownloadedMedia downloaded =
        userARelogin.downloadMedia(downloadMetadata);

    assertArrayEquals(originalAvatar, downloaded.bytes());
    assertEquals(uploaded.sha256(), downloaded.metadata().sha256());

    // 6. User B không được tải Avatar riêng của User A.
    AuctionClient userB = newClient();
    authenticate(userB, "seller-two");

    assertThrows(
        IOException.class,
        () -> userB.downloadMediaChunk(uploaded.mediaId(), 0));

    // 7. Guest cũng không được tải Avatar riêng của User A.
    AuctionClient guest = newClient();

    assertThrows(
        IOException.class,
        () -> guest.downloadMediaChunk(uploaded.mediaId(), 0));
  }

  @Test
  void lostListingResponseCanBeRetriedWithStableSubmissionId() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    AuctionClient.CompletedMedia cover = seller.uploadMedia(pngImage(32, 32));
    AuctionClient.CompletedMedia second = seller.uploadMedia(pngImage(33, 33));
    AuctionClient.CompletedMedia third = seller.uploadMedia(pngImage(34, 34));
    List<Long> mediaIds = List.of(cover.mediaId(), second.mediaId(), third.mediaId());
    String submissionId = UUID.randomUUID().toString();
    Instant start = Instant.parse("2027-05-01T10:00:00Z");
    Instant end = start.plusSeconds(3_600);

    AuctionMessage request = AuctionMessage.createListing(
        seller.nextRequestId(),
        submissionId,
        "Atomic listing",
        "description",
        "ART",
        "Hanoi",
        mediaIds,
        second.mediaId(),
        500,
        "2027-05-01T10:00:00.000Z",
        "2027-05-01T11:00:00.000Z",
        null);
    request.getPayload().addProperty("ownerId", sellerTwoId);
    request.getPayload().addProperty("sellerId", sellerTwoId);
    seller.send(request);
    seller.close();

    long[] originalIds = awaitListingResult(sellerOneId, submissionId);
    AuctionClient retryClient = newClient();
    authenticate(retryClient, "seller-one");
    AuctionServiceGateway.ListingSnapshot retry = retryClient.createListing(
        submissionId,
        "Atomic listing",
        "description",
        "ART",
        "Hanoi",
        mediaIds,
        second.mediaId(),
        500,
        start,
        end,
        null);

    assertEquals(originalIds[0], retry.item().itemId());
    assertEquals(originalIds[1], retry.auction().auctionId());
    assertEquals(sellerOneId, retry.item().ownerId());
    assertEquals(sellerOneId, retry.auction().sellerId());

    AuctionClient.ListingCreationException changedPayload = assertThrows(
        AuctionClient.ListingCreationException.class,
        () -> retryClient.createListing(
            submissionId,
            "Different listing",
            "description",
            "ART",
            "Hanoi",
            mediaIds,
            second.mediaId(),
            500,
            start,
            end,
            null));
    assertEquals(AuctionMessage.ERR_CONFLICT, changedPayload.getErrorCode());
    assertEquals(1, retryClient.listMySelling().size());
    assertEquals(1, countRows("LISTING_SUBMISSIONS"));
    assertEquals(1, countRows("ITEMS"));
    assertEquals(1, countRows("AUCTIONS"));
  }

  @Test
  void unauthenticatedCreateListingIsRejectedWithoutClosingConnection() throws Exception {
    AuctionClient guest = newClient();
    AuctionMessage response = guest.sendAndAwait(
        AuctionMessage.createListing(
            guest.nextRequestId(),
            UUID.randomUUID().toString(),
            "Listing",
            null,
            "ART",
            null,
            List.of(1L, 2L, 3L),
            1,
            100,
            Instant.now().plusSeconds(3_600).toString(),
            Instant.now().plusSeconds(7_200).toString(),
            null),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(
        AuctionMessage.ERR_UNAUTHENTICATED,
        response.getPayload().get("code").getAsString());

    authenticate(guest, "seller-one");
    assertTrue(guest.listMySelling().isEmpty());
  }

  @Test
  void pendingListingSnapshotRetrySkipsGalleryUploadAndReplaysCommittedListing()
      throws Exception {
    AuctionClient rawSeller = newClient();
    authenticate(rawSeller, "seller-one");
    ObservingListingClient seller = new ObservingListingClient(rawSeller);
    List<File> photos = writePngFiles("pending-listing", 3);
    Instant start = Instant.parse("2027-06-01T10:00:00Z");
    Instant end = start.plusSeconds(3_600);
    String submissionId = UUID.randomUUID().toString();
    ItemDetails details = new ItemDetails("Le Pho", "SIGNED", "Private collection", "Excellent");
    ListingContact contact =
        new ListingContact("Tran Thi B", "seller@example.com", "+84", "0912345678");
    SocketAuctionService.PendingSubmission pendingSubmission =
        new SocketAuctionService.PendingSubmission(
            submissionId, "Snapshot listing", "description", "ART", "Hanoi",
            500L, start, end, null, details, contact, photos, 1);

    SocketAuctionService.PendingListing pendingListing =
        SocketAuctionService.uploadGallery(seller, pendingSubmission);

    assertEquals(3, seller.uploadCalls);
    assertEquals(3, pendingListing.mediaIds().size());
    assertEquals(pendingListing.mediaIds().get(1), pendingListing.coverMediaId());
    assertEquals(details, pendingListing.details());
    assertEquals(contact, pendingListing.contact());

    seller.dropNextListingResponse = true;
    assertThrows(
        IOException.class,
        () -> SocketAuctionService.createListing(seller, pendingListing));
    assertEquals(1, seller.createListingCalls);
    long[] committed = awaitListingResult(sellerOneId, submissionId);

    AuctionServiceGateway.ListingSnapshot replay =
        SocketAuctionService.createListing(seller, pendingListing);

    assertEquals(2, seller.createListingCalls);
    assertEquals(3, seller.uploadCalls);
    assertEquals(submissionId, replay.submissionId());
    assertEquals(committed[0], replay.item().itemId());
    assertEquals(committed[1], replay.auction().auctionId());
    assertPendingListingRows(pendingListing, replay.item().itemId());

    List<Long> mediaIds = pendingListing.mediaIds();
    List<SocketAuctionService.PendingListing> changedPayloads = List.of(
        new SocketAuctionService.PendingListing(
            submissionId, "Changed name", "description", "ART", "Hanoi",
            mediaIds, mediaIds.get(1), 500L, start, end, null, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "other description", "ART", "Hanoi",
            mediaIds, mediaIds.get(1), 500L, start, end, null, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "JEWELRY", "Hanoi",
            mediaIds, mediaIds.get(1), 500L, start, end, null, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "ART", "Saigon",
            mediaIds, mediaIds.get(1), 500L, start, end, null, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "ART", "Hanoi",
            List.of(mediaIds.get(2), mediaIds.get(1), mediaIds.get(0)),
            mediaIds.get(1), 500L, start, end, null, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "ART", "Hanoi",
            mediaIds, mediaIds.get(0), 500L, start, end, null, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "ART", "Hanoi",
            mediaIds, mediaIds.get(1), 600L, start, end, null, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "ART", "Hanoi",
            mediaIds, mediaIds.get(1), 500L,
            start.plusSeconds(60), end, null, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "ART", "Hanoi",
            mediaIds, mediaIds.get(1), 500L, start, end.plusSeconds(60), null, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "ART", "Hanoi",
            mediaIds, mediaIds.get(1), 500L, start, end, 987654321L, details, contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "ART", "Hanoi",
            mediaIds, mediaIds.get(1), 500L, start, end, null,
            new ItemDetails("Another detail", null, null, null), contact),
        new SocketAuctionService.PendingListing(
            submissionId, "Snapshot listing", "description", "ART", "Hanoi",
            mediaIds, mediaIds.get(1), 500L, start, end, null, details,
            new ListingContact("Other Contact", "other@example.com", "+84", "0900000000")));
    for (SocketAuctionService.PendingListing changed : changedPayloads) {
      AuctionClient.ListingCreationException conflict = assertThrows(
          AuctionClient.ListingCreationException.class,
          () -> SocketAuctionService.createListing(seller, changed));
      assertEquals(AuctionMessage.ERR_CONFLICT, conflict.getErrorCode());
    }
    assertEquals(3, seller.uploadCalls);
    assertPendingListingRows(pendingListing, replay.item().itemId());
  }

  @Test
  void schedulerSynchronizesListingOnlyAfterAtomicCommit() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    AuctionClient.CompletedMedia cover = seller.uploadMedia(pngImage(35, 35));
    AuctionClient.CompletedMedia second = seller.uploadMedia(pngImage(36, 36));
    AuctionClient.CompletedMedia third = seller.uploadMedia(pngImage(37, 37));
    Instant start = Instant.now().minusSeconds(10);
    Instant end = Instant.now().plusSeconds(3_600);

    AuctionServiceGateway.ListingSnapshot listing = seller.createListing(
        UUID.randomUUID().toString(),
        "Scheduler listing",
        null,
        "ART",
        null,
        List.of(cover.mediaId(), second.mediaId(), third.mediaId()),
        cover.mediaId(),
        100,
        start,
        end,
        null);

    assertEquals("RUNNING", listing.auction().status());
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "SELECT status FROM AUCTIONS WHERE auction_id = ?")) {
      statement.setLong(1, listing.auction().auctionId());
      try (var row = statement.executeQuery()) {
        assertTrue(row.next());
        assertEquals("RUNNING", row.getString(1));
      }
    }
  }

  @Test
  void createListingPersistsItemDetailsAndSellerContactOverSocket() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    AuctionClient.CompletedMedia cover = seller.uploadMedia(pngImage(38, 38));
    AuctionClient.CompletedMedia second = seller.uploadMedia(pngImage(39, 39));
    AuctionClient.CompletedMedia third = seller.uploadMedia(pngImage(40, 40));
    Instant start = Instant.now().plusSeconds(3_600);
    Instant end = start.plusSeconds(3_600);
    ItemDetails details = new ItemDetails("Le Pho", "SIGNED", "Private collection", "Excellent");
    ListingContact contact =
        new ListingContact("Tran Thi B", "seller@example.com", "+84", "0912345678");

    AuctionServiceGateway.ListingSnapshot listing = seller.createListing(
        UUID.randomUUID().toString(),
        "Silk Painting",
        "Framed silk painting",
        "ART",
        "Ho Chi Minh City",
        List.of(cover.mediaId(), second.mediaId(), third.mediaId()),
        cover.mediaId(),
        2_000_000L,
        start,
        end,
        null,
        details,
        contact);

    ItemDetailsDAO detailsDao = new ItemDetailsDAO();
    ListingContactDAO contactDao = new ListingContactDAO();
    try (Connection connection = provider.getConnection()) {
      assertEquals(
          details,
          detailsDao.findByItemId(connection, listing.item().itemId()).orElseThrow());
      assertEquals(
          contact,
          contactDao.findByAuctionId(connection, listing.auction().auctionId()).orElseThrow());
    }
  }

  @Test
  void unauthenticatedAndOtherOwnersCannotUseUploads() throws Exception {
    AuctionClient unauthenticated = newClient();
    AuctionClient.MediaUploadException unauthenticatedFailure =
        assertThrows(
            AuctionClient.MediaUploadException.class,
            () -> unauthenticated.startMediaUpload(64));
    assertEquals(AuctionMessage.ERR_UNAUTHENTICATED, unauthenticatedFailure.getErrorCode());
    AuctionClient.MediaUploadException unauthenticatedAppend = assertThrows(
        AuctionClient.MediaUploadException.class,
        () -> unauthenticated.appendMediaChunk(
            "123e4567-e89b-12d3-a456-426614174000", 0, new byte[] {1}));
    AuctionClient.MediaUploadException unauthenticatedComplete = assertThrows(
        AuctionClient.MediaUploadException.class,
        () -> unauthenticated.completeMediaUpload("123e4567-e89b-12d3-a456-426614174000"));
    assertEquals(AuctionMessage.ERR_UNAUTHENTICATED, unauthenticatedAppend.getErrorCode());
    assertEquals(AuctionMessage.ERR_UNAUTHENTICATED, unauthenticatedComplete.getErrorCode());

    AuctionClient owner = newClient();
    AuctionClient otherSeller = newClient();
    authenticate(owner, "seller-one");
    authenticate(otherSeller, "seller-two");
    JsonObject spoofedOwnerPayload = new JsonObject();
    spoofedOwnerPayload.addProperty("expectedSizeBytes", 4);
    spoofedOwnerPayload.addProperty("uploadedByUserId", sellerTwoId);
    AuctionMessage started = owner.sendAndAwait(
        AuctionMessage.request(
            MessageType.START_MEDIA_UPLOAD, owner.nextRequestId(), spoofedOwnerPayload),
        5,
        TimeUnit.SECONDS);
    AuctionClient.MediaUploadSession upload = new AuctionClient.MediaUploadSession(
        started.getPayload().get("mediaId").getAsLong(),
        started.getPayload().get("uploadId").getAsString(),
        started.getPayload().get("expectedSizeBytes").getAsLong(),
        started.getPayload().get("nextOffset").getAsLong());
    assertEquals(
        sellerOneId,
        mediaDao.findByUploadId(upload.uploadId()).orElseThrow().uploadedByUserId());

    AuctionClient.MediaUploadException appendFailure =
        assertThrows(
            AuctionClient.MediaUploadException.class,
            () -> otherSeller.appendMediaChunk(
                upload.uploadId(), 0, new byte[] {1, 2, 3, 4}));
    AuctionClient.MediaUploadException completeFailure =
        assertThrows(
            AuctionClient.MediaUploadException.class,
            () -> otherSeller.completeMediaUpload(upload.uploadId()));
    assertEquals(AuctionMessage.ERR_FORBIDDEN, appendFailure.getErrorCode());
    assertEquals(AuctionMessage.ERR_FORBIDDEN, completeFailure.getErrorCode());
    assertEquals(
        "PENDING",
        mediaDao.findByUploadId(upload.uploadId()).orElseThrow().state());
  }

  @Test
  void authenticatedBidderCanUploadOwnMediaAndSetOwnAvatar() throws Exception {
    AuctionClient bidder = newClient();
    authenticate(bidder, "bidder");

    AuctionClient.CompletedMedia completed = bidder.uploadMedia(pngImage());

    MediaDAO.MediaRecord stored = mediaDao.findById(completed.mediaId()).orElseThrow();
    assertEquals("READY", stored.state());
    assertEquals(bidderId, stored.uploadedByUserId());
    assertEquals("image/png", completed.contentType());

    AuctionMessage avatar = bidder.sendAndAwait(
        AuctionMessage.updateCurrentUserAvatar(bidder.nextRequestId(), completed.mediaId()),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.USER_PROFILE, avatar.getType());
    assertEquals(
        completed.mediaId(), avatar.getPayload().get("avatarMediaId").getAsLong());
    Long persistedAvatar =
        new UserDAO(provider).findById(bidderId).orElseThrow().getAvatarMediaId();
    assertNotNull(persistedAvatar);
    assertEquals(completed.mediaId(), persistedAvatar.longValue());
  }

  @Test
  void authenticatedBidderCannotCreateListingsWithOwnedMedia() throws Exception {
    AuctionClient bidder = newClient();
    authenticate(bidder, "bidder");
    AuctionClient.CompletedMedia cover = bidder.uploadMedia(pngImage(32, 32));
    AuctionClient.CompletedMedia second = bidder.uploadMedia(pngImage(33, 33));
    AuctionClient.CompletedMedia third = bidder.uploadMedia(pngImage(34, 34));
    List<Long> mediaIds = List.of(cover.mediaId(), second.mediaId(), third.mediaId());
    Instant start = Instant.now().plusSeconds(3_600);
    Instant end = start.plusSeconds(3_600);

    AuctionClient.ListingCreationException failure = assertThrows(
        AuctionClient.ListingCreationException.class,
        () -> bidder.createListing(
            UUID.randomUUID().toString(),
            "Bidder listing",
            "Bidder may not create listings",
            "ART",
            "Hanoi",
            mediaIds,
            cover.mediaId(),
            500L,
            start,
            end,
            null));

    assertEquals(AuctionMessage.ERR_FORBIDDEN, failure.getErrorCode());
    assertEquals(0, countRows("ITEMS"));
    assertEquals(0, countRows("AUCTIONS"));
    assertEquals(0, countRows("LISTING_SUBMISSIONS"));
  }

  @Test
  void bidderCannotSetAvatarFromAnotherUsersMedia() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    AuctionClient.CompletedMedia sellerMedia = seller.uploadMedia(pngImage(40, 40));

    AuctionClient bidder = newClient();
    authenticate(bidder, "bidder");
    AuctionClient.CompletedMedia bidderMedia = bidder.uploadMedia(pngImage(41, 41));
    AuctionMessage ownAvatar = bidder.sendAndAwait(
        AuctionMessage.updateCurrentUserAvatar(bidder.nextRequestId(), bidderMedia.mediaId()),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.USER_PROFILE, ownAvatar.getType());
    assertEquals(
        bidderMedia.mediaId(), ownAvatar.getPayload().get("avatarMediaId").getAsLong());

    AuctionMessage forbidden = bidder.sendAndAwait(
        AuctionMessage.updateCurrentUserAvatar(bidder.nextRequestId(), sellerMedia.mediaId()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, forbidden.getType());
    assertEquals(
        AuctionMessage.ERR_FORBIDDEN, forbidden.getPayload().get("code").getAsString());
    Long persistedAvatar =
        new UserDAO(provider).findById(bidderId).orElseThrow().getAvatarMediaId();
    assertNotNull(persistedAvatar);
    assertEquals(bidderMedia.mediaId(), persistedAvatar.longValue());
  }

  @Test
  void clientSplitsChunksAndServerAcknowledgesOnlyCommittedProgress() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    byte[] image = pngImage(256, 256);

    AuctionClient.CompletedMedia completed = seller.uploadMedia(image);

    MediaDAO.MediaRecord stored = mediaDao.findById(completed.mediaId()).orElseThrow();
    assertEquals("READY", stored.state());
    try (Connection connection = provider.getConnection();
         var query = connection.prepareStatement(
             "SELECT byte_offset, byte_length FROM MEDIA_UPLOAD_CHUNKS "
                 + "WHERE media_id = ? ORDER BY byte_offset")) {
      query.setLong(1, stored.mediaId());
      try (var chunks = query.executeQuery()) {
        long expectedOffset = 0;
        int chunkCount = 0;
        while (chunks.next()) {
          assertEquals(expectedOffset, chunks.getLong("byte_offset"));
          int length = chunks.getInt("byte_length");
          assertTrue(length > 0 && length <= MediaDAO.MAX_CHUNK_BYTES);
          expectedOffset += length;
          chunkCount++;
        }
        assertTrue(chunkCount > 1);
        assertEquals(image.length, expectedOffset);
      }
    }
  }

  @Test
  void exactChunkRetryReturnsProgressButConflictingAndInvalidOffsetsFail() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    AuctionClient.MediaUploadSession upload = seller.startMediaUpload(8);
    byte[] chunk = new byte[] {1, 2, 3, 4};

    assertEquals(4, seller.appendMediaChunk(upload.uploadId(), 0, chunk).nextOffset());
    assertEquals(4, seller.appendMediaChunk(upload.uploadId(), 0, chunk).nextOffset());
    AuctionClient.MediaUploadException conflict = assertThrows(
        AuctionClient.MediaUploadException.class,
        () -> seller.appendMediaChunk(upload.uploadId(), 0, new byte[] {4, 3, 2, 1}));
    assertEquals(AuctionMessage.ERR_CONFLICT, conflict.getErrorCode());
    AuctionClient.MediaUploadException gap = assertThrows(
        AuctionClient.MediaUploadException.class,
        () -> seller.appendMediaChunk(upload.uploadId(), 6, chunk));
    assertEquals(AuctionMessage.ERR_INVALID_REQUEST, gap.getErrorCode());
    assertEquals(
        4,
        mediaDao.findByUploadId(upload.uploadId()).orElseThrow().nextOffset());
  }

  @Test
  void invalidImageCompletionReturnsSanitizedErrorAndKeepsUploadPending() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    byte[] invalidImage = new byte[] {1, 2, 3, 4};
    AuctionClient.MediaUploadSession upload = seller.startMediaUpload(invalidImage.length);
    seller.appendMediaChunk(upload.uploadId(), 0, invalidImage);

    AuctionClient.MediaUploadException failure = assertThrows(
        AuctionClient.MediaUploadException.class,
        () -> seller.completeMediaUpload(upload.uploadId()));

    assertEquals(AuctionMessage.ERR_INVALID_REQUEST, failure.getErrorCode());
    assertFalse(failure.getMessage().contains(storageRoot.toString()));
    assertFalse(failure.getMessage().toLowerCase().contains("sql"));
    assertEquals(
        "PENDING",
        mediaDao.findByUploadId(upload.uploadId()).orElseThrow().state());
    assertTrue(Files.isRegularFile(
        storageRoot.resolve("staging").resolve(upload.uploadId() + ".part")));
  }

  @Test
  void tcpCompletionRetryReturnsTheSameReadyMetadataWithCorrelation() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    byte[] image = pngImage();
    AuctionClient.MediaUploadSession upload = seller.startMediaUpload(image.length);
    seller.appendMediaChunk(upload.uploadId(), 0, image);
    AuctionClient.CompletedMedia completed = seller.completeMediaUpload(upload.uploadId());
    String retryRequestId = seller.nextRequestId();

    AuctionMessage retry = seller.sendAndAwait(
        AuctionMessage.completeMediaUpload(retryRequestId, upload.uploadId()),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.MEDIA_UPLOAD_COMPLETED, retry.getType());
    assertEquals(retryRequestId, retry.getRequestId());
    assertEquals(completed.mediaId(), retry.getPayload().get("mediaId").getAsLong());
    assertEquals(upload.uploadId(), retry.getPayload().get("uploadId").getAsString());
    assertEquals(completed.sizeBytes(), retry.getPayload().get("sizeBytes").getAsLong());
    assertEquals(completed.contentType(), retry.getPayload().get("contentType").getAsString());
    assertEquals(completed.sha256(), retry.getPayload().get("sha256").getAsString());

    AuctionClient otherSeller = newClient();
    authenticate(otherSeller, "seller-two");
    AuctionClient.MediaUploadException forbidden = assertThrows(
        AuctionClient.MediaUploadException.class,
        () -> otherSeller.completeMediaUpload(upload.uploadId()));
    assertEquals(AuctionMessage.ERR_FORBIDDEN, forbidden.getErrorCode());
  }

  @Test
  void malformedBase64IsRejectedWithoutClosingTheConnection() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    JsonObject payload = new JsonObject();
    payload.addProperty("uploadId", "123e4567-e89b-12d3-a456-426614174000");
    payload.addProperty("byteOffset", 0);
    payload.addProperty("dataBase64", "%%%");

    AuctionMessage response = seller.sendAndAwait(
        AuctionMessage.request(MessageType.APPEND_MEDIA_CHUNK, seller.nextRequestId(), payload),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.ERROR, response.getType());
    assertEquals(AuctionMessage.ERR_INVALID_REQUEST,
        response.getPayload().get("code").getAsString());
    assertTrue(seller.startMediaUpload(4).nextOffset() == 0);
  }

  @Test
  void publicAuctionGalleryCanBeDownloadedByUnauthenticatedClientInOrder() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    byte[] coverBytes = pngImage(48, 48);
    byte[] secondBytes = pngImage(256, 256);
    byte[] thirdBytes = pngImage(32, 24);
    AuctionClient.CompletedMedia cover = seller.uploadMedia(coverBytes);
    AuctionClient.CompletedMedia second = seller.uploadMedia(secondBytes);
    AuctionClient.CompletedMedia third = seller.uploadMedia(thirdBytes);
    long itemId = createItemWithGallery(
        sellerOneId, List.of(cover, second, third), cover.mediaId(), true);

    AuctionClient publicClient = newClient();
    List<AuctionClient.MediaMetadata> gallery =
        publicClient.getItemMediaGallery(itemId);

    assertEquals(3, gallery.size());
    assertEquals(List.of(cover.mediaId(), second.mediaId(), third.mediaId()),
        gallery.stream().map(AuctionClient.MediaMetadata::mediaId).toList());
    assertTrue(gallery.get(0).isCover());
    assertFalse(gallery.get(1).isCover());
    assertTrue(gallery.get(1).sizeBytes() > 24 * 1024);
    assertTrue(gallery.get(0).sha256().equals(cover.sha256()));

    AuctionClient.DownloadedMedia downloadedCover = publicClient.downloadMedia(gallery.get(0));
    AuctionClient.DownloadedMedia downloadedSecond = publicClient.downloadMedia(gallery.get(1));
    AuctionClient.DownloadedMedia downloadedThird = publicClient.downloadMedia(gallery.get(2));
    assertTrue(java.util.Arrays.equals(coverBytes, downloadedCover.bytes()));
    assertTrue(java.util.Arrays.equals(secondBytes, downloadedSecond.bytes()));
    assertTrue(java.util.Arrays.equals(thirdBytes, downloadedThird.bytes()));
    assertEquals(second.sha256(), downloadedSecond.metadata().sha256());
  }

  @Test
  void galleryAccessIsAuthorizedForTheRequestedItem() throws Exception {
    AuctionClient owner = newClient();
    AuctionClient otherSeller = newClient();
    AuctionClient publicClient = newClient();
    authenticate(owner, "seller-one");
    authenticate(otherSeller, "seller-two");

    AuctionClient.CompletedMedia shared = owner.uploadMedia(pngImage(48, 48));
    AuctionClient.CompletedMedia publicSecond = owner.uploadMedia(pngImage(49, 49));
    AuctionClient.CompletedMedia publicThird = owner.uploadMedia(pngImage(50, 50));
    AuctionClient.CompletedMedia privateSecond = owner.uploadMedia(pngImage(51, 51));
    AuctionClient.CompletedMedia privateThird = owner.uploadMedia(pngImage(52, 52));
    long publicItemId = createItemWithGallery(
        sellerTwoId, List.of(shared, publicSecond, publicThird), shared.mediaId(), true);
    long privateItemId = createItemWithGallery(
        sellerOneId, List.of(shared, privateSecond, privateThird), shared.mediaId(), false);

    List<AuctionClient.MediaMetadata> publicGallery =
        publicClient.getItemMediaGallery(publicItemId);
    assertEquals(3, publicGallery.size());
    AuctionClient.MediaMetadata sharedMetadata = publicGallery.get(0);
    assertTrue(java.util.Arrays.equals(
        owner.downloadMedia(metadata(shared)).bytes(),
        publicClient.downloadMedia(sharedMetadata).bytes()));

    AuctionClient.MediaUploadException publicPrivateGalleryFailure = assertThrows(
        AuctionClient.MediaUploadException.class,
        () -> publicClient.getItemMediaGallery(privateItemId));
    assertEquals(AuctionMessage.ERR_NOT_FOUND,
        publicPrivateGalleryFailure.getErrorCode());
    assertEquals(3, owner.getItemMediaGallery(privateItemId).size());
    AuctionClient.MediaUploadException otherSellerFailure = assertThrows(
        AuctionClient.MediaUploadException.class,
        () -> otherSeller.getItemMediaGallery(privateItemId));
    assertEquals(AuctionMessage.ERR_NOT_FOUND, otherSellerFailure.getErrorCode());
  }

  @Test
  void privateMediaIsReadableOnlyByOwnerAndPublicAccessRequiresPublicAttachment()
      throws Exception {
    AuctionClient owner = newClient();
    AuctionClient otherSeller = newClient();
    AuctionClient publicClient = newClient();
    authenticate(owner, "seller-one");
    authenticate(otherSeller, "seller-two");

    byte[] ownBytes = pngImage(80, 80);
    AuctionClient.CompletedMedia ownMedia = owner.uploadMedia(ownBytes);
    AuctionClient.MediaMetadata ownMetadata = metadata(ownMedia);
    assertTrue(java.util.Arrays.equals(ownBytes, owner.downloadMedia(ownMetadata).bytes()));
    assertEquals(AuctionMessage.ERR_NOT_FOUND,
        assertThrows(AuctionClient.MediaUploadException.class,
            () -> publicClient.downloadMediaChunk(ownMedia.mediaId(), 0)).getErrorCode());
    assertEquals(AuctionMessage.ERR_NOT_FOUND,
        assertThrows(AuctionClient.MediaUploadException.class,
            () -> otherSeller.downloadMediaChunk(ownMedia.mediaId(), 0)).getErrorCode());

    byte[] hiddenOneBytes = pngImage(30, 30);
    AuctionClient.CompletedMedia hiddenOne = owner.uploadMedia(hiddenOneBytes);
    AuctionClient.CompletedMedia hiddenTwo = owner.uploadMedia(pngImage(31, 31));
    AuctionClient.CompletedMedia hiddenThree = owner.uploadMedia(pngImage(32, 32));
    long hiddenItemId = createItemWithGallery(
        sellerOneId, List.of(hiddenOne, hiddenTwo, hiddenThree), hiddenTwo.mediaId(), false);
    AuctionClient.MediaUploadException privateGalleryFailure = assertThrows(
        AuctionClient.MediaUploadException.class,
        () -> publicClient.getItemMediaGallery(hiddenItemId));
    assertEquals(AuctionMessage.ERR_NOT_FOUND, privateGalleryFailure.getErrorCode());
    assertEquals(AuctionMessage.ERR_NOT_FOUND,
        assertThrows(AuctionClient.MediaUploadException.class,
            () -> publicClient.downloadMediaChunk(hiddenOne.mediaId(), 0)).getErrorCode());
    assertTrue(java.util.Arrays.equals(
        hiddenOneBytes, owner.downloadMedia(metadata(hiddenOne)).bytes()));

    AuctionClient.MediaUploadSession pending = owner.startMediaUpload(8);
    long publicItemId = createItemWithGallery(
        sellerOneId,
        List.of(hiddenOne, hiddenTwo, hiddenThree),
        hiddenTwo.mediaId(),
        true);
    attachPendingReference(publicItemId, pending.mediaId(), 3);
    List<AuctionClient.MediaMetadata> publicGallery =
        publicClient.getItemMediaGallery(publicItemId);
    assertEquals(3, publicGallery.size());
    assertFalse(publicGallery.stream()
        .anyMatch(entry -> entry.mediaId() == pending.mediaId()));
    assertEquals(AuctionMessage.ERR_NOT_FOUND,
        assertThrows(AuctionClient.MediaUploadException.class,
            () -> publicClient.downloadMediaChunk(pending.mediaId(), 0)).getErrorCode());
  }

  @Test
  void invalidDownloadOffsetsAreRejectedAndConnectionRemainsUsable() throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    AuctionClient.CompletedMedia completed = seller.uploadMedia(pngImage());
    AuctionClient guest = newClient();
    long publicItemId = createItemWithGallery(
        sellerOneId,
        List.of(completed,
            seller.uploadMedia(pngImage(33, 25)),
            seller.uploadMedia(pngImage(34, 26))),
        completed.mediaId(),
        true);
    assertEquals(3, guest.getItemMediaGallery(publicItemId).size());

    AuctionMessage negative = guest.sendAndAwait(
        AuctionMessage.downloadMediaChunk(guest.nextRequestId(), completed.mediaId(), -1),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.ERROR, negative.getType());
    assertEquals(AuctionMessage.ERR_INVALID_REQUEST,
        negative.getPayload().get("code").getAsString());
    AuctionMessage outside = guest.sendAndAwait(
        AuctionMessage.downloadMediaChunk(
            guest.nextRequestId(), completed.mediaId(), completed.sizeBytes()),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.ERROR, outside.getType());
    assertEquals(AuctionMessage.ERR_INVALID_REQUEST,
        outside.getPayload().get("code").getAsString());
    assertEquals(3, guest.getItemMediaGallery(publicItemId).size());
  }

  @Test
  void authenticatedSellerGetsOnlySessionOwnedInventoryWithCorrelatedResponse()
      throws Exception {
    long ownItemWithoutAuction = createInventoryItem(sellerOneId, "Seller one no auction", true);
    long ownItemWithHistory = createInventoryItem(sellerOneId, "Seller one history", false);
    long otherSellerItem = createInventoryItem(sellerTwoId, "Seller two item", true);
    createInventoryAuction(ownItemWithHistory, sellerOneId, "FINISHED");
    createInventoryAuction(ownItemWithHistory, sellerOneId, "CANCELED");
    createInventoryAuction(ownItemWithHistory, sellerTwoId, "CANCELED");
    createInventoryAuction(otherSellerItem, sellerOneId, "FINISHED");

    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    JsonObject spoofedPayload = new JsonObject();
    spoofedPayload.addProperty("userId", sellerTwoId);
    spoofedPayload.addProperty("sellerId", sellerTwoId);
    String requestId = seller.nextRequestId();
    AuctionMessage response = seller.sendAndAwait(
        AuctionMessage.request(MessageType.LIST_MY_SELLING, requestId, spoofedPayload),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.MY_SELLING_LIST, response.getType());
    assertEquals(requestId, response.getRequestId());
    var items = response.getPayload().getAsJsonArray("items");
    assertEquals(2, items.size());
    assertEquals(ownItemWithoutAuction, items.get(0).getAsJsonObject()
        .get("itemId").getAsLong());
    assertTrue(items.get(0).getAsJsonObject().getAsJsonArray("auctions").isEmpty());
    JsonObject withHistory = items.get(1).getAsJsonObject();
    assertEquals(ownItemWithHistory, withHistory.get("itemId").getAsLong());
    assertFalse(withHistory.get("isActive").getAsBoolean());
    var auctions = withHistory.getAsJsonArray("auctions");
    assertEquals(2, auctions.size());
    assertEquals("FINISHED", auctions.get(0).getAsJsonObject()
        .get("status").getAsString());
    assertEquals("CANCELED", auctions.get(1).getAsJsonObject()
        .get("status").getAsString());
    assertFalse(withHistory.has("imagePath"));
    assertFalse(withHistory.has("ownerId"));

    List<AuctionClient.MySellingItem> clientInventory = seller.listMySelling();
    assertEquals(2, clientInventory.size());
    assertEquals(ownItemWithoutAuction, clientInventory.get(0).itemId());
    assertEquals(2, clientInventory.get(1).auctions().size());
  }

  @Test
  void mySellingRequiresSellerAuthenticationSerializesEmptyResultAndKeepsConnectionUsable()
      throws Exception {
    AuctionClient client = newClient();
    String unauthenticatedRequestId = client.nextRequestId();
    AuctionMessage unauthenticated = client.sendAndAwait(
        AuctionMessage.listMySelling(unauthenticatedRequestId), 5, TimeUnit.SECONDS);
    assertEquals(MessageType.ERROR, unauthenticated.getType());
    assertEquals(unauthenticatedRequestId, unauthenticated.getRequestId());
    assertEquals(AuctionMessage.ERR_UNAUTHENTICATED,
        unauthenticated.getPayload().get("code").getAsString());

    authenticate(client, "seller-two");
    String emptyRequestId = client.nextRequestId();
    AuctionMessage empty = client.sendAndAwait(
        AuctionMessage.listMySelling(emptyRequestId), 5, TimeUnit.SECONDS);
    assertEquals(MessageType.MY_SELLING_LIST, empty.getType());
    assertEquals(emptyRequestId, empty.getRequestId());
    assertTrue(empty.getPayload().getAsJsonArray("items").isEmpty());
  }

  @Test
  void bidderIsForbiddenFromMySellingAndConnectionRemainsUsable() throws Exception {
    AuctionClient bidder = newClient();
    authenticate(bidder, "bidder");

    AuctionMessage forbidden = bidder.sendAndAwait(
        AuctionMessage.listMySelling(bidder.nextRequestId()), 5, TimeUnit.SECONDS);
    assertEquals(MessageType.ERROR, forbidden.getType());
    assertEquals(AuctionMessage.ERR_FORBIDDEN,
        forbidden.getPayload().get("code").getAsString());

    AuctionMessage publicList = bidder.sendAndAwait(
        AuctionMessage.listAuctions(bidder.nextRequestId()), 5, TimeUnit.SECONDS);
    assertEquals(MessageType.AUCTION_LIST, publicList.getType());
  }

  @Test
  void authenticatedClientsManageIndependentFavoriteListsAndCannotSpoofIdentity()
      throws Exception {
    long itemId = createFavoriteItem(
        sellerOneId, "Favorite item", "No legacy path should be serialized", false);
    AuctionClient clientA = newClient();
    AuctionClient clientB = newClient();
    authenticate(clientA, "seller-one");
    authenticate(clientB, "seller-two");

    assertTrue(clientA.addFavorite(itemId));
    assertFalse(clientA.addFavorite(itemId));
    assertTrue(clientB.listMyFavorites().isEmpty());

    JsonObject spoofedPayload = new JsonObject();
    spoofedPayload.addProperty("itemId", itemId);
    spoofedPayload.addProperty("userId", sellerOneId);
    spoofedPayload.addProperty("ownerId", sellerOneId);
    String requestId = clientB.nextRequestId();
    AuctionMessage added = clientB.sendAndAwait(
        AuctionMessage.request(MessageType.ADD_FAVORITE, requestId, spoofedPayload),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.FAVORITE_ADDED, added.getType());
    assertEquals(requestId, added.getRequestId());
    assertTrue(added.getPayload().get("added").getAsBoolean());

    List<AuctionClient.MyFavoriteItem> aFavorites = clientA.listMyFavorites();
    List<AuctionClient.MyFavoriteItem> bFavorites = clientB.listMyFavorites();
    assertEquals(List.of(itemId), aFavorites.stream()
        .map(AuctionClient.MyFavoriteItem::itemId).toList());
    assertEquals(List.of(itemId), bFavorites.stream()
        .map(AuctionClient.MyFavoriteItem::itemId).toList());
    assertFalse(aFavorites.getFirst().isActive());
    assertFalse(aFavorites.getFirst().createdAtUtc().isBlank());
    assertFalse(aFavorites.getFirst().favoritedAtUtc().isBlank());

    AuctionMessage rawList = clientB.sendAndAwait(
        AuctionMessage.listMyFavorites(clientB.nextRequestId()), 5, TimeUnit.SECONDS);
    JsonObject itemJson = rawList.getPayload().getAsJsonArray("items")
        .get(0).getAsJsonObject();
    assertFalse(itemJson.has("imagePath"));
    assertFalse(itemJson.has("ownerId"));

    assertTrue(clientA.removeFavorite(itemId));
    assertFalse(clientA.removeFavorite(itemId));
    assertTrue(clientA.listMyFavorites().isEmpty());
    assertEquals(1, clientB.listMyFavorites().size());
  }

  @Test
  void favoriteErrorsAreCorrelatedAndDoNotCloseTheConnection() throws Exception {
    AuctionClient client = newClient();
    String unauthenticatedRequestId = client.nextRequestId();
    AuctionMessage unauthenticated = client.sendAndAwait(
        AuctionMessage.listMyFavorites(unauthenticatedRequestId), 5, TimeUnit.SECONDS);
    assertEquals(MessageType.ERROR, unauthenticated.getType());
    assertEquals(unauthenticatedRequestId, unauthenticated.getRequestId());
    assertEquals(AuctionMessage.ERR_UNAUTHENTICATED,
        unauthenticated.getPayload().get("code").getAsString());

    authenticate(client, "bidder");
    String missingItemRequestId = client.nextRequestId();
    AuctionMessage missingItem = client.sendAndAwait(
        AuctionMessage.addFavorite(missingItemRequestId, 999_999), 5, TimeUnit.SECONDS);
    assertEquals(MessageType.ERROR, missingItem.getType());
    assertEquals(missingItemRequestId, missingItem.getRequestId());
    assertEquals(AuctionMessage.ERR_NOT_FOUND,
        missingItem.getPayload().get("code").getAsString());
    assertTrue(client.listMyFavorites().isEmpty());
  }

  @Test
  void adminFavoriteAccessIsLimitedToTheAdminSessionIdentity() throws Exception {
    seedUser(
        new UserDAO(provider),
        "admin",
        "admin@example.test",
        "0901000004",
        Set.of(Role.ADMIN));
    long sellerItemId =
        createFavoriteItem(sellerOneId, "Seller item", "Admin may save this", true);
    AuctionClient admin = newClient();
    authenticate(admin, "admin");

    assertTrue(admin.listMyFavorites().isEmpty());
    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", sellerItemId);
    payload.addProperty("userId", sellerOneId);
    AuctionMessage added = admin.sendAndAwait(
        AuctionMessage.request(MessageType.ADD_FAVORITE, admin.nextRequestId(), payload),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.FAVORITE_ADDED, added.getType());
    assertTrue(added.getPayload().get("added").getAsBoolean());
    assertEquals(List.of(sellerItemId), admin.listMyFavorites().stream()
        .map(AuctionClient.MyFavoriteItem::itemId).toList());
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    assertTrue(seller.listMyFavorites().isEmpty());
  }

  @Test
  void oversizedUtf8FavoriteListReturnsErrorAndConnectionRemainsUsable() throws Exception {
    AuctionClient client = newClient();
    authenticate(client, "seller-one");
    long oversizedItem = createFavoriteItem(
        sellerOneId, "Large favorite", "ậ".repeat(24_000), true);
    long smallItem = createFavoriteItem(sellerOneId, "Small favorite", "Small", true);
    assertTrue(client.addFavorite(oversizedItem));

    AuctionClient.FavoriteException oversized = assertThrows(
        AuctionClient.FavoriteException.class, client::listMyFavorites);
    assertEquals(AuctionMessage.ERR_CONFLICT, oversized.getErrorCode());

    assertTrue(client.addFavorite(smallItem));
    assertTrue(client.removeFavorite(oversizedItem));
    assertTrue(client.removeFavorite(smallItem));
  }

  @Test
  void authenticatedClientsReceiveOnlyTheirFinishedWinningLotsAndCannotSpoofIdentity()
      throws Exception {
    insertWonLotAuction(90_001, 80_001, sellerOneId, "Finished winner", "FINISHED");
    insertWonLotBid(90_001, 90_001, bidderId, 2_000, "2026-01-02T10:00:00Z");
    insertWonLotBid(90_002, 90_001, sellerTwoId, 1_000, "2026-01-02T10:00:01Z");
    insertWonLotAuction(90_002, 80_002, sellerOneId, "Other winner", "FINISHED");
    insertWonLotBid(90_003, 90_002, sellerTwoId, 3_000, "2026-01-02T10:00:00Z");
    insertWonLotBid(90_004, 90_002, bidderId, 2_000, "2026-01-02T10:00:01Z");
    insertWonLotAuction(90_003, 80_003, sellerOneId, "Current leader", "RUNNING");
    insertWonLotBid(90_005, 90_003, bidderId, 4_000, "2026-01-02T10:00:00Z");

    assertEquals(
        bidderId,
        auctionService.getHighestBid(auctionService.findAuction(90_001L)).getBidderId());

    AuctionClient clientA = newClient();
    AuctionClient clientB = newClient();
    authenticate(clientA, "bidder");
    authenticate(clientB, "seller-two");

    JsonObject spoofedPayload = new JsonObject();
    spoofedPayload.addProperty("userId", sellerTwoId);
    spoofedPayload.addProperty("bidderId", sellerTwoId);
    String requestId = clientA.nextRequestId();
    AuctionMessage response = clientA.sendAndAwait(
        AuctionMessage.request(MessageType.LIST_MY_WON_LOTS, requestId, spoofedPayload),
        5,
        TimeUnit.SECONDS);

    assertEquals(MessageType.MY_WON_LOTS_LIST, response.getType());
    assertEquals(requestId, response.getRequestId());
    JsonObject lot = response.getPayload().getAsJsonArray("items").get(0).getAsJsonObject();
    assertEquals(90_001L, lot.get("auctionId").getAsLong());
    assertEquals(80_001L, lot.get("itemId").getAsLong());
    assertEquals("FINISHED", lot.get("status").getAsString());
    assertEquals(2_000L, lot.get("winningAmountVnd").getAsLong());
    assertEquals("Finished winner", lot.get("itemName").getAsString());
    assertFalse(lot.has("bidderId"));
    assertFalse(lot.has("imagePath"));
    assertEquals(List.of(90_002L), clientB.listMyWonLots().stream()
        .map(AuctionClient.MyWonLot::auctionId).toList());
    assertEquals(List.of(90_001L), clientA.listMyWonLots().stream()
        .map(AuctionClient.MyWonLot::auctionId).toList());
  }

  @Test
  void unauthenticatedAndEmptyWonLotsRequestsAreCorrelatedAndKeepConnectionUsable()
      throws Exception {
    AuctionClient client = newClient();
    String requestId = client.nextRequestId();
    AuctionMessage unauthenticated = client.sendAndAwait(
        AuctionMessage.listMyWonLots(requestId), 5, TimeUnit.SECONDS);
    assertEquals(MessageType.ERROR, unauthenticated.getType());
    assertEquals(requestId, unauthenticated.getRequestId());
    assertEquals(AuctionMessage.ERR_UNAUTHENTICATED,
        unauthenticated.getPayload().get("code").getAsString());

    authenticate(client, "seller-one");
    assertTrue(client.listMyWonLots().isEmpty());
  }

  @Test
  void oversizedWonLotsResponseFailsSafelyAndPreservesConnection() throws Exception {
    insertWonLotAuction(
        90_011, 80_011, sellerOneId, "Large item", "FINISHED", "ậ".repeat(24_000));
    insertWonLotBid(90_011, 90_011, bidderId, 2_000, "2026-01-02T10:00:00Z");
    AuctionClient client = newClient();
    authenticate(client, "bidder");

    AuctionClient.WonLotsException oversized = assertThrows(
        AuctionClient.WonLotsException.class, client::listMyWonLots);
    assertEquals(AuctionMessage.ERR_CONFLICT, oversized.getErrorCode());

    AuctionMessage profile = client.sendAndAwait(
        AuctionMessage.request(
            MessageType.GET_CURRENT_USER_PROFILE, client.nextRequestId(), new JsonObject()),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.USER_PROFILE, profile.getType());
  }

  @Test
  void clientDetectsCorruptedDownloadAndSerializedChunksStayWithinProtocolLimit()
      throws Exception {
    AuctionClient seller = newClient();
    authenticate(seller, "seller-one");
    byte[] original = pngImage(256, 256);
    AuctionClient.CompletedMedia completed = seller.uploadMedia(original);
    long itemId = createItemWithGallery(
        sellerOneId,
        List.of(completed, seller.uploadMedia(pngImage(40, 40)),
            seller.uploadMedia(pngImage(41, 41))),
        completed.mediaId(),
        true);
    AuctionClient guest = newClient();
    AuctionClient.MediaMetadata metadata = guest.getItemMediaGallery(itemId).get(0);

    MediaDAO.MediaRecord stored = mediaDao.findById(completed.mediaId()).orElseThrow();
    Path finalObject = storageRoot.resolve("objects").resolve(stored.storageKey() + ".media");
    byte[] corrupted = Files.readAllBytes(finalObject);
    corrupted[corrupted.length - 1] ^= 0x01;
    Files.write(finalObject, corrupted);
    assertThrows(IOException.class, () -> guest.downloadMedia(metadata));

    AuctionMessage chunkResponse = AuctionMessage.mediaChunkDownloaded(
        "response-size-test", completed.mediaId(), 0, 24 * 1024, new byte[24 * 1024]);
    String serialized = new MessageCodec().encode(chunkResponse);
    assertTrue(serialized.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
        < MessageCodec.MAX_MESSAGE_BYTES);
  }

  private long createItemWithGallery(
      long ownerId,
      List<AuctionClient.CompletedMedia> media,
      long coverMediaId,
      boolean publicAuction) throws Exception {
    try (Connection connection = provider.getConnection()) {
      connection.setAutoCommit(false);
      long itemId;
      try (PreparedStatement insert = connection.prepareStatement(
          "INSERT INTO ITEMS (owner_id, name, description, location, category, "
              + "created_at_utc, is_active) VALUES (?, ?, ?, ?, ?, ?, 1)")) {
        insert.setLong(1, ownerId);
        insert.setString(2, "Media gallery test item");
        insert.setString(3, "Isolated network fixture");
        insert.setString(4, "Test location");
        insert.setString(5, "ART");
        insert.setString(6, Instant.now().toString());
        insert.executeUpdate();
      }
      try (Statement statement = connection.createStatement();
           var id = statement.executeQuery("SELECT last_insert_rowid()")) {
        assertTrue(id.next());
        itemId = id.getLong(1);
      }
      if (publicAuction) {
        Instant now = Instant.now();
        try (PreparedStatement insert = connection.prepareStatement(
            "INSERT INTO AUCTIONS (item_id, seller_id, starting_price_vnd, "
                + "start_time_utc, end_time_utc, status) VALUES (?, ?, ?, ?, ?, 'OPEN')")) {
          insert.setLong(1, itemId);
          insert.setLong(2, ownerId);
          insert.setLong(3, 100);
          insert.setString(4, now.minusSeconds(60).toString());
          insert.setString(5, now.plusSeconds(86400).toString());
          insert.executeUpdate();
        }
      }
      itemMediaDao.insertOrderedGallery(
          connection,
          itemId,
          media.stream().map(AuctionClient.CompletedMedia::mediaId).toList(),
          coverMediaId);
      connection.commit();
      return itemId;
    }
  }

  private long[] awaitListingResult(long userId, String submissionId) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (System.nanoTime() < deadline) {
      try (Connection connection = provider.getConnection();
           PreparedStatement statement = connection.prepareStatement(
               "SELECT item_id, auction_id FROM LISTING_SUBMISSIONS "
                   + "WHERE user_id = ? AND submission_id = ?")) {
        statement.setLong(1, userId);
        statement.setString(2, submissionId);
        try (var rows = statement.executeQuery()) {
          if (rows.next() && rows.getObject("item_id") != null) {
            return new long[] {rows.getLong("item_id"), rows.getLong("auction_id")};
          }
        }
      }
      Thread.sleep(25);
    }
    throw new AssertionError("Listing submission did not commit before timeout.");
  }

  private int countRows(String table) throws Exception {
    try (Connection connection = provider.getConnection();
         Statement statement = connection.createStatement();
         var rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
      assertTrue(rows.next());
      return rows.getInt(1);
    }
  }

  private void attachPendingReference(long itemId, long mediaId, int position)
      throws Exception {
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO ITEM_MEDIA (item_id, media_id, position, is_cover) "
                 + "VALUES (?, ?, ?, 0)")) {
      statement.setLong(1, itemId);
      statement.setLong(2, mediaId);
      statement.setInt(3, position);
      statement.executeUpdate();
    }
  }

  private long createInventoryItem(long ownerId, String name, boolean active) throws Exception {
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO ITEMS (owner_id, name, description, location, category, "
                 + "created_at_utc, is_active) VALUES (?, ?, ?, ?, 'ART', ?, ?)")) {
      statement.setLong(1, ownerId);
      statement.setString(2, name);
      statement.setString(3, "Seller inventory fixture");
      statement.setString(4, "Hanoi");
      statement.setString(5, Instant.now().toString());
      statement.setInt(6, active ? 1 : 0);
      statement.executeUpdate();
      try (Statement query = connection.createStatement();
           var id = query.executeQuery("SELECT last_insert_rowid()")) {
        assertTrue(id.next());
        return id.getLong(1);
      }
    }
  }

  private long createFavoriteItem(
      long ownerId, String name, String description, boolean active) throws Exception {
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO ITEMS (owner_id, name, description, location, category, "
                 + "created_at_utc, is_active) VALUES (?, ?, ?, 'Hanoi', 'ART', ?, ?)")) {
      statement.setLong(1, ownerId);
      statement.setString(2, name);
      statement.setString(3, description);
      statement.setString(4, Instant.now().toString());
      statement.setInt(5, active ? 1 : 0);
      statement.executeUpdate();
      try (Statement query = connection.createStatement();
           var id = query.executeQuery("SELECT last_insert_rowid()")) {
        assertTrue(id.next());
        return id.getLong(1);
      }
    }
  }

  private void insertWonLotAuction(
      long auctionId, long itemId, long sellerId, String name, String status)
      throws Exception {
    insertWonLotAuction(auctionId, itemId, sellerId, name, status, "Won-lot fixture");
  }

  private void insertWonLotAuction(
      long auctionId,
      long itemId,
      long sellerId,
      String name,
      String status,
      String description) throws Exception {
    try (Connection connection = provider.getConnection();
         PreparedStatement item = connection.prepareStatement(
             "INSERT INTO ITEMS (item_id, owner_id, name, description, location, "
                 + "category, created_at_utc, is_active) "
                 + "VALUES (?, ?, ?, ?, 'Hanoi', 'ART', ?, 1)")) {
      item.setLong(1, itemId);
      item.setLong(2, sellerId);
      item.setString(3, name);
      item.setString(4, description);
      item.setString(5, Instant.parse("2026-01-01T00:00:00Z").toString());
      item.executeUpdate();
    }
    try (Connection connection = provider.getConnection();
         PreparedStatement auction = connection.prepareStatement(
             "INSERT INTO AUCTIONS (auction_id, item_id, seller_id, starting_price_vnd, "
                 + "start_time_utc, end_time_utc, status) VALUES (?, ?, ?, 100, ?, ?, ?)")) {
      auction.setLong(1, auctionId);
      auction.setLong(2, itemId);
      auction.setLong(3, sellerId);
      auction.setString(4, "2026-01-01T00:00:00Z");
      auction.setString(5, "2026-01-02T00:00:00Z");
      auction.setString(6, status);
      auction.executeUpdate();
    }
  }

  private void insertWonLotBid(
      long bidId, long auctionId, long bidderId, long amount, String bidTimeUtc)
      throws Exception {
    try (Connection connection = provider.getConnection();
         PreparedStatement bid = connection.prepareStatement(
             "INSERT INTO BIDS (bid_id, auction_id, bidder_id, amount_vnd, bid_time_utc) "
                 + "VALUES (?, ?, ?, ?, ?)")) {
      bid.setLong(1, bidId);
      bid.setLong(2, auctionId);
      bid.setLong(3, bidderId);
      bid.setLong(4, amount);
      bid.setString(5, bidTimeUtc);
      bid.executeUpdate();
    }
  }

  private void createInventoryAuction(long itemId, long sellerId, String status)
      throws Exception {
    Instant start = Instant.parse("2026-01-02T00:00:00Z");
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "INSERT INTO AUCTIONS (item_id, seller_id, starting_price_vnd, "
                 + "start_time_utc, end_time_utc, status) VALUES (?, ?, 100, ?, ?, ?)")) {
      statement.setLong(1, itemId);
      statement.setLong(2, sellerId);
      statement.setString(3, start.toString());
      statement.setString(4, start.plusSeconds(3_600).toString());
      statement.setString(5, status);
      statement.executeUpdate();
    }
  }

  private static AuctionClient.MediaMetadata metadata(AuctionClient.CompletedMedia media) {
    return new AuctionClient.MediaMetadata(
        media.mediaId(), 0, false, media.contentType(), media.sizeBytes(), media.sha256());
  }

  private List<File> writePngFiles(String prefix, int count) throws Exception {
    Path directory = temporaryDirectory.resolve(prefix);
    Files.createDirectories(directory);
    List<File> files = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      Path file = directory.resolve("photo-" + index + ".png");
      Files.write(file, pngImage(32 + index, 24 + index));
      files.add(file.toFile());
    }
    return List.copyOf(files);
  }

  private void assertPendingListingRows(
      SocketAuctionService.PendingListing pendingListing, long itemId) throws Exception {
    assertEquals(1, countRows("ITEMS"));
    assertEquals(1, countRows("AUCTIONS"));
    assertEquals(1, countRows("LISTING_SUBMISSIONS"));
    assertEquals(3, countRows("ITEM_MEDIA"));
    assertEquals(3, countRows("MEDIA"));
    try (Connection connection = provider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "SELECT media_id, position, is_cover FROM ITEM_MEDIA "
                 + "WHERE item_id = ? ORDER BY position")) {
      statement.setLong(1, itemId);
      try (var rows = statement.executeQuery()) {
        for (int position = 0; position < pendingListing.mediaIds().size(); position++) {
          assertTrue(rows.next());
          assertEquals(pendingListing.mediaIds().get(position), rows.getLong("media_id"));
          assertEquals(position, rows.getInt("position"));
          assertEquals(pendingListing.coverMediaId() == pendingListing.mediaIds().get(position)
              ? 1 : 0, rows.getInt("is_cover"));
        }
        assertFalse(rows.next());
      }
    }
  }

  private static final class ObservingListingClient extends AuctionClient {
    private final AuctionClient delegate;
    private int uploadCalls;
    private int createListingCalls;
    private boolean dropNextListingResponse;

    private ObservingListingClient(AuctionClient delegate) {
      this.delegate = delegate;
    }

    @Override
    public AuctionClient.CompletedMedia uploadMedia(byte[] imageBytes)
        throws IOException, InterruptedException, TimeoutException {
      uploadCalls++;
      return delegate.uploadMedia(imageBytes);
    }

    @Override
    public AuctionServiceGateway.ListingSnapshot createListing(
        String submissionId,
        String name,
        String description,
        String category,
        String location,
        List<Long> mediaIds,
        long coverMediaId,
        long startingPrice,
        Instant startTimeUtc,
        Instant endTimeUtc,
        Long sessionId,
        ItemDetails details,
        ListingContact contact)
        throws IOException, InterruptedException, TimeoutException {
      createListingCalls++;
      AuctionServiceGateway.ListingSnapshot snapshot = delegate.createListing(
          submissionId,
          name,
          description,
          category,
          location,
          mediaIds,
          coverMediaId,
          startingPrice,
          startTimeUtc,
          endTimeUtc,
          sessionId,
          details,
          contact);
      if (dropNextListingResponse) {
        dropNextListingResponse = false;
        throw new IOException("Simulated lost listing response.");
      }
      return snapshot;
    }
  }

  private AuctionClient newClient() throws IOException {
    AuctionClient client = new AuctionClient();
    clients.add(client);
    client.connect("127.0.0.1", server.getLocalPort(), null);
    return client;
  }

  private void authenticate(AuctionClient client, String username) throws Exception {
    AuctionMessage response = client.sendAndAwait(
        AuctionMessage.authenticate(client.nextRequestId(), username, PASSWORD),
        5,
        TimeUnit.SECONDS);
    assertEquals(MessageType.AUTH_RESULT, response.getType());
    assertTrue(response.getPayload().get("authenticated").getAsBoolean());
  }

  private static long seedUser(UserDAO userDao, String username, String email, String phone)
      throws Exception {
    return seedUser(userDao, username, email, phone, Set.of(Role.SELLER));
  }

  private static long seedUser(
      UserDAO userDao, String username, String email, String phone, Set<Role> roles)
      throws Exception {
    User user = new User(
        username,
        email,
        phone,
        PasswordHasher.hash(PASSWORD),
        username,
        Instant.now(),
        true,
        roles);
    return userDao.createUser(user);
  }

  private static byte[] pngImage() throws Exception {
    return pngImage(32, 24);
  }

  private static byte[] pngImage(int width, int height) throws Exception {
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Random random = new Random(42);
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        image.setRGB(x, y, random.nextInt(0x1000000));
      }
    }
    try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      assertTrue(ImageIO.write(image, "png", output));
      return output.toByteArray();
    }
  }
}
