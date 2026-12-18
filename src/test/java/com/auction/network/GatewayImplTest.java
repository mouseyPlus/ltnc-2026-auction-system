package com.auction.network;

import com.auction.service.AuctionService;
import com.auction.service.AuthenticationService;
import com.auction.database.SessionDAO;
import java.time.Instant;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the public operations exposed by AuctionServiceGatewayImpl.
 *
 * <p>The tests use JDK dynamic proxies so that no additional mocking dependency is required.
 * They focus on input validation, missing dependencies, empty service responses, and event
 * listener registration. Service-specific success and exception-mapping branches should be
 * expanded with fixtures as the corresponding service contracts are stabilized.</p>
 */
class GatewayImplTest {

  private AuctionService auctionService;

  @BeforeEach
  void setUp() {
    auctionService = serviceProxy((proxy, method, args) -> {
      if (method.getName().equals("registerBidCommitListener")) {
        return true;
      }
      return defaultValue(method.getReturnType());
    });
  }

  @Test
  void constructorRejectsNullAuctionService() {
    assertThrows(
        NullPointerException.class,
        () -> new AuctionServiceGatewayImpl(null, null, null));
  }

  @Test
  void registerRequiresAuthenticationService() {
    assertError(
        () -> gateway(null).register("seller", "0900000000", "seller@example.com", "Password1"),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void authenticateRequiresAuthenticationService() {
    assertError(
        () -> gateway(null).authenticate("seller", "Password1"),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void createItemRejectsInvalidOwnerId() {
    assertError(
        () -> gateway(null).createItem(0, "Camera", "Description", "ELECTRONICS", null, null),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void createItemWithContactRejectsBlankName() {
    assertError(
        () -> gateway(null).createItem(
            10, " ", "Description", "ELECTRONICS", null, null,
            "Seller", "seller@example.com", "0900000000"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void updateItemRejectsInvalidOwnerOrItemId() {
    assertError(
        () -> gateway(null).updateItem(
            0, 10, "Camera", "Description", "ELECTRONICS", null, null,
            "Seller", "seller@example.com", "0900000000"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void updateItemRejectsMissingOwnerContact() {
    assertError(
        () -> gateway(null).updateItem(
            10, 20, "Camera", "Description", "ELECTRONICS", null, null,
            null, "seller@example.com", "0900000000"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void deleteItemRejectsInvalidIdentity() {
    assertError(
        () -> gateway(null).deleteItem(10, 0),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void createAuctionRejectsInvalidSellerAndItemIds() {
    assertError(
        () -> gateway(null).createAuction(
            0, 20, null, 100, "2026-12-20T10:00:00Z", "2026-12-20T11:00:00Z"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void createAuctionRejectsInvalidSessionId() {
    assertError(
        () -> gateway(null).createAuction(
            10, 20, 0L, 100, "2026-12-20T10:00:00Z", "2026-12-20T11:00:00Z"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void createAuctionRejectsNegativeStartingPrice() {
    assertError(
        () -> gateway(null).createAuction(
            10, 20, null, -1, "2026-12-20T10:00:00Z", "2026-12-20T11:00:00Z"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void createAuctionRejectsInvalidTimestamp() {
    assertError(
        () -> gateway(null).createAuction(
            10, 20, null, 100, "not-a-date", "2026-12-20T11:00:00Z"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void createAuctionRequiresEndAfterStart() {
    assertError(
        () -> gateway(null).createAuction(
            10, 20, null, 100, "2026-12-20T11:00:00Z", "2026-12-20T10:00:00Z"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void createListingRejectsInvalidSellerId() {
    assertError(
        () -> gateway(null).createListing(
            0, "submission-1", "Camera", "Description", "ELECTRONICS", null,
            List.of(1L, 2L, 3L), 1L, 100,
            "2026-12-20T10:00:00Z", "2026-12-20T11:00:00Z", null),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void createListingWithDetailsAlsoRejectsInvalidSellerId() {
    assertError(
        () -> gateway(null).createListing(
            0, "submission-1", "Camera", "Description", "ELECTRONICS", null,
            List.of(1L, 2L, 3L), 1L, 100,
            "2026-12-20T10:00:00Z", "2026-12-20T11:00:00Z", null, null, null),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void getAuctionRejectsNonPositiveId() {
    assertError(() -> gateway(null).getAuction(0), AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void listAuctionsReturnsEmptyListWhenServiceReturnsNull() throws Exception {
    AuctionService nullListService = serviceProxy((proxy, method, args) -> {
      if (method.getName().equals("registerBidCommitListener")) {
        return true;
      }
      if (method.getName().equals("getAllAuctions")) {
        return null;
      }
      return defaultValue(method.getReturnType());
    });

    assertTrue(new AuctionServiceGatewayImpl(nullListService, null, null).listAuctions().isEmpty());
  }

  @Test
  void listMySellingRejectsNonPositiveOwnerId() {
    assertError(() -> gateway(null).listMySelling(0), AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void addFavoriteRejectsInvalidUserId() {
    assertError(() -> gateway(null).addFavorite(0, 10), AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void addFavoriteRejectsInvalidItemId() {
    assertError(() -> gateway(null).addFavorite(10, 0), AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void removeFavoriteRejectsInvalidIdentity() {
    assertError(() -> gateway(null).removeFavorite(10, 0), AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void listMyFavoritesRejectsNonPositiveUserId() {
    assertError(() -> gateway(null).listMyFavorites(0), AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void listMyWonLotsRejectsNonPositiveUserId() {
    assertError(() -> gateway(null).listMyWonLots(0), AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void listAuctionSessionsReturnsEmptyListWhenServiceReturnsNull() throws Exception {
    AuctionService nullSessionsService = serviceProxy((proxy, method, args) -> {
      if (method.getName().equals("registerBidCommitListener")) {
        return true;
      }
      if (method.getName().equals("getAllSessions")) {
        return null;
      }
      return defaultValue(method.getReturnType());
    });

    assertTrue(
        new AuctionServiceGatewayImpl(nullSessionsService, null, null)
            .listAuctionSessions().isEmpty());
  }

  @Test
  void getCurrentUserProfileRejectsInvalidUserIdBeforeCheckingAuthService() {
    assertError(
        () -> gateway(null).getCurrentUserProfile(0),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void getCurrentUserProfileRequiresAuthenticationService() {
    assertError(
        () -> gateway(null).getCurrentUserProfile(10),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void updateCurrentUserProfileRejectsInvalidUserId() {
    assertError(
        () -> gateway(null).updateCurrentUserProfile(0, "New name"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void updateCurrentUserProfileRequiresAuthenticationService() {
    assertError(
        () -> gateway(null).updateCurrentUserProfile(10, "New name"),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void updateCurrentUserProfileWithContactRejectsInvalidUserId() {
    assertError(
        () -> gateway(null).updateCurrentUserProfile(
            0, "New name", "new@example.com", "0900000000", null),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void updateCurrentUserProfileWithContactRequiresAuthenticationService() {
    assertError(
        () -> gateway(null).updateCurrentUserProfile(
            10, "New name", "new@example.com", "0900000000", null),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void changeUsernameRejectsInvalidUserId() {
    assertError(
        () -> gateway(null).changeUsername(0, "new-name"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void changeUsernameRequiresAuthenticationService() {
    assertError(
        () -> gateway(null).changeUsername(10, "new-name"),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void changePasswordRejectsInvalidUserId() {
    assertError(
        () -> gateway(null).changePassword(0, "old", "new"),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void changePasswordRequiresAuthenticationService() {
    assertError(
        () -> gateway(null).changePassword(10, "old", "new"),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void updateCurrentUserAvatarRejectsInvalidIdentity() {
    assertError(
        () -> gateway(null).updateCurrentUserAvatar(10, 0),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void updateCurrentUserAvatarRequiresAuthenticationService() {
    assertError(
        () -> gateway(null).updateCurrentUserAvatar(10, 20),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void updateCurrentUserAvatarRequiresMediaStorageService() {
    assertError(
        () -> new AuctionServiceGatewayImpl(auctionService, authProxy(), null)
            .updateCurrentUserAvatar(10, 20),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void startMediaUploadRequiresMediaStorageService() {
    assertError(
        () -> gateway(null).startMediaUpload(10, 100),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void appendMediaChunkRequiresMediaStorageService() {
    assertError(
        () -> gateway(null).appendMediaChunk(10, "upload-1", 0, new byte[] {1}),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void completeMediaUploadRequiresMediaStorageService() {
    assertError(
        () -> gateway(null).completeMediaUpload(10, "upload-1"),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void getItemMediaGalleryRequiresMediaStorageService() {
    assertError(
        () -> gateway(null).getItemMediaGallery(10, 10L, "SELLER"),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void downloadMediaChunkRequiresMediaStorageService() {
    assertError(
        () -> gateway(null).downloadMediaChunk(10, 0, 10L, "SELLER"),
        AuctionMessage.ERR_INTERNAL_ERROR);
  }

  @Test
  void placeBidRejectsInvalidAuctionId() {
    assertError(
        () -> gateway(null).placeBid(0, 10, 100),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void placeBidRejectsInvalidBidderId() {
    assertError(
        () -> gateway(null).placeBid(10, 0, 100),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void placeBidRejectsNegativeAmount() {
    assertError(
        () -> gateway(null).placeBid(10, 20, -1),
        AuctionMessage.ERR_INVALID_REQUEST);
  }

  @Test
  void eventListenersCanBeAddedAndRemoved() {
    AuctionServiceGatewayImpl gateway = gateway(null);
    AuctionServiceGateway.AuctionEventListener listener =
        new AuctionServiceGateway.AuctionEventListener() {
          @Override
          public void onBidUpdate(AuctionServiceGateway.BidUpdateEvent event) {}

          @Override
          public void onAuctionStarted(AuctionServiceGateway.AuctionStartedEvent event) {}

          @Override
          public void onAuctionClosed(AuctionServiceGateway.AuctionClosedEvent event) {}
        };

    gateway.addEventListener(10, listener);
    gateway.removeEventListener(10, listener);
    assertNotNull(gateway);
  }

  @Test
  void listAuctionSessionsMapsLocationAndViewingTime() throws Exception {
    Instant start = Instant.parse("2026-12-18T10:00:00Z");
    Instant end = Instant.parse("2026-12-18T12:00:00Z");
    Instant deadline = Instant.parse("2026-12-18T09:00:00Z");
    Instant created = Instant.parse("2026-12-17T10:00:00Z");

    SessionDAO.AuctionSession detailedSession =
            new SessionDAO.AuctionSession(
                    101L,
                    "Hanoi Art Session",
                    "Fine art auction",
                    "Hanoi",
                    "09:00 - 17:00",
                    "ART",
                    start,
                    end,
                    deadline,
                    15,
                    "OPEN",
                    created);

    SessionDAO.AuctionSession sessionWithoutDetails =
            new SessionDAO.AuctionSession(
                    102L,
                    "General Art Session",
                    "No additional details",
                    null,
                    null,
                    "ART",
                    start,
                    end,
                    deadline,
                    15,
                    "OPEN",
                    created);

    AuctionService sessionsService = serviceProxy((proxy, method, args) -> {
      if (method.getName().equals("registerBidCommitListener")) {
        return true;
      }
      if (method.getName().equals("getAllSessions")) {
        return List.of(detailedSession, sessionWithoutDetails);
      }
      if (method.getName().equals("getSessionLotCounts")) {
        return Map.of(101L, 3, 102L, 0);
      }
      return defaultValue(method.getReturnType());
    });

    List<AuctionServiceGateway.AuctionSessionSnapshot> snapshots =
            new AuctionServiceGatewayImpl(sessionsService, null, null)
                    .listAuctionSessions();

    assertEquals(2, snapshots.size());

    var detailed = snapshots.getFirst();
    assertEquals("Hanoi", detailed.location());
    assertEquals("09:00 - 17:00", detailed.viewingTime());
    assertEquals(3, detailed.currentLots());

    assertEquals("Hanoi", detailed.toJson().get("location").getAsString());
    assertEquals(
            "09:00 - 17:00",
            detailed.toJson().get("viewingTime").getAsString());

    var withoutDetails = snapshots.get(1);
    assertEquals(null, withoutDetails.location());
    assertEquals(null, withoutDetails.viewingTime());
    assertFalse(withoutDetails.toJson().has("location"));
    assertFalse(withoutDetails.toJson().has("viewingTime"));
  }

  private static AuthenticationService authProxy() {
    return (AuthenticationService) Proxy.newProxyInstance(
        AuthenticationService.class.getClassLoader(),
        new Class<?>[] {AuthenticationService.class},
        (proxy, method, args) -> defaultValue(method.getReturnType()));
  }

  private AuctionServiceGatewayImpl gateway(
      com.auction.service.AuthenticationService authenticationService) {
    return new AuctionServiceGatewayImpl(auctionService, authenticationService, null);
  }


  private static void assertError(
      ThrowingAction action, String expectedErrorCode) {
    AuctionServiceGateway.ServiceException exception =
        assertThrows(AuctionServiceGateway.ServiceException.class, action::run);
    assertEquals(expectedErrorCode, exception.getErrorCode());
  }

  private static AuctionService serviceProxy(InvocationHandler handler) {
    return (AuctionService) Proxy.newProxyInstance(
        AuctionService.class.getClassLoader(),
        new Class<?>[] {AuctionService.class},
        handler);
  }

  private static Object defaultValue(Class<?> returnType) {
    if (!returnType.isPrimitive() || returnType == void.class) {
      if (List.class.isAssignableFrom(returnType)) {
        return List.of();
      }
      if (Map.class.isAssignableFrom(returnType)) {
        return Map.of();
      }
      return null;
    }
    if (returnType == boolean.class) {
      return false;
    }
    if (returnType == int.class) {
      return 0;
    }
    if (returnType == long.class) {
      return 0L;
    }
    if (returnType == double.class) {
      return 0D;
    }
    if (returnType == float.class) {
      return 0F;
    }
    if (returnType == short.class) {
      return (short) 0;
    }
    if (returnType == byte.class) {
      return (byte) 0;
    }
    if (returnType == char.class) {
      return '\0';
    }
    return null;
  }

  @FunctionalInterface
  private interface ThrowingAction {
    void run() throws Exception;
  }
}