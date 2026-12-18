package com.auction.network;

import com.auction.database.SessionDAO;
import com.auction.enums.AuctionStatus;
import com.auction.enums.ItemType;
import com.auction.enums.Role;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.AuthenticationException;
import com.auction.exceptions.InvalidBidException;
import com.auction.factory.ItemFactory;
import com.auction.model.Auction;
import com.auction.model.Bid;
import com.auction.model.Item;
import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.auction.model.User;
import com.auction.service.AuctionScheduler;
import com.auction.service.AuctionService;
import com.auction.service.AuthenticationService;
import com.auction.service.MediaStorageService;
import java.io.IOException;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Gateway kết nối tầng Network với tầng Service và Scheduler. */
public class AuctionServiceGatewayImpl
    implements AuctionServiceGateway, AuctionScheduler.LifecycleListener {
  private final AuctionService auctionService;
  private final AuthenticationService authService;
  private final AuctionScheduler scheduler;
  private final MediaStorageService mediaStorageService;
  private final boolean serviceDispatchesBidEvents;
  private final Map<Long, CopyOnWriteArrayList<AuctionEventListener>> listenersByAuction =
      new ConcurrentHashMap<>();

  /**
   * Khởi tạo gateway chỉ phụ thuộc vào tầng Service.
   *
   * @param auctionService dịch vụ nghiệp vụ đấu giá
   * @param authService dịch vụ xác thực tài khoản (có thể {@code null} khi test không cần AUTH)
   * @param scheduler bộ lập lịch mở/đóng phiên (có thể {@code null} khi test đơn vị)
   */
  public AuctionServiceGatewayImpl(
      AuctionService auctionService,
      AuthenticationService authService,
      AuctionScheduler scheduler) {
    this(auctionService, authService, scheduler, null);
  }

  /**
   * Creates the gateway with the application-owned media storage service.
   *
   * @param auctionService auction business service
   * @param authService authentication service
   * @param scheduler auction lifecycle scheduler
   * @param mediaStorageService already initialized media storage service
   */
  public AuctionServiceGatewayImpl(
      AuctionService auctionService,
      AuthenticationService authService,
      AuctionScheduler scheduler,
      MediaStorageService mediaStorageService) {
    this.auctionService = Objects.requireNonNull(auctionService, "auctionService");
    this.authService = authService;
    this.scheduler = scheduler;
    this.mediaStorageService = mediaStorageService;
    this.serviceDispatchesBidEvents
        = auctionService.registerBidCommitListener(this::onBidCommitted);
    if (scheduler != null) {
      scheduler.setListener(this);
    }
  }

  @Override
  public AuctionServiceGateway.RegisterResult register(
      String username,
      String phone,
      String email,
      String password) throws ServiceException {
    if (authService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR,
          "AuthenticationService is not configured"
      );
    }

    try {
      // Gọi tầng Authentication Service để đăng ký
      User user = authService.register(username, phone, email, password);

      // Trả về kết quả đăng ký thành công
      return AuctionServiceGateway.RegisterResult.success(user.getId());
    } catch (IllegalArgumentException e) {
      // Dữ liệu đăng ký không hợp lệ
      return AuctionServiceGateway.RegisterResult.failure(
          AuctionMessage.ERR_INVALID_REQUEST,
          e.getMessage());
    } catch (SQLException e) {
      // Kiểm tra lỗi trùng username, email hoặc phone
      if (isUniqueConstraintViolation(e)) {
        return AuctionServiceGateway.RegisterResult.failure(
            AuctionMessage.ERR_INVALID_REQUEST,
            "Username, email, or phone already exists");
      }

      // Lỗi database khác
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR,
          "Registration failed due to a database error");
    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR,
          "Registration failed");
    }
  }

  @Override
  public AuthResult authenticate(String username, String password) throws ServiceException {
    if (authService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "AuthService is not configured");
    }

    try {
      User user = authService.authenticate(username, password);
      String displayName = (user.getDisplayName() != null && !user.getDisplayName().isBlank())
          ? user.getDisplayName()
          : user.getUsername();

      return AuthResult.success(
          user.getId(), resolvePrimaryRole(user.getRoles()), displayName);

    } catch (AuthenticationException e) {
      return AuthResult.failure(mapAuthFailureCode(e), e.getMessage());
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  @Override
  public ItemSnapshot createItem(
      long ownerId,
      String name,
      String description,
      String category,
      String location,
      String imagePath)
      throws ServiceException {
    return createItem(
        ownerId, name, description, category, location, imagePath, null, null, null);
  }

  @Override
  public ItemSnapshot createItem(
      long ownerId,
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone)
      throws ServiceException {

    if (ownerId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "ownerId must be positive");
    }
    if (name == null || name.isBlank()) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "itemName must not be blank");
    }

    ItemType itemType = parseItemType(category);
    try {
      Item item = ItemFactory.createItem(
          null,
          name.trim(),
          ownerId,
          normalizeOptional(description),
          itemType,
          Instant.now(),
          true,
          normalizeOptional(location),
          normalizeOptional(imagePath));
      item.setOwnerName(normalizeOptional(ownerName));
      item.setOwnerEmail(normalizeOptional(ownerEmail));
      item.setOwnerPhone(normalizeOptional(ownerPhone));
      Item created = auctionService.createItem(item);
      return toItemSnapshot(created);
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, e.getMessage());
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  @Override
  public ItemSnapshot updateItem(
      long ownerId,
      long itemId,
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone)
      throws ServiceException {
    if (ownerId <= 0 || itemId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "ownerId and itemId must be positive");
    }
    if (name == null || name.isBlank()) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "itemName must not be blank");
    }
    if (ownerName == null || ownerName.isBlank()
        || ownerEmail == null || ownerEmail.isBlank()
        || ownerPhone == null || ownerPhone.isBlank()) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "ownerName, ownerEmail, and ownerPhone must not be blank");
    }

    ItemType itemType = parseItemType(category);
    try {
      Item updated = auctionService.updateItem(
          ownerId,
          itemId,
          new AuctionService.ItemUpdate(
              name.trim(),
              normalizeOptional(description),
              itemType,
              normalizeOptional(location),
              normalizeOptional(imagePath),
              ownerName.trim(),
              ownerEmail.trim(),
              ownerPhone.trim()));
      return toItemSnapshot(updated);
    } catch (AuctionService.ItemNotFoundException e) {
      throw new ServiceException(AuctionMessage.ERR_NOT_FOUND, e.getMessage());
    } catch (SecurityException e) {
      throw new ServiceException(AuctionMessage.ERR_FORBIDDEN, e.getMessage());
    } catch (AuctionService.ItemConflictException e) {
      throw new ServiceException(AuctionMessage.ERR_CONFLICT, e.getMessage());
    } catch (AuctionService.ServerBusyException e) {
      throw new ServiceException(AuctionMessage.ERR_SERVER_BUSY, e.getMessage());
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, e.getMessage());
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  @Override
  public ItemSnapshot deleteItem(long ownerId, long itemId) throws ServiceException {
    if (ownerId <= 0 || itemId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "ownerId and itemId must be positive");
    }

    try {
      Item deleted = auctionService.deleteItem(ownerId, itemId);
      return toItemSnapshot(deleted);
    } catch (AuctionService.ItemNotFoundException e) {
      throw new ServiceException(AuctionMessage.ERR_NOT_FOUND, e.getMessage());
    } catch (SecurityException e) {
      throw new ServiceException(AuctionMessage.ERR_FORBIDDEN, e.getMessage());
    } catch (AuctionService.ItemConflictException e) {
      throw new ServiceException(AuctionMessage.ERR_CONFLICT, e.getMessage());
    } catch (AuctionService.ServerBusyException e) {
      throw new ServiceException(AuctionMessage.ERR_SERVER_BUSY, e.getMessage());
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, e.getMessage());
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  @Override
  public AuctionSnapshot createAuction(
      long sellerId,
      long itemId,
      Long sessionId,
      long startingPrice,
      String startTimeUtc,
      String endTimeUtc)
      throws ServiceException {

    if (sellerId <= 0 || itemId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "sellerId and itemId must be positive");
    }
    if (sessionId != null && sessionId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "sessionId must be positive");
    }
    if (startingPrice < 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "startingPrice must be non-negative");
    }

    Instant startTime;
    Instant endTime;
    try {
      startTime = Instant.parse(startTimeUtc);
      endTime = Instant.parse(endTimeUtc);
    } catch (NullPointerException | DateTimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "startTimeUtc and endTimeUtc must be valid ISO-8601 UTC timestamps");
    }

    if (!endTime.isAfter(startTime)) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "endTimeUtc must be after startTimeUtc");
    }

    try {
      Auction auction =
          new Auction(
              null,
              itemId,
              sellerId,
              startingPrice,
              startTime,
              endTime,
              AuctionStatus.OPEN,
              sessionId);
      auctionService.createAuction(auction);
      syncIfSchedulerPresent(auction);

      return toAuctionSnapshot(auction);

    } catch (SecurityException e) {
      throw new ServiceException(AuctionMessage.ERR_FORBIDDEN, e.getMessage());
    } catch (IllegalArgumentException e) {
      throw new ServiceException(mapCreateAuctionInvalidArgument(e), e.getMessage());
    } catch (AuctionService.ServerBusyException e) {
      throw new ServiceException(AuctionMessage.ERR_SERVER_BUSY, e.getMessage());
    } catch (IllegalStateException e) {
      throw new ServiceException(mapCreateAuctionStateError(e), e.getMessage());
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  @Override
  public ListingSnapshot createListing(
      long sellerId,
      String submissionId,
      String name,
      String description,
      String category,
      String location,
      List<Long> mediaIds,
      long coverMediaId,
      long startingPrice,
      String startTimeUtc,
      String endTimeUtc,
      Long sessionId)
      throws ServiceException {
    return createListing(
        sellerId,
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
        null,
        null);
  }

  @Override
  public ListingSnapshot createListing(
      long sellerId,
      String submissionId,
      String name,
      String description,
      String category,
      String location,
      List<Long> mediaIds,
      long coverMediaId,
      long startingPrice,
      String startTimeUtc,
      String endTimeUtc,
      Long sessionId,
      ItemDetails details,
      ListingContact contact)
      throws ServiceException {
    if (sellerId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Authenticated seller ID must be positive.");
    }

    ItemType itemType = parseItemType(category);
    Instant startTime;
    Instant endTime;
    try {
      startTime = Instant.parse(startTimeUtc);
      endTime = Instant.parse(endTimeUtc);
    } catch (NullPointerException | DateTimeException invalidTime) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "startTimeUtc and endTimeUtc must be valid ISO-8601 UTC timestamps.");
    }

    try {
      AuctionService.ListingResult result = auctionService.createListing(
          sellerId,
          new AuctionService.ListingCommand(
              submissionId,
              name,
              description,
              itemType,
              location,
              mediaIds,
              coverMediaId,
              startingPrice,
              startTime,
              endTime,
              sessionId,
              details,
              contact));
      synchronizeCommittedListing(result.auction());
      return new ListingSnapshot(
          result.submissionId(),
          toItemSnapshot(result.item()),
          toAuctionSnapshot(result.auction()));
    } catch (AuctionService.ListingConflictException conflict) {
      throw new ServiceException(AuctionMessage.ERR_CONFLICT, conflict.getMessage());
    } catch (SecurityException forbidden) {
      throw new ServiceException(AuctionMessage.ERR_FORBIDDEN, "Listing is not permitted.");
    } catch (IllegalArgumentException invalid) {
      throw new ServiceException(
          mapCreateAuctionInvalidArgument(invalid), invalid.getMessage());
    } catch (AuctionService.ServerBusyException busy) {
      throw new ServiceException(AuctionMessage.ERR_SERVER_BUSY, busy.getMessage());
    } catch (IllegalStateException stateFailure) {
      throw new ServiceException(
          mapCreateAuctionStateError(stateFailure), stateFailure.getMessage());
    } catch (RuntimeException failure) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Atomic listing creation failed.");
    }
  }

  @Override
  public AuctionSnapshot getAuction(long auctionId) throws ServiceException {
    if (auctionId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "auctionId must be positive");
    }

    Auction auction = requireAuction(auctionId);
    syncIfSchedulerPresent(auction);
    return toAuctionSnapshot(auction);
  }

  @Override
  public List<AuctionListItem> listAuctions() throws ServiceException {
    try {
      List<Auction> auctions = auctionService.getAllAuctions();
      if (auctions == null || auctions.isEmpty()) {
        return List.of();
      }

      List<AuctionListItem> result = new ArrayList<>(auctions.size());
      for (Auction auction : auctions) {
        syncIfSchedulerPresent(auction);
        result.add(toListItem(auction));
      }

      return result;

    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  @Override
  public List<MySellingItem> listMySelling(long ownerId) throws ServiceException {
    if (ownerId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Authenticated user ID must be positive.");
    }
    try {
      return auctionService.listSellerInventory(ownerId).stream()
          .map(inventory -> {
            Item item = inventory.item();
            List<MySellingAuction> auctions = inventory.auctions().stream()
                .map(auction -> new MySellingAuction(
                    auction.getId(),
                    auction.getStatus().name(),
                    auction.getStartingPrice(),
                    auction.getStartTimeUtc().toString(),
                    auction.getEndTimeUtc().toString(),
                    auction.getSessionId()))
                .toList();
            return new MySellingItem(
                item.getId(),
                item.getName(),
                item.getDescription(),
                item.getCategory().name(),
                item.getLocation(),
                item.isActive(),
                item.getCreatedAtUtc().toString(),
                auctions);
          })
          .toList();
    } catch (IllegalArgumentException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Invalid seller inventory request.");
    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Seller inventory is unavailable.");
    }
  }

  @Override
  public PublicLotDetail getPublicLotDetail(long auctionId)
      throws ServiceException {
    if (auctionId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "auctionId must be positive");
    }

    Auction auction = requireAuction(auctionId);
    syncIfSchedulerPresent(auction);

    Item item = auctionService.findItem(auction.getItemId());

    if (item == null || !item.isActive()) {
      throw new ServiceException(
          AuctionMessage.ERR_NOT_FOUND,
          "Public lot was not found.");
    }

    Bid highestBid = auctionService.getHighestBid(auction);
    long currentPrice = highestBid == null
        ? auction.getStartingPrice()
        : highestBid.getAmount();
    long increment = auctionService.calculateMinimumIncrement(auction);
    Long minimumNextBid;
    try {
      minimumNextBid = Math.addExact(currentPrice, increment);
    } catch (ArithmeticException e) {
      minimumNextBid = null;
    }

    return new PublicLotDetail(
        auction.getId(),
        auction.getItemId(),
        item.getName(),
        item.getDescription(),
        item.getCategory().name(),
        item.getLocation(),
        auctionService.findCoverMediaId(auction.getItemId()),
        auction.getStartingPrice(),
        currentPrice,
        auction.getStatus().name(),
        auction.getStartTimeUtc().toString(),
        auction.getEndTimeUtc().toString(),
        auction.getBids().size(),
        auction.getSessionId(),
        minimumNextBid);
  }

  @Override
  public List<BidHistoryEntry> getBidHistory(long auctionId) throws ServiceException {
    if (auctionId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "auctionId must be positive.");
    }

    Auction auction = requireAuction(auctionId);
    syncIfSchedulerPresent(auction);

    try {
      return auction.getBids().stream()
          .sorted(
              java.util.Comparator
                  .comparing(Bid::getTimestamp)
                  .thenComparing(
                      Bid::getBidId,
                      java.util.Comparator.nullsLast(
                          java.util.Comparator.naturalOrder())))
          .map(bid -> new BidHistoryEntry(
              bid.getBidId(),
              bid.getBidderId(),
              bid.getAmount(),
              bid.getTimestamp().toString()))
          .toList();

    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR,
          "Unable to retrieve bid history.");
    }
  }

  @Override
  public boolean addFavorite(long userId, long itemId) throws ServiceException {
    validateFavoriteIdentity(userId, itemId);
    try {
      return auctionService.addFavorite(userId, itemId);
    } catch (AuctionService.ItemNotFoundException e) {
      throw new ServiceException(AuctionMessage.ERR_NOT_FOUND, "Item not found.");
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, "Invalid favorite request.");
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, "Favorite is unavailable.");
    }
  }

  @Override
  public boolean removeFavorite(long userId, long itemId) throws ServiceException {
    validateFavoriteIdentity(userId, itemId);
    try {
      return auctionService.removeFavorite(userId, itemId);
    } catch (AuctionService.ItemNotFoundException e) {
      throw new ServiceException(AuctionMessage.ERR_NOT_FOUND, "Item not found.");
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, "Invalid favorite request.");
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, "Favorite is unavailable.");
    }
  }

  @Override
  public List<MyFavoriteItem> listMyFavorites(long userId) throws ServiceException {
    if (userId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Authenticated user ID must be positive.");
    }
    try {
      return auctionService.listFavorites(userId).stream()
          .map(favorite -> {
            Item item = favorite.item();
            return new MyFavoriteItem(
                item.getId(),
                item.getName(),
                item.getDescription(),
                item.getCategory().name(),
                item.getLocation(),
                item.isActive(),
                item.getCreatedAtUtc().toString(),
                favorite.favoritedAtUtc());
          })
          .toList();
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, "Invalid favorites request.");
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, "Favorites are unavailable.");
    }
  }

  @Override
  public List<MyWonLot> listMyWonLots(long userId) throws ServiceException {
    if (userId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Authenticated user ID must be positive.");
    }
    try {
      return auctionService.listWonLots(userId).stream()
          .map(wonLot -> {
            Auction auction = wonLot.auction();
            Item item = wonLot.item();
            return new MyWonLot(
                auction.getId(),
                auction.getItemId(),
                auction.getStatus().name(),
                wonLot.winningAmountVnd(),
                wonLot.winningBidTimeUtc().toString(),
                auction.getStartTimeUtc().toString(),
                auction.getEndTimeUtc().toString(),
                auction.getSessionId(),
                item.getName(),
                item.getDescription(),
                item.getCategory().name(),
                item.getLocation(),
                item.isActive());
          })
          .toList();
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, "Invalid won-lots request.");
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, "Won lots are unavailable.");
    }
  }

  private static void validateFavoriteIdentity(long userId, long itemId)
      throws ServiceException {
    if (userId <= 0 || itemId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "User and item IDs must be positive.");
    }
  }

  @Override
  public List<AuctionSessionSnapshot> listAuctionSessions() throws ServiceException {
    try {
      List<SessionDAO.AuctionSession> sessions = auctionService.getAllSessions();
      if (sessions == null || sessions.isEmpty()) {
        return List.of();
      }

      Map<Long, Integer> lotCounts = auctionService.getSessionLotCounts();
      List<AuctionSessionSnapshot> result = new ArrayList<>(sessions.size());
      for (SessionDAO.AuctionSession session : sessions) {
        if (session == null || session.id() == null) {
          continue;
        }
        int maxLots = (session.maxLots() == null) ? 15 : session.maxLots();
        int currentLots = (lotCounts == null)
            ? 0
            : lotCounts.getOrDefault(session.id(), 0);
        result.add(new AuctionSessionSnapshot(
            session.id(),
            session.name(),
            session.description(),
            session.location(),
            session.viewingTime(),
            session.category(),
            session.startTimeUtc().toString(),
            session.endTimeUtc().toString(),
            session.submissionDeadlineUtc().toString(),
            maxLots,
            currentLots,
            session.status()));
      }
      return result;
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  @Override
  public AuctionSessionSnapshot createAuctionSession(
      String name,
      String description,
      String location,
      String viewingTime,
      String category,
      String startTimeUtc,
      String endTimeUtc,
      String submissionDeadlineUtc,
      Integer maxLots,
      String status)
      throws ServiceException {

    if (name == null || name.isBlank()) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Session name must not be blank.");
    }
    if (category == null || category.isBlank()) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Session category must not be blank.");
    }

    Instant startTime;
    Instant endTime;
    Instant submissionDeadline;
    try {
      startTime = Instant.parse(startTimeUtc);
      endTime = Instant.parse(endTimeUtc);
      submissionDeadline = Instant.parse(submissionDeadlineUtc);
    } catch (NullPointerException | DateTimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Timestamps must be valid ISO-8601 UTC values.");
    }

    if (!endTime.isAfter(startTime)) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "endTimeUtc must be after startTimeUtc");
    }

    SessionDAO.AuctionSession session = new SessionDAO.AuctionSession(
        null,
        name.trim(),
        normalizeOptional(description),
        normalizeOptional(location),
        normalizeOptional(viewingTime),
        category.trim(),
        startTime,
        endTime,
        submissionDeadline,
        maxLots,
        status,
        Instant.now());

    Long createdId = auctionService.createAuctionSession(session);
    if (createdId == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Session creation returned no ID.");
    }

    return new AuctionSessionSnapshot(
        createdId,
        name.trim(),
        normalizeOptional(description),
        normalizeOptional(location),
        normalizeOptional(viewingTime),
        category.trim(),
        startTime.toString(),
        endTime.toString(),
        submissionDeadline.toString(),
        maxLots == null ? 15 : maxLots,
        0,
        status);
  }

  @Override
  public UserProfile getCurrentUserProfile(long userId) throws ServiceException {
    if (userId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "userId must be positive");
    }
    if (authService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "AuthService is not configured");
    }

    try {
      User user = authService.findById(userId)
          .orElseThrow(() -> new ServiceException(
              AuctionMessage.ERR_NOT_FOUND, "User not found: " + userId));

      return toUserProfile(user);
    } catch (ServiceException e) {
      throw e;
    } catch (SQLException | RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  @Override
  public UserProfile updateCurrentUserProfile(long userId, String displayName)
      throws ServiceException {
    if (userId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "userId must be positive");
    }
    if (authService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "AuthService is not configured");
    }

    try {
      return toUserProfile(authService.updateCurrentUserProfile(userId, displayName));
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, e.getMessage());
    } catch (SQLException | RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Profile update failed");
    }
  }

  /**
   * Updates the authenticated user's profile fields without changing the avatar.
   *
   * @param userId ID of the authenticated user
   * @param displayName optional new display name
   * @param email optional new email address
   * @param phone optional new phone number
   * @param avatarMediaId ignored because avatar updates use the dedicated avatar endpoint
   * @return the updated user profile
   * @throws ServiceException if the profile cannot be updated
   */
  @Override
  public UserProfile updateCurrentUserProfile(
      long userId,
      String displayName,
      String email,
      String phone,
      Long avatarMediaId) throws ServiceException {
    if (userId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "userId must be positive");
    }
    if (authService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "AuthService is not configured");
    }

    try {
      // Avatar changes are handled only by updateCurrentUserAvatar().
      User updated = authService.updateCurrentUserProfile(
          userId, displayName, email, phone, null);
      return toUserProfile(updated);
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, e.getMessage());
    } catch (SQLException | RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Profile update failed");
    }
  }

  @Override
  public UserProfile changeUsername(long userId, String newUsername)
      throws ServiceException {
    if (userId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "userId must be positive");
    }
    if (authService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "AuthService is not configured");
    }

    try {
      return toUserProfile(authService.changeUsername(userId, newUsername));
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, e.getMessage());
    } catch (IllegalStateException e) {
      throw new ServiceException(AuctionMessage.ERR_CONFLICT, e.getMessage());
    } catch (SQLException e) {
      if (isUniqueConstraintViolation(e)) {
        throw new ServiceException(
            AuctionMessage.ERR_CONFLICT, "Username already exists");
      }
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Username update failed");
    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Username update failed");
    }
  }

  @Override
  public boolean changePassword(long userId, String currentPassword, String newPassword)
      throws ServiceException {
    if (userId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "userId must be positive");
    }
    if (authService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "AuthService is not configured");
    }

    try {
      return authService.changePassword(userId, currentPassword, newPassword);
    } catch (AuthenticationException e) {
      throw new ServiceException(AuctionMessage.ERR_UNAUTHENTICATED, e.getMessage());
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, e.getMessage());
    } catch (SQLException | RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Password change failed");
    }
  }

  @Override
  public UserProfile updateCurrentUserAvatar(long userId, long avatarMediaId)
      throws ServiceException {
    if (userId <= 0 || avatarMediaId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "userId and avatarMediaId must be positive.");
    }
    if (authService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "AuthService is not configured");
    }
    if (mediaStorageService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR,
          "Media storage is not configured on this server.");
    }
    try {
      mediaStorageService.requireOwnedReadyMedia(userId, avatarMediaId);
      User updated = authService.updateCurrentUserProfile(
          userId, null, null, null, avatarMediaId);
      return toUserProfile(updated);
    } catch (SecurityException forbidden) {
      throw new ServiceException(AuctionMessage.ERR_FORBIDDEN, forbidden.getMessage());
    } catch (IllegalArgumentException | IllegalStateException invalid) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, invalid.getMessage());
    } catch (SQLException sqlFailure) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR,
          "Database error while updating user avatar.");
    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Avatar update failed.");
    }
  }

  @Override
  public MediaUploadSession startMediaUpload(long userId, long expectedSizeBytes)
      throws ServiceException {
    MediaStorageService storage = requireMediaStorageService();
    try {
      MediaStorageService.UploadSession upload = storage.startUpload(userId, expectedSizeBytes);
      return new MediaUploadSession(
          upload.mediaId(), upload.uploadId(), upload.expectedSizeBytes(), upload.nextOffset());
    } catch (IllegalArgumentException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Invalid media upload request.");
    } catch (SecurityException e) {
      throw new ServiceException(AuctionMessage.ERR_FORBIDDEN, "Media upload is forbidden.");
    } catch (SQLException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media metadata could not be stored.");
    } catch (IOException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media storage is unavailable.");
    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media upload could not be started.");
    }
  }

  @Override
  public MediaChunkProgress appendMediaChunk(
      long userId, String uploadId, long byteOffset, byte[] bytes) throws ServiceException {
    MediaStorageService storage = requireMediaStorageService();
    try {
      MediaStorageService.ChunkProgress progress =
          storage.appendChunk(userId, uploadId, byteOffset, bytes);
      return new MediaChunkProgress(progress.uploadId(), progress.nextOffset());
    } catch (MediaStorageService.UnknownMediaUploadException e) {
      throw new ServiceException(AuctionMessage.ERR_NOT_FOUND, "Media upload was not found.");
    } catch (MediaStorageService.MediaUploadConflictException e) {
      throw new ServiceException(
          AuctionMessage.ERR_CONFLICT, "Chunk conflicts with upload progress.");
    } catch (SecurityException e) {
      throw new ServiceException(AuctionMessage.ERR_FORBIDDEN, "Media upload is forbidden.");
    } catch (IllegalStateException e) {
      throw new ServiceException(AuctionMessage.ERR_CONFLICT, "Media upload is not writable.");
    } catch (IllegalArgumentException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Invalid media chunk request.");
    } catch (SQLException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media metadata could not be updated.");
    } catch (IOException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media storage is unavailable.");
    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media chunk could not be stored.");
    }
  }

  @Override
  public CompletedMedia completeMediaUpload(long userId, String uploadId)
      throws ServiceException {
    MediaStorageService storage = requireMediaStorageService();
    try {
      MediaStorageService.CompletedMedia completed = storage.completeUpload(userId, uploadId);
      return new CompletedMedia(
          completed.mediaId(),
          completed.uploadId(),
          completed.sizeBytes(),
          completed.contentType(),
          completed.sha256());
    } catch (MediaStorageService.UnknownMediaUploadException e) {
      throw new ServiceException(AuctionMessage.ERR_NOT_FOUND, "Media upload was not found.");
    } catch (SecurityException e) {
      throw new ServiceException(AuctionMessage.ERR_FORBIDDEN, "Media upload is forbidden.");
    } catch (IllegalStateException e) {
      throw new ServiceException(AuctionMessage.ERR_CONFLICT, "Media upload is not complete.");
    } catch (MediaStorageService.InvalidImageException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, "Uploaded image is invalid.");
    } catch (IllegalArgumentException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST, "Invalid media upload request.");
    } catch (SQLException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media metadata could not be updated.");
    } catch (IOException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media storage is unavailable.");
    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media upload could not be completed.");
    }
  }

  @Override
  public List<GalleryMedia> getItemMediaGallery(
      long itemId, Long requestingUserId, String requestingRole) throws ServiceException {
    MediaStorageService storage = requireMediaStorageService();
    try {
      return storage.getItemGallery(itemId, requestingUserId, requestingRole).stream()
          .map(media -> new GalleryMedia(
              media.mediaId(),
              media.position(),
              media.isCover(),
              media.contentType(),
              media.sizeBytes(),
              media.sha256()))
          .toList();
    } catch (MediaStorageService.UnknownMediaException e) {
      throw new ServiceException(AuctionMessage.ERR_NOT_FOUND, "Item was not found.");
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, "Invalid item ID.");
    } catch (SQLException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media gallery metadata is unavailable.");
    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media gallery could not be retrieved.");
    }
  }

  @Override
  public MediaDownloadChunk downloadMediaChunk(
      long mediaId, long offset, Long requestingUserId, String requestingRole)
      throws ServiceException {
    MediaStorageService storage = requireMediaStorageService();
    try {
      MediaStorageService.MediaDownloadChunk chunk =
          storage.readMediaChunk(mediaId, offset, requestingUserId, requestingRole);
      return new MediaDownloadChunk(
          chunk.mediaId(), chunk.offset(), chunk.nextOffset(), chunk.data());
    } catch (MediaStorageService.UnknownMediaException e) {
      throw new ServiceException(AuctionMessage.ERR_NOT_FOUND, "Media was not found.");
    } catch (IllegalArgumentException e) {
      throw new ServiceException(AuctionMessage.ERR_INVALID_REQUEST, "Invalid media download.");
    } catch (SQLException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media metadata is unavailable.");
    } catch (IOException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media storage is unavailable.");
    } catch (RuntimeException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media chunk could not be retrieved.");
    }
  }

  private MediaStorageService requireMediaStorageService() throws ServiceException {
    if (mediaStorageService == null) {
      throw new ServiceException(
          AuctionMessage.ERR_INTERNAL_ERROR, "Media storage is not configured.");
    }
    return mediaStorageService;
  }

  /**
   * Converts a User entity into a profile snapshot, including Avatar metadata
   * when the user has uploaded an Avatar.
   *
   * @param user user entity loaded from AuthenticationService
   * @return profile snapshot with Avatar metadata
   * @throws ServiceException if Avatar metadata cannot be retrieved safely
   */
  private UserProfile toUserProfile(User user) throws ServiceException {
    String displayName = (user.getDisplayName() != null && !user.getDisplayName().isBlank())
        ? user.getDisplayName()
        : user.getUsername();

    List<String> roles = (user.getRoles() == null)
        ? List.of()
        : user.getRoles().stream()
        .map(Role::name)
        .sorted()
        .toList();

    Long avatarMediaId = user.getAvatarMediaId();
    AvatarMetadata avatarMetadata = null;

    if (avatarMediaId != null) {
      MediaStorageService storage = requireMediaStorageService();

      try {
        MediaStorageService.ReadyMediaMetadata metadata =
            storage.getOwnedReadyMediaMetadata(user.getId(), avatarMediaId);

        avatarMetadata = new AvatarMetadata(
            metadata.mediaId(),
            metadata.sizeBytes(),
            metadata.contentType(),
            metadata.sha256());

      } catch (SecurityException forbidden) {
        throw new ServiceException(
            AuctionMessage.ERR_FORBIDDEN,
            "Avatar does not belong to the authenticated user.");

      } catch (SQLException | RuntimeException failure) {
        throw new ServiceException(
            AuctionMessage.ERR_INTERNAL_ERROR,
            "Avatar metadata could not be retrieved.");
      }
    }

    return new UserProfile(
        user.getId(),
        user.getUsername(),
        displayName,
        user.getEmail(),
        user.getPhone(),
        avatarMediaId,
        avatarMetadata,
        roles);
  }

  @Override
  public BidResult placeBid(long auctionId, long bidderId, long amount)
      throws ServiceException {

    if (auctionId <= 0 || bidderId <= 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "auctionId, and bidderId must be positive");
    }
    if (amount < 0) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "amount must be non-negative");
    }

    Auction auction = requireAuction(auctionId);
    syncIfSchedulerPresent(auction);
    Bid bid = new Bid(null, bidderId, auctionId, amount, Instant.now());
    try {
      boolean accepted = auctionService.placeBid(auction, bid);
      if (!accepted) {
        return BidResult.rejected(
            auctionId,
            amount,
            auctionService.getCurrentPrice(auction),
            AuctionMessage.ERR_INVALID_BID);
      }

      long bidId = bid.getBidId() == null ? 0L : bid.getBidId();
      long acceptedPrice = bid.getAmount();

      if (!serviceDispatchesBidEvents) {
        onBidCommitted(auction, bid, acceptedPrice);
      }

      return BidResult.accepted(auctionId, bidId, amount, acceptedPrice);

    } catch (AuctionClosedException e) {
      return BidResult.rejected(
          auctionId,
          amount,
          auctionService.getCurrentPrice(auction),
          mapClosedReason(e));
    } catch (InvalidBidException e) {
      return BidResult.rejected(
          auctionId,
          amount,
          auctionService.getCurrentPrice(auction),
          mapInvalidBidReason(e));
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  private void onBidCommitted(Auction auction, Bid bid, long committedPrice) {
    long auctionId = bid.getAuctionId() != null ? bid.getAuctionId() : auction.getId();
    long bidId = bid.getBidId() == null ? 0L : bid.getBidId();
    BidUpdateEvent event =
        new BidUpdateEvent(
            auctionId,
            bidId,
            bid.getBidderId(),
            bid.getAmount(),
            committedPrice,
            bid.getTimestamp().toString());
    notifyListeners(auctionId, listener -> listener.onBidUpdate(event));
  }

  @Override
  public void addEventListener(long auctionId, AuctionEventListener listener) {
    if (listener != null) {
      listenersByAuction
          .computeIfAbsent(auctionId, id -> new CopyOnWriteArrayList<>())
          .addIfAbsent(listener);
    }
  }

  @Override
  public void removeEventListener(long auctionId, AuctionEventListener listener) {
    if (listener == null) {
      return;
    }
    List<AuctionEventListener> listeners = listenersByAuction.get(auctionId);
    if (listeners != null) {
      listeners.remove(listener);
      if (listeners.isEmpty()) {
        listenersByAuction.remove(auctionId, listeners);
      }
    }
  }

  @Override
  public void onAuctionStarted(Auction auction, Instant startedAt) {
    AuctionStartedEvent event =
        new AuctionStartedEvent(auction.getId(), startedAt.toString());
    notifyListeners(auction.getId(), listener -> listener.onAuctionStarted(event));
  }

  @Override
  public void onAuctionClosed(Auction auction, Instant closedAt) {
    Bid winner = auctionService.getHighestBid(auction);
    AuctionClosedEvent event =
        new AuctionClosedEvent(
            auction.getId(),
            auction.getStatus().name(),
            winner == null ? null : winner.getBidderId(),
            winner == null ? null : winner.getBidId(),
            winner == null ? null : winner.getAmount(),
            closedAt.toString());
    notifyListeners(auction.getId(), listener -> listener.onAuctionClosed(event));
  }

  private Auction requireAuction(long auctionId) throws ServiceException {
    try {
      Auction auction = auctionService.findAuction(auctionId);
      if (auction == null) {
        throw new ServiceException(
            AuctionMessage.ERR_NOT_FOUND, "Auction not found: " + auctionId);
      }
      return auction;
    } catch (RuntimeException e) {
      throw new ServiceException(AuctionMessage.ERR_INTERNAL_ERROR, e.getMessage());
    }
  }

  private void syncIfSchedulerPresent(Auction auction) {
    if (scheduler != null) {
      scheduler.syncIfDue(auction);
    }
  }

  private void synchronizeCommittedListing(Auction auction) {
    if (scheduler == null) {
      return;
    }
    try {
      scheduler.syncIfDue(auction);
    } catch (RuntimeException synchronizationFailure) {
      System.err.println(
          "Listing auction "
              + auction.getId()
              + " is committed; scheduler synchronization will be retried by recovery ("
              + synchronizationFailure.getClass().getSimpleName()
              + ").");
    }
  }

  private void notifyListeners(long auctionId, Consumer<AuctionEventListener> action) {
    List<AuctionEventListener> listeners = listenersByAuction.get(auctionId);
    if (listeners == null) {
      return;
    }
    for (AuctionEventListener listener : listeners) {
      try {
        action.accept(listener);
      } catch (RuntimeException ignored) {
        // Không để lỗi của một listener làm gián đoạn các listener khác
      }
    }
  }

  private static ItemType parseItemType(String category) throws ServiceException {
    if (category == null || category.isBlank()) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "category must not be blank");
    }

    String normalized = category.trim().toUpperCase(Locale.ROOT);
    try {
      return ItemType.valueOf(normalized);
    } catch (IllegalArgumentException e) {
      throw new ServiceException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Unsupported item category: " + category);
    }
  }

  private static String normalizeOptional(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    return value.trim();
  }

  private static ItemSnapshot toItemSnapshot(Item item) {
    return new ItemSnapshot(
        item.getId(),
        item.getOwnerId(),
        item.getName(),
        item.getDescription(),
        item.getCategory().name(),
        item.getLocation(),
        item.getImagePath(),
        item.getOwnerName(),
        item.getOwnerEmail(),
        item.getOwnerPhone(),
        item.getCreatedAtUtc().toString(),
        item.isActive());
  }

  private AuctionSnapshot toAuctionSnapshot(Auction auction) {
    Bid highestBid = auctionService.getHighestBid(auction);
    long currentPrice =
        highestBid == null ? auction.getStartingPrice() : highestBid.getAmount();
    Long highestBidderId = highestBid == null ? null : highestBid.getBidderId();
    long increment = auctionService.calculateMinimumIncrement(auction);
    Long minimumNextBid;

    try {
      minimumNextBid = Math.addExact(currentPrice, increment);
    } catch (ArithmeticException e) {
      minimumNextBid = null;
    }

    return new AuctionSnapshot(
        auction.getId(),
        auction.getItemId(),
        auction.getSellerId(),
        auction.getStartingPrice(),
        currentPrice,
        auction.getStatus().name(),
        auction.getStartTimeUtc().toString(),
        auction.getEndTimeUtc().toString(),
        auction.getBids().size(),
        highestBidderId,
        auction.getSessionId(),
        minimumNextBid);
  }

  private AuctionListItem toListItem(Auction auction) {
    Bid highestBid = auctionService.getHighestBid(auction);
    long currentPrice = highestBid == null
        ? auction.getStartingPrice()
        : highestBid.getAmount();
    Long highestBidderId = highestBid == null
        ? null
        : highestBid.getBidderId();

    Item item = auctionService.findItem(auction.getItemId());
    String itemName = (item != null) ? item.getName() : "Item #" + auction.getItemId();
    String category = item != null && item.getCategory() != null
        ? item.getCategory().name()
        : "OTHER";
    String location = (item != null) ? item.getLocation() : null;
    String imagePath = (item != null) ? item.getImagePath() : null;
    Long coverMediaId = auctionService.findCoverMediaId(auction.getItemId());

    return new AuctionListItem(
        auction.getId(),
        auction.getItemId(),
        itemName,
        category,
        location,
        imagePath,
        auction.getSellerId(),
        auction.getStartingPrice(),
        currentPrice,
        auction.getStatus().name(),
        auction.getStartTimeUtc().toString(),
        auction.getEndTimeUtc().toString(),
        auction.getBids().size(),
        highestBidderId,
        auction.getSessionId(),
        coverMediaId);
  }

  private static String resolvePrimaryRole(Set<Role> roles) {
    if (roles == null || roles.isEmpty()) {
      return "BIDDER";
    }
    if (roles.stream().anyMatch(r -> "ADMIN".equals(r.name()))) {
      return "ADMIN";
    }
    if (roles.stream().anyMatch(r -> "SELLER".equals(r.name()))) {
      return "SELLER";
    }
    return roles.iterator().next().name();
  }

  private static String mapAuthFailureCode(AuthenticationException e) {
    String message = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
    return message.contains("inactive") || message.contains("disabled")
        ? AuctionMessage.ERR_FORBIDDEN
        : AuctionMessage.ERR_UNAUTHENTICATED;
  }

  private static String mapCreateAuctionInvalidArgument(IllegalArgumentException e) {
    String message = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
    return message.contains("not found")
        ? AuctionMessage.ERR_NOT_FOUND
        : AuctionMessage.ERR_INVALID_REQUEST;
  }

  private static String mapCreateAuctionStateError(IllegalStateException e) {
    String message = e.getMessage() == null
        ? ""
        : e.getMessage().toLowerCase(Locale.ROOT);
    if (message.contains("not open")
        || message.contains("deadline")
        || message.contains("is full")
        || message.contains("not accepting submissions")
        || message.contains("capacity exceeded")) {
      return AuctionMessage.ERR_AUCTION_NOT_OPEN;
    }
    if (message.contains("inactive")
        || message.contains("unique")
        || message.contains("active auction")
        || message.contains("category")
        || message.contains("schedule")) {
      return AuctionMessage.ERR_INVALID_REQUEST;
    }
    return AuctionMessage.ERR_INTERNAL_ERROR;
  }

  private static String mapClosedReason(AuctionClosedException e) {
    String message = e.getMessage() == null ? "" : e.getMessage().toLowerCase();

    if (message.contains("expired")) {
      return AuctionMessage.ERR_AUCTION_EXPIRED;
    }
    if (message.contains("should be open") || message.contains("not started")) {
      return AuctionMessage.ERR_AUCTION_NOT_OPEN;
    }
    return AuctionMessage.ERR_AUCTION_NOT_RUNNING;
  }

  private static String mapInvalidBidReason(InvalidBidException e) {
    String message = e.getMessage() == null ? "" : e.getMessage().toLowerCase();

    if (message.contains("seller")) {
      return AuctionMessage.ERR_FORBIDDEN;
    }
    if (message.contains("increment")) {
      return AuctionMessage.ERR_MINIMUM_INCREMENT_NOT_MET;
    }
    return AuctionMessage.ERR_INVALID_BID;
  }

  private boolean isUniqueConstraintViolation(SQLException e) {
    String message = e.getMessage();

    return message != null
        && message.toLowerCase(java.util.Locale.ROOT)
        .contains("unique constraint failed");
  }
}