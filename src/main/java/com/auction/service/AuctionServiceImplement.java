package com.auction.service;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.FavoriteDAO;
import com.auction.database.ItemDAO;
import com.auction.database.ItemDetailsDAO;
import com.auction.database.ItemMediaDAO;
import com.auction.database.ListingContactDAO;
import com.auction.database.ListingSubmissionDAO;
import com.auction.database.MediaDAO;
import com.auction.database.SessionDAO;
import com.auction.database.SqliteTransactionSupport;
import com.auction.enums.AuctionStatus;
import com.auction.enums.ItemType;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.InvalidBidException;
import com.auction.factory.ItemFactory;
import com.auction.model.Auction;
import com.auction.model.Bid;
import com.auction.model.Item;
import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/** Triển khai nghiệp vụ đấu giá tích hợp lưu trữ SQLite qua AuctionDAO và BidDAO. */
public class AuctionServiceImplement implements AuctionService {
  private static final int DEFAULT_MAX_LOTS = 15;
  private final SessionDAO sessionDao;
  private final Map<Long, ReentrantLock> sessionLocks = new ConcurrentHashMap<>();
  // [SỬA] Lock riêng theo từng auctionId thay vì 1 lock chung toàn hệ thống
  private final Map<Long, ReentrantLock> auctionLocks = new ConcurrentHashMap<>();
  private final ReentrantLock fallbackLock = new ReentrantLock();
  private final Map<Long, AuctionEventQueue> eventQueues = new ConcurrentHashMap<>();
  private final AuctionEventQueue fallbackEventQueue = new AuctionEventQueue();
  private final CopyOnWriteArrayList<BidCommitListener> bidCommitListeners =
      new CopyOnWriteArrayList<>();
  private final AuctionDAO auctionDao;
  private final BidDAO bidDao;
  private final ItemDAO itemDao;
  private final FavoriteDAO favoriteDao;
  private final ConnectionProvider connectionProvider;
  private final MediaDAO mediaDao;
  private final ItemMediaDAO itemMediaDao;
  private final ListingSubmissionDAO listingSubmissionDao;
  private final ItemDetailsDAO itemDetailsDao;
  private final ListingContactDAO listingContactDao;
  private final Map<Long, Auction> auctionCache = new ConcurrentHashMap<>();

  // CONSTRUCTORS
  /**
   * Khởi tạo service chỉ chạy trong bộ nhớ (giữ tương thích cho các unit test không dùng DB).
   */
  public AuctionServiceImplement() {
    this.auctionDao = null;
    this.bidDao = null;
    this.itemDao = null;
    this.favoriteDao = null;
    this.sessionDao = null;
    this.connectionProvider = null;
    this.mediaDao = null;
    this.itemMediaDao = null;
    this.listingSubmissionDao = null;
    this.itemDetailsDao = null;
    this.listingContactDao = null;
  }

  /**
   * Khởi tạo service gắn với AuctionDAO và BidDAO
   * (giữ tương thích cho test cũ chưa truyền ItemDAO).
   *
   * @param auctionDao DAO quản lý phiên đấu giá
   * @param bidDao DAO quản lý lượt đặt giá
   */
  public AuctionServiceImplement(AuctionDAO auctionDao, BidDAO bidDao) {
    this.auctionDao = Objects.requireNonNull(auctionDao, "auctionDao");
    this.bidDao = Objects.requireNonNull(bidDao, "bidDao");
    this.itemDao = null;
    this.favoriteDao = null;
    this.sessionDao = null;
    this.connectionProvider = null;
    this.mediaDao = null;
    this.itemMediaDao = null;
    this.listingSubmissionDao = null;
    this.itemDetailsDao = null;
    this.listingContactDao = null;
  }

  /**
   * Khởi tạo service đầy đủ gắn với tầng lưu trữ SQLite (dùng cho Server và IntegrationTest).
   *
   * @param auctionDao DAO quản lý phiên đấu giá
   * @param bidDao DAO quản lý lượt đặt giá
   * @param itemDao DAO kiểm tra tồn tại, trạng thái active và chủ sở hữu vật phẩm
   */
  public AuctionServiceImplement(AuctionDAO auctionDao, BidDAO bidDao, ItemDAO itemDao) {
    this.auctionDao = Objects.requireNonNull(auctionDao, "auctionDao");
    this.bidDao = Objects.requireNonNull(bidDao, "bidDao");
    this.itemDao = Objects.requireNonNull(itemDao, "itemDao");
    this.favoriteDao = null;
    this.sessionDao = null;
    this.connectionProvider = null;
    this.mediaDao = null;
    this.itemMediaDao = null;
    this.listingSubmissionDao = null;
    this.itemDetailsDao = null;
    this.listingContactDao = null;
  }

  /** Initializes the service with optional session and required favorite persistence. */
  public AuctionServiceImplement(
      AuctionDAO auctionDao,
      BidDAO bidDao,
      ItemDAO itemDao,
      SessionDAO sessionDao,
      FavoriteDAO favoriteDao) {
    this.auctionDao = Objects.requireNonNull(auctionDao, "auctionDao");
    this.bidDao = Objects.requireNonNull(bidDao, "bidDao");
    this.itemDao = Objects.requireNonNull(itemDao, "itemDao");
    this.favoriteDao = Objects.requireNonNull(favoriteDao, "favoriteDao");
    this.sessionDao = sessionDao;
    this.connectionProvider = null;
    this.mediaDao = null;
    this.itemMediaDao = null;
    this.listingSubmissionDao = null;
    this.itemDetailsDao = null;
    this.listingContactDao = null;
  }

  /**
   * Initializes the service with SQLite DAOs including session persistence.
   *
   * @param auctionDao auction persistence DAO
   * @param bidDao bid persistence DAO
   * @param itemDao item persistence DAO
   * @param sessionDao auction session persistence DAO
   */
  public AuctionServiceImplement(
      AuctionDAO auctionDao,
      BidDAO bidDao,
      ItemDAO itemDao,
      SessionDAO sessionDao) {
    this.auctionDao = Objects.requireNonNull(auctionDao, "auctionDao");
    this.bidDao = Objects.requireNonNull(bidDao, "bidDao");
    this.itemDao = Objects.requireNonNull(itemDao, "itemDao");
    this.favoriteDao = null;
    this.sessionDao = Objects.requireNonNull(sessionDao, "sessionDao");
    this.connectionProvider = null;
    this.mediaDao = null;
    this.itemMediaDao = null;
    this.listingSubmissionDao = null;
    this.itemDetailsDao = null;
    this.listingContactDao = null;
  }

  /** Initializes all persistence required by atomic listing creation. */
  public AuctionServiceImplement(
      AuctionDAO auctionDao,
      BidDAO bidDao,
      ItemDAO itemDao,
      SessionDAO sessionDao,
      FavoriteDAO favoriteDao,
      ConnectionProvider connectionProvider,
      MediaDAO mediaDao,
      ItemMediaDAO itemMediaDao,
      ListingSubmissionDAO listingSubmissionDao) {
    this(
        auctionDao,
        bidDao,
        itemDao,
        sessionDao,
        favoriteDao,
        connectionProvider,
        mediaDao,
        itemMediaDao,
        listingSubmissionDao,
        new ItemDetailsDAO(),
        new ListingContactDAO());
  }

  /** Initializes all persistence required by atomic listing creation including details/contact. */
  public AuctionServiceImplement(
      AuctionDAO auctionDao,
      BidDAO bidDao,
      ItemDAO itemDao,
      SessionDAO sessionDao,
      FavoriteDAO favoriteDao,
      ConnectionProvider connectionProvider,
      MediaDAO mediaDao,
      ItemMediaDAO itemMediaDao,
      ListingSubmissionDAO listingSubmissionDao,
      ItemDetailsDAO itemDetailsDao,
      ListingContactDAO listingContactDao) {
    this.auctionDao = Objects.requireNonNull(auctionDao, "auctionDao");
    this.bidDao = Objects.requireNonNull(bidDao, "bidDao");
    this.itemDao = Objects.requireNonNull(itemDao, "itemDao");
    this.sessionDao = Objects.requireNonNull(sessionDao, "sessionDao");
    this.favoriteDao = Objects.requireNonNull(favoriteDao, "favoriteDao");
    this.connectionProvider = Objects.requireNonNull(connectionProvider, "connectionProvider");
    this.mediaDao = Objects.requireNonNull(mediaDao, "mediaDao");
    this.itemMediaDao = Objects.requireNonNull(itemMediaDao, "itemMediaDao");
    this.listingSubmissionDao =
        Objects.requireNonNull(listingSubmissionDao, "listingSubmissionDao");
    this.itemDetailsDao = Objects.requireNonNull(itemDetailsDao, "itemDetailsDao");
    this.listingContactDao = Objects.requireNonNull(listingContactDao, "listingContactDao");
  }

  @Override
  public boolean registerBidCommitListener(BidCommitListener listener) {
    if (listener != null) {
      bidCommitListeners.addIfAbsent(listener);
    }
    return true;
  }

  @Override
  public void startAuction(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    ReentrantLock lock = lockFor(auction.getId());
    lock.lock();

    try {
      if (auction.getStatus() != AuctionStatus.OPEN) {
        throw new IllegalStateException("Auction should be OPEN first");
      }
      Instant now = Instant.now();
      if (now.isBefore(auction.getStartTimeUtc())) {
        throw new IllegalStateException("Auction cannot start yet");
      }
      if (!now.isBefore(auction.getEndTimeUtc())) {
        throw new IllegalStateException("Auction has expired");
      }
      // [SỬA] Ghi DB trước, thành công mới đổi trạng thái trong RAM
      transitionStatus(auction, AuctionStatus.RUNNING);
    } finally {
      lock.unlock();
    }
  }

  @Override
  public void finishAuction(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    ReentrantLock lock = lockFor(auction.getId());
    lock.lock();

    try {
      AuctionStatus status = auction.getStatus();
      boolean expiredOpen =
          status == AuctionStatus.OPEN && !Instant.now().isBefore(auction.getEndTimeUtc());
      if (status != AuctionStatus.RUNNING && !expiredOpen) {
        throw new IllegalStateException("Auction isn't RUNNING");
      }
      // [SỬA] Ghi DB trước, thành công mới đổi trạng thái trong RAM
      transitionStatus(auction, AuctionStatus.FINISHED);
    } finally {
      lock.unlock();
    }
  }

  /**
   * Xác định lượt đặt giá thắng cuộc cao nhất (ưu tiên đặt sớm hơn nếu bằng giá).
   *
   * @param auction phiên đấu giá cần xác định người thắng
   * @return lượt đặt giá thắng cuộc, hoặc {@code null} nếu chưa có lượt đặt nào
   */
  public Bid determineWinner(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    ReentrantLock lock = lockFor(auction.getId());
    lock.lock();

    try {
      return auction.getBids().stream()
          .min(BidDAO.highestBidOrder())
          .orElse(null);
    } finally {
      lock.unlock();
    }
  }

  /**
   * Hủy phiên đấu giá nếu phiên chưa ở trạng thái FINISHED.
   *
   * @param auction phiên đấu giá cần hủy
   */
  public void cancelAuction(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    ReentrantLock lock = lockFor(auction.getId());
    lock.lock();

    try {
      if (auction.getStatus() == AuctionStatus.FINISHED) {
        throw new IllegalStateException("Cannot cancel completed auction");
      }
      // [SỬA] Ghi DB trước, thành công mới đổi trạng thái trong RAM
      transitionStatus(auction, AuctionStatus.CANCELED);
    } finally {
      lock.unlock();
    }
  }

  @Override
  public Long getCurrentPrice(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    ReentrantLock lock = lockFor(auction.getId());
    lock.lock();

    try {
      if (auction.getBids().isEmpty()) {
        return auction.getStartingPrice();
      }
      return auction.getBids().get(auction.getBids().size() - 1).getAmount();
    } finally {
      lock.unlock();
    }
  }

  @Override
  public Bid getHighestBid(Auction auction) {
    return determineWinner(auction);
  }

  @Override
  public long calculateMinimumIncrement(Auction auction) {
    long currentPrice = getCurrentPrice(auction);
    long increment = currentPrice / 100;
    if (currentPrice % 100 != 0) {
      increment++;
    }
    return Math.max(1L, increment);
  }

  // VALIDATIONS
  private boolean isValidBid(Bid bid, Auction auction) {
    long currentPrice = getCurrentPrice(auction);
    long increment = calculateMinimumIncrement(auction);
    if (currentPrice > Long.MAX_VALUE - increment) {
      return false;
    }
    long minimumBid = currentPrice + increment;
    return bid.getAmount() >= minimumBid;
  }

  private void validateStatus(Auction auction) throws AuctionClosedException {
    if (auction.getStatus() != AuctionStatus.RUNNING) {
      throw new AuctionClosedException("Auction is not running");
    }
  }

  private void validateAuctionTime(Auction auction) throws AuctionClosedException {
    Instant now = Instant.now();
    if (now.isBefore(auction.getStartTimeUtc())) {
      throw new AuctionClosedException("Auction has not started");
    }
    if (!now.isBefore(auction.getEndTimeUtc())) {
      throw new AuctionClosedException("Auction has expired");
    }
  }

  private void validateBidAuction(Auction auction, Bid bid) throws InvalidBidException {
    if (!bid.getAuctionId().equals(auction.getId())) {
      throw new InvalidBidException("Bid does not belong to this auction");
    }
  }

  private void validateSellerBid(Auction auction, Bid bid) throws InvalidBidException {
    if (bid.getBidderId().equals(auction.getSellerId())) {
      throw new InvalidBidException("Seller cannot bid on own auction");
    }
  }

  private void validateBidIncrement(Auction auction, Bid bid) throws InvalidBidException {
    if (!isValidBid(bid, auction)) {
      throw new InvalidBidException("Bid amount must satisfy minimum increment rule");
    }
  }

  /**
   * Kiểm tra toàn bộ điều kiện hợp lệ của một lượt đặt giá trước khi ghi nhận.
   *
   * @param auction phiên đấu giá mục tiêu
   * @param bid lượt đặt giá cần kiểm tra
   * @throws InvalidBidException nếu lượt đặt sai phiên, do người bán đặt hoặc không đủ bước giá
   * @throws AuctionClosedException nếu phiên không đang chạy hoặc ngoài khung thời gian đấu giá
   */
  public void validateBid(Auction auction, Bid bid)
      throws InvalidBidException, AuctionClosedException {
    validateStatus(auction);
    validateAuctionTime(auction);
    validateBidAuction(auction, bid);
    validateSellerBid(auction, bid);
    validateBidIncrement(auction, bid);
  }

  /**
   * Lấy toàn bộ danh sách phiên đấu giá từ cơ sở dữ liệu, đồng bộ qua {@code auctionCache}
   * và nạp đầy đủ lịch sử đặt giá.
   *
   * @return danh sách {@code Auction} hiện có (trả về danh sách rỗng nếu chưa có phiên nào)
   * @throws IllegalStateException nếu truy vấn cơ sở dữ liệu thất bại
   */
  @Override
  public List<Auction> getAllAuctions() {
    if (auctionDao == null) {
      // Nếu service đang chạy chế độ in-memory (test đơn vị không có SQLite),
      // trả về danh sách từ map lưu trong RAM (ví dụ: new ArrayList<>(auctions.values())).
      return new ArrayList<>(auctionCache.values());
    }

    try {
      List<Auction> persistedAuctions = auctionDao.findAll();
      List<Auction> result = new ArrayList<>(persistedAuctions.size());

      for (Auction persisted : persistedAuctions) {
        if (persisted == null || persisted.getId() == null) {
          continue;
        }
        result.add(resolveCachedAuction(persisted));
      }
      return result;

    } catch (SQLException e) {
      throw new IllegalStateException("Failed to load auction list from database", e);
    }
  }

  @Override
  public List<SellerInventoryItem> listSellerInventory(long ownerId) {
    if (ownerId <= 0) {
      throw new IllegalArgumentException("Owner ID must be positive");
    }
    if (itemDao == null || auctionDao == null) {
      throw new IllegalStateException("Seller inventory persistence is not configured");
    }

    try {
      List<Item> items = itemDao.findByOwnerId(ownerId);
      if (items.isEmpty()) {
        return List.of();
      }

      Map<Long, List<Auction>> auctionsByItem = new HashMap<>();
      for (Auction auction : auctionDao.findBySellerId(ownerId)) {
        if (Objects.equals(auction.getSellerId(), ownerId)) {
          auctionsByItem.computeIfAbsent(auction.getItemId(), ignored -> new ArrayList<>())
              .add(auction);
        }
      }
      return items.stream()
          .map(item -> new SellerInventoryItem(
              item, auctionsByItem.getOrDefault(item.getId(), List.of())))
          .toList();
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to load seller inventory", e);
    }
  }

  @Override
  public boolean addFavorite(long userId, long itemId) {
    if (favoriteDao == null) {
      throw new IllegalStateException("Favorite persistence is not configured");
    }
    try {
      return favoriteDao.addFavorite(userId, itemId);
    } catch (FavoriteDAO.ItemNotFoundException e) {
      throw new ItemNotFoundException(itemId);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to add favorite", e);
    }
  }

  @Override
  public boolean removeFavorite(long userId, long itemId) {
    if (favoriteDao == null) {
      throw new IllegalStateException("Favorite persistence is not configured");
    }
    try {
      return favoriteDao.removeFavorite(userId, itemId);
    } catch (FavoriteDAO.ItemNotFoundException e) {
      throw new ItemNotFoundException(itemId);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to remove favorite", e);
    }
  }

  @Override
  public List<FavoriteEntry> listFavorites(long userId) {
    if (favoriteDao == null) {
      throw new IllegalStateException("Favorite persistence is not configured");
    }
    try {
      return favoriteDao.findFavoritesByUserId(userId).stream()
          .map(favorite -> new FavoriteEntry(
              favorite.item(), favorite.favoritedAtUtc()))
          .toList();
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to list favorites", e);
    }
  }

  @Override
  public boolean addSessionFavorite(long userId, long sessionId) {
    requireSessionFavoriteDependencies(userId, sessionId);
    try {
      sessionDao.findById(sessionId)
          .filter(SessionDAO.AuctionSession::isPubliclyVisible)
          .orElseThrow(() -> new SessionNotFoundException(sessionId));
      return favoriteDao.addSessionFavorite(userId, sessionId);
    } catch (FavoriteDAO.SessionNotFoundException e) {
      throw new SessionNotFoundException(sessionId);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to add session favorite", e);
    }
  }

  @Override
  public boolean removeSessionFavorite(long userId, long sessionId) {
    requireSessionFavoriteDependencies(userId, sessionId);
    try {
      if (sessionDao.findById(sessionId).isEmpty()) {
        throw new SessionNotFoundException(sessionId);
      }
      return favoriteDao.removeSessionFavorite(userId, sessionId);
    } catch (FavoriteDAO.SessionNotFoundException e) {
      throw new SessionNotFoundException(sessionId);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to remove session favorite", e);
    }
  }

  @Override
  public List<SessionFavoriteEntry> listSessionFavorites(long userId) {
    if (favoriteDao == null) {
      throw new IllegalStateException("Session favorite persistence is not configured");
    }
    if (userId <= 0) {
      throw new IllegalArgumentException("User ID must be positive");
    }
    try {
      return favoriteDao.findSessionFavoritesByUserId(userId).stream()
          .filter(favorite -> favorite.session() != null
              && favorite.session().id() != null
              && favorite.session().isPubliclyVisible())
          .map(favorite -> new SessionFavoriteEntry(
              favorite.session(), favorite.favoritedAtUtc()))
          .toList();
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to list session favorites", e);
    }
  }

  private void requireSessionFavoriteDependencies(long userId, long sessionId) {
    if (favoriteDao == null) {
      throw new IllegalStateException("Session favorite persistence is not configured");
    }
    if (sessionDao == null) {
      throw new IllegalStateException("Auction session persistence is not configured");
    }
    if (userId <= 0 || sessionId <= 0) {
      throw new IllegalArgumentException("User and session IDs must be positive");
    }
  }

  @Override
  public List<WonLotEntry> listWonLots(long bidderId) {
    if (bidderId <= 0) {
      throw new IllegalArgumentException("Bidder ID must be positive");
    }
    if (auctionDao == null) {
      throw new IllegalStateException("Won-lot persistence is not configured");
    }

    try {
      return auctionDao.findWonLotsByBidderId(bidderId).stream()
          .map(wonLot -> new WonLotEntry(
              wonLot.auction(),
              wonLot.item(),
              wonLot.winningBid().getAmount(),
              wonLot.winningBid().getTimestamp()))
          .toList();
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to load won lots", e);
    }
  }

  /**
   * Tìm thông tin sản phẩm theo mã định danh để phục vụ hiển thị danh sách phiên đấu giá.
   *
   * @param itemId mã định danh của sản phẩm
   * @return đối tượng {@code Item} tìm thấy,
   *     hoặc {@code null} nếu mã không hợp lệ hoặc không tồn tại
   * @throws IllegalStateException nếu truy vấn cơ sở dữ liệu thất bại
   */
  @Override
  public Item findItem(Long itemId) {
    if (itemId == null || itemId <= 0 || itemDao == null) {
      return null;
    }

    try {
      return itemDao.findById(itemId).orElse(null);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to load item " + itemId, e);
    }
  }

  @Override
  public Long findCoverMediaId(Long itemId) {
    if (itemId == null || itemId <= 0) {
      throw new IllegalArgumentException("itemId must be positive");
    }
    if (itemMediaDao == null) {
      return null;
    }

    try {
      return itemMediaDao.findCoverReference(itemId)
          .map(ItemMediaDAO.GalleryReference::mediaId)
          .orElse(null);
    } catch (SQLException e) {
      throw new IllegalStateException("Could not retrieve item cover media", e);
    }
  }

  @Override
  public Item createItem(Item item) {
    Objects.requireNonNull(item, "item");
    if (item.getId() != null) {
      throw new IllegalArgumentException("New item must NOT have a pre-assigned ID.");
    }
    if (itemDao == null) {
      throw new IllegalStateException("ItemDAO is NOT configured.");
    }

    try {
      itemDao.createItem(item);
      return item;
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to create item: " + e.getMessage(), e);
    }
  }

  @Override
  public Item updateItem(long ownerId, long itemId, ItemUpdate update) {
    if (ownerId <= 0 || itemId <= 0) {
      throw new IllegalArgumentException("Owner and item IDs must be positive.");
    }
    if (update == null) {
      throw new IllegalArgumentException("Item update is required.");
    }
    if (update.category() == null) {
      throw new IllegalArgumentException("category must not be null.");
    }
    if (itemDao == null) {
      throw new IllegalStateException("ItemDAO is NOT configured.");
    }

    String name = requiredTrimmed(update.name(), "name", 160);
    String description = optionalTrimmed(update.description(), "description", 4_000);
    String location = optionalTrimmed(update.location(), "location", 250);
    String imagePath = optionalTrimmed(update.imagePath(), "imagePath", 1_000);
    String ownerName = requiredTrimmed(update.ownerName(), "ownerName", 160);
    String ownerEmail = requiredTrimmed(update.ownerEmail(), "ownerEmail", 254);
    String ownerPhone = requiredTrimmed(update.ownerPhone(), "ownerPhone", 32);
    Item candidate = ItemFactory.createItem(
        itemId,
        name,
        ownerId,
        description,
        update.category(),
        Instant.now(),
        true,
        location,
        imagePath);
    candidate.setOwnerName(ownerName);
    candidate.setOwnerEmail(ownerEmail);
    candidate.setOwnerPhone(ownerPhone);

    try {
      return requireMutationSuccess(
          itemDao.updateOwnedItem(ownerId, itemId, candidate), itemId);
    } catch (SQLException e) {
      if (isSqliteBusy(e)) {
        throw new ServerBusyException("Item update remained busy after SQLite contention.", e);
      }
      if (isConstraintFailure(e)) {
        throw new ItemConflictException("Item modification violates auction integrity.");
      }
      throw new IllegalStateException("Failed to update item: " + e.getMessage(), e);
    }
  }

  @Override
  public Item deleteItem(long ownerId, long itemId) {
    if (ownerId <= 0 || itemId <= 0) {
      throw new IllegalArgumentException("Owner and item IDs must be positive.");
    }
    if (itemDao == null) {
      throw new IllegalStateException("ItemDAO is NOT configured.");
    }

    try {
      return requireMutationSuccess(itemDao.deactivateOwnedItem(ownerId, itemId), itemId);
    } catch (SQLException e) {
      if (isSqliteBusy(e)) {
        throw new ServerBusyException("Item deletion remained busy after SQLite contention.", e);
      }
      if (isConstraintFailure(e)) {
        throw new ItemConflictException("Item deletion violates auction integrity.");
      }
      throw new IllegalStateException("Failed to delete item: " + e.getMessage(), e);
    }
  }

  private static Item requireMutationSuccess(
      ItemDAO.GuardedMutation result, long itemId) {
    if (result == null || result.status() == null) {
      throw new IllegalStateException("Item mutation returned no result.");
    }
    return switch (result.status()) {
      case SUCCESS -> {
        if (result.item() == null) {
          throw new IllegalStateException("Item mutation succeeded without an item.");
        }
        yield result.item();
      }
      case NOT_FOUND -> throw new ItemNotFoundException(itemId);
      case FORBIDDEN -> throw new SecurityException(
          result.message() == null
              ? "Seller does not own item: " + itemId
              : result.message());
      case CONFLICT -> throw new ItemConflictException(
          result.message() == null
              ? "Item mutation conflicts with existing data."
              : result.message());
    };
  }

  private static boolean isConstraintFailure(SQLException failure) {
    for (SQLException current = failure; current != null; current = current.getNextException()) {
      String message = current.getMessage();
      if (message == null) {
        continue;
      }
      String lower = message.toLowerCase(java.util.Locale.ROOT);
      if (lower.contains("constraint failed")
          || lower.contains("constraint violation")
          || lower.contains("item category conflicts")) {
        return true;
      }
    }
    return false;
  }

  @Override
  public ListingResult createListing(long sellerId, ListingCommand command) {
    if (connectionProvider == null
        || mediaDao == null
        || itemMediaDao == null
        || listingSubmissionDao == null) {
      throw new IllegalStateException("Atomic listing persistence is not configured");
    }
    ListingCommand normalized = normalizeListingCommand(sellerId, command);
    String fingerprint = fingerprint(normalized);
    boolean legacyFallbackEligible =
        command.details() == null && command.contact() == null;

    Long sessionId = normalized.sessionId();
    ReentrantLock sessionLock = sessionId == null
        ? null
        : sessionLocks.computeIfAbsent(sessionId, ignored -> new ReentrantLock());
    if (sessionLock != null) {
      sessionLock.lock();
    }
    try {
      SQLException lastBusyFailure = null;
      for (int attempt = 0; attempt < 3; attempt++) {
        try {
          return createListingAttempt(
              sellerId, normalized, fingerprint, legacyFallbackEligible);
        } catch (SQLException failure) {
          if (!isSqliteBusy(failure)) {
            throw new IllegalStateException("Atomic listing creation failed.", failure);
          }
          if (attempt == 2) {
            throw new ServerBusyException(
                "Listing creation remained busy after SQLite contention.", failure);
          }
          lastBusyFailure = failure;
          try {
            Thread.sleep(25L * (attempt + 1));
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                "Atomic listing creation was interrupted.", interrupted);
          }
        }
      }
      throw new IllegalStateException("Atomic listing creation failed.", lastBusyFailure);
    } finally {
      if (sessionLock != null) {
        sessionLock.unlock();
      }
    }
  }

  private ListingResult createListingAttempt(
      long sellerId,
      ListingCommand command,
      String fingerprint,
      boolean legacyFallbackEligible) throws SQLException {
    try (Connection connection = connectionProvider.getConnection()) {
      connection.setAutoCommit(false);
      boolean committed = false;
      try {
        String now = Instant.now().toString();
        boolean claimed = listingSubmissionDao.insertClaim(
            connection,
            sellerId,
            command.submissionId(),
            fingerprint,
            now);

        if (!claimed) {
          ListingSubmissionDAO.SubmissionRecord existing =
              listingSubmissionDao.find(connection, sellerId, command.submissionId())
                  .orElseThrow(() -> new SQLException("Listing submission claim disappeared"));
          if (!matchesFingerprint(existing.payloadSha256(), fingerprint)) {
            if (!legacyFallbackEligible
                || command.details() != null
                || command.contact() != null
                || !matchesFingerprint(
                    existing.payloadSha256(), legacyFingerprint(command))) {
              throw new ListingConflictException();
            }
          }
          if (existing.itemId() == null || existing.auctionId() == null) {
            throw new SQLException("Committed listing submission is incomplete");
          }
          final Item item = itemDao.findById(connection, existing.itemId())
              .orElseThrow(() -> new SQLException("Listing item is missing"));
          Auction auction = auctionDao.findById(connection, existing.auctionId())
              .orElseThrow(() -> new SQLException("Listing auction is missing"));
          auction.loadBidHistory(bidDao.findByAuctionId(connection, existing.auctionId()));
          connection.commit();
          committed = true;
          return cacheListing(command.submissionId(), item, auction);
        }

        validateSessionForListing(connection, sellerId, command);
        if (!mediaDao.areReadyAndOwnedBy(connection, sellerId, command.mediaIds())) {
          throw new IllegalArgumentException(
              "Every gallery image must be READY and owned by the authenticated seller.");
        }

        Item item = ItemFactory.createItem(
            null,
            command.name(),
            sellerId,
            command.description(),
            command.category(),
            Instant.now(),
            true,
            command.location(),
            null);
        if (command.contact() != null) {
          item.setOwnerName(command.contact().fullName());
          item.setOwnerEmail(command.contact().email());
          item.setOwnerPhone(command.contact().phone());
        }
        long itemId = itemDao.insert(connection, item);
        if (command.details() != null && itemDetailsDao != null) {
          itemDetailsDao.insert(connection, itemId, command.details());
        }
        itemMediaDao.insertOrderedGallery(
            connection, itemId, command.mediaIds(), command.coverMediaId());

        Auction auction = new Auction(
            null,
            itemId,
            sellerId,
            command.startingPrice(),
            command.startTimeUtc(),
            command.endTimeUtc(),
            AuctionStatus.OPEN,
            command.sessionId());
        long auctionId = auctionDao.insert(connection, auction, command.sessionId());
        if (command.contact() != null && listingContactDao != null) {
          listingContactDao.insert(connection, auctionId, command.contact());
        }
        listingSubmissionDao.complete(
            connection,
            sellerId,
            command.submissionId(),
            itemId,
            auctionId);

        connection.commit();
        committed = true;
        item.setItemId(itemId);
        auction.setSessionId(command.sessionId());
        auction.assignGeneratedId(auctionId);
        return cacheListing(command.submissionId(), item, auction);
      } catch (SQLException | RuntimeException failure) {
        if (!committed) {
          rollback(connection, failure);
        }
        throw failure;
      }
    }
  }

  private ListingResult cacheListing(String submissionId, Item item, Auction auction) {
    ReentrantLock lock = lockFor(auction.getId());
    lock.lock();
    try {
      Auction existing = auctionCache.putIfAbsent(auction.getId(), auction);
      Auction managed = existing == null ? auction : existing;
      return new ListingResult(submissionId, item, managed);
    } finally {
      lock.unlock();
    }
  }

  private void validateSessionForListing(
      Connection connection, long sellerId, ListingCommand command) throws SQLException {
    if (sellerId <= 0) {
      throw new IllegalArgumentException("Authenticated seller ID must be positive.");
    }
    if (command.sessionId() == null) {
      if (!command.endTimeUtc().isAfter(command.startTimeUtc())) {
        throw new IllegalArgumentException("endTimeUtc must be after startTimeUtc");
      }
      return;
    }
    if (sessionDao == null) {
      throw new IllegalStateException("SessionDAO is not configured.");
    }
    SessionDAO.AuctionSession session = sessionDao.findById(connection, command.sessionId())
        .orElseThrow(() -> new IllegalArgumentException("Auction session was not found."));
    if (!"OPEN".equalsIgnoreCase(session.status())) {
      throw new IllegalStateException("Auction session is not open.");
    }
    Instant now = Instant.now();
    if (!now.isBefore(session.submissionDeadlineUtc())
        || !now.isBefore(session.startTimeUtc())) {
      throw new IllegalStateException("Auction session submission deadline has passed.");
    }
    if (!session.category().equalsIgnoreCase(command.category().name())) {
      throw new IllegalArgumentException("Item category does not match auction session.");
    }
    if (!session.startTimeUtc().equals(command.startTimeUtc())
        || !session.endTimeUtc().equals(command.endTimeUtc())) {
      throw new IllegalArgumentException("Auction schedule must match auction session.");
    }
    int capacity = session.maxLots() == null ? DEFAULT_MAX_LOTS : session.maxLots();
    if (auctionDao.countBySessionId(connection, command.sessionId()) >= capacity) {
      throw new IllegalStateException("Auction session is full.");
    }
  }

  private static ListingCommand normalizeListingCommand(long sellerId, ListingCommand command) {
    if (sellerId <= 0 || command == null) {
      throw new IllegalArgumentException("Authenticated seller and listing are required.");
    }
    String submissionId;
    try {
      UUID parsed = UUID.fromString(command.submissionId());
      submissionId = parsed.toString();
      if (!submissionId.equalsIgnoreCase(command.submissionId())) {
        throw new IllegalArgumentException("submissionId must be a UUID.");
      }
    } catch (NullPointerException | IllegalArgumentException invalidId) {
      throw new IllegalArgumentException("submissionId must be a UUID.", invalidId);
    }
    final String name = requiredTrimmed(command.name(), "name", 160);
    final String description = optionalTrimmed(command.description(), "description", 4_000);
    final String location = optionalTrimmed(command.location(), "location", 250);
    if (command.category() == null
        || command.mediaIds() == null
        || command.mediaIds().size() < 3
        || command.mediaIds().size() > 6
        || command.startTimeUtc() == null
        || command.endTimeUtc() == null
        || command.startingPrice() < 0
        || (command.sessionId() != null && command.sessionId() <= 0)
        || !command.endTimeUtc().isAfter(command.startTimeUtc())) {
      throw new IllegalArgumentException("Listing fields are invalid.");
    }
    Set<Long> uniqueMediaIds = new HashSet<>();
    for (Long mediaId : command.mediaIds()) {
      if (mediaId == null || mediaId <= 0 || !uniqueMediaIds.add(mediaId)) {
        throw new IllegalArgumentException("Gallery media IDs must be unique positive IDs.");
      }
    }
    if (!uniqueMediaIds.contains(command.coverMediaId())) {
      throw new IllegalArgumentException("Cover media ID must be in the gallery.");
    }
    ItemDetails normalizedDetails = normalizeItemDetails(command.details());
    ListingContact normalizedContact = normalizeListingContact(command.contact());
    return new ListingCommand(
        submissionId,
        name,
        description,
        command.category(),
        location,
        command.mediaIds(),
        command.coverMediaId(),
        command.startingPrice(),
        command.startTimeUtc(),
        command.endTimeUtc(),
        command.sessionId(),
        normalizedDetails,
        normalizedContact);
  }

  private static ItemDetails normalizeItemDetails(ItemDetails details) {
    if (details == null) {
      return null;
    }
    String categoryDetail = optionalTrimmed(details.categoryDetail(), "categoryDetail", 250);
    String rawSignature = optionalTrimmed(details.signature(), "signature", 32);
    String signature = null;
    if (rawSignature != null) {
      signature = rawSignature.toUpperCase(java.util.Locale.ROOT).replace(' ', '_');
      if (!"SIGNED".equals(signature)
          && !"UNSIGNED".equals(signature)
          && !"NOT_SURE".equals(signature)) {
        throw new IllegalArgumentException(
            "signature must be SIGNED, UNSIGNED, or NOT_SURE.");
      }
    }
    String provenance = optionalTrimmed(details.provenance(), "provenance", 2_000);
    String condition = optionalTrimmed(details.condition(), "condition", 500);
    if (categoryDetail == null && signature == null && provenance == null && condition == null) {
      return null;
    }
    return new ItemDetails(categoryDetail, signature, provenance, condition);
  }

  private static ListingContact normalizeListingContact(ListingContact contact) {
    if (contact == null) {
      return null;
    }
    final String fullName = requiredTrimmed(contact.fullName(), "fullName", 160);
    String email = requiredTrimmed(contact.email(), "email", 254);
    if (email.length() < 3 || !email.contains("@")) {
      throw new IllegalArgumentException("email is invalid.");
    }
    String countryCode = requiredTrimmed(contact.countryCode(), "countryCode", 5);
    if (countryCode.length() < 2 || !countryCode.startsWith("+")) {
      throw new IllegalArgumentException("countryCode must start with '+' and be 2-5 characters.");
    }
    String phone = requiredTrimmed(contact.phone(), "phone", 15);
    if (phone.length() < 7) {
      throw new IllegalArgumentException("phone must be between 7 and 15 characters.");
    }
    return new ListingContact(fullName, email, countryCode, phone);
  }

  private static String requiredTrimmed(String value, String field, int maxLength) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank.");
    }
    String normalized = value.trim();
    if (normalized.length() > maxLength) {
      throw new IllegalArgumentException(field + " exceeds the maximum length.");
    }
    return normalized;
  }

  private static String optionalTrimmed(String value, String field, int maxLength) {
    if (value == null || value.isBlank()) {
      return null;
    }
    String normalized = value.trim();
    if (normalized.length() > maxLength) {
      throw new IllegalArgumentException(field + " exceeds the maximum length.");
    }
    return normalized;
  }

  private static String fingerprint(ListingCommand command) {
    try {
      java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
      try (java.io.DataOutputStream output = new java.io.DataOutputStream(bytes)) {
        output.writeUTF(command.name());
        writeNullableString(output, command.description());
        output.writeUTF(command.category().name());
        writeNullableString(output, command.location());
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
        output.writeBoolean(command.details() != null);
        if (command.details() != null) {
          writeNullableString(output, command.details().categoryDetail());
          writeNullableString(output, command.details().signature());
          writeNullableString(output, command.details().provenance());
          writeNullableString(output, command.details().condition());
        }
        output.writeBoolean(command.contact() != null);
        if (command.contact() != null) {
          output.writeUTF(command.contact().fullName());
          output.writeUTF(command.contact().email());
          output.writeUTF(command.contact().countryCode());
          output.writeUTF(command.contact().phone());
        }
      }
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
      return java.util.HexFormat.of().formatHex(digest);
    } catch (java.io.IOException | NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("Unable to fingerprint listing.", impossible);
    }
  }

  /**
   * Computes the fingerprint emitted before item details and contact were added, reproducing the
   * legacy byte stream exactly so older submissions can still be replayed.
   */
  private static String legacyFingerprint(ListingCommand command) {
    try {
      java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
      try (java.io.DataOutputStream output = new java.io.DataOutputStream(bytes)) {
        output.writeUTF(command.name());
        writeNullableString(output, command.description());
        output.writeUTF(command.category().name());
        writeNullableString(output, command.location());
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
      return java.util.HexFormat.of().formatHex(digest);
    } catch (java.io.IOException | NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("Unable to fingerprint listing.", impossible);
    }
  }

  private static boolean matchesFingerprint(String stored, String candidate) {
    if (stored == null || candidate == null) {
      return false;
    }
    return MessageDigest.isEqual(
        stored.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
        candidate.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
  }

  private static void writeNullableString(
      java.io.DataOutputStream output, String value) throws java.io.IOException {
    output.writeBoolean(value != null);
    if (value != null) {
      output.writeUTF(value);
    }
  }

  private static boolean isSqliteBusy(SQLException failure) {
    return SqliteTransactionSupport.isBusy(failure);
  }

  private static void rollback(Connection connection, Throwable failure) {
    try {
      connection.rollback();
    } catch (SQLException rollbackFailure) {
      failure.addSuppressed(rollbackFailure);
    }
  }

  @Override
  public void createAuction(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    if (!auction.getEndTimeUtc().isAfter(auction.getStartTimeUtc())) {
      throw new IllegalArgumentException("endTimeUtc must be after startTimeUtc");
    }
    if (auctionDao == null) {
      throw new IllegalStateException("AuctionDAO is not configured.");
    }

    Long sessionId = auction.getSessionId();
    ReentrantLock sessionLock = (sessionId == null)
        ? null
        : sessionLocks.computeIfAbsent(sessionId, id -> new ReentrantLock());
    if (sessionLock != null) {
      sessionLock.lock();
    }

    try {
      long generatedId = auctionDao.executeInImmediateTransaction(
          "Auction creation",
          connection -> {
            Item item = validateItemForAuction(connection, auction);
            if (sessionId != null) {
              validateSessionForAuction(connection, auction, item, sessionId);
            }
            return auctionDao.insert(connection, auction, sessionId);
          });
      auction.setSessionId(sessionId);
      auction.assignGeneratedId(generatedId);
      auctionCache.put(auction.getId(), auction);
      lockFor(auction.getId());
    } catch (SQLException e) {
      if (isSqliteBusy(e)) {
        throw new ServerBusyException(
            "Auction creation remained busy after SQLite contention.", e);
      }
      throw new IllegalStateException("Failed to create auction: " + e.getMessage(), e);
    } finally {
      if (sessionLock != null) {
        sessionLock.unlock();
      }
    }
  }

  @Override
  public Auction findAuction(Long auctionId) {
    if (auctionId == null || auctionId <= 0) {
      return null;
    }
    Auction cached = auctionCache.get(auctionId);
    if (cached != null) {
      return cached;
    }
    if (auctionDao == null || bidDao == null) {
      return null;
    }

    ReentrantLock lock = lockFor(auctionId);
    lock.lock();
    try {
      Auction existing = auctionCache.get(auctionId);
      if (existing != null) {
        return existing;
      }
      Optional<Auction> loadedOpt = auctionDao.findById(auctionId);
      if (loadedOpt.isEmpty()) {
        return null;
      }

      Auction loaded = loadedOpt.get();
      List<Bid> history = bidDao.findByAuctionId(auctionId);
      loaded.loadBidHistory(history);
      auctionCache.put(auctionId, loaded);

      return loaded;

    } catch (SQLException e) {
      throw new IllegalStateException("Failed to load auction: " + auctionId, e);
    } finally {
      lock.unlock();
    }
  }

  @Override
  public boolean placeBid(Auction auction, Bid bid)
      throws InvalidBidException, AuctionClosedException {
    Objects.requireNonNull(auction, "auction");
    Objects.requireNonNull(bid, "bid");

    Long auctionId = auction.getId();
    ReentrantLock lock = lockFor(auctionId);
    lock.lock();
    try {
      validateBid(auction, bid);
      if (bidDao != null) {
        bidDao.createBid(bid);
      }
      recordPersistedBid(auction, bid);
      // Chụp snapshot giá ngay tại thời điểm commit và xếp vào hàng đợi FIFO trong lock
      long committedPrice = bid.getAmount();
      eventQueueFor(auctionId).queue.add(new CommittedBidEvent(auction, bid, committedPrice));
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to persist bid: " + e.getMessage(), e);
    } finally {
      lock.unlock();
    }

    // Phát sự kiện tuần tự NGOÀI business lock
    drainPendingEvents(auctionId);
    return true;
  }

  @Override
  public void recordPersistedBid(Auction auction, Bid bid) {
    auction.addBid(bid);
  }

  @Override
  public void publishBidAccepted(Auction auction, Bid bid) {
    auction.notifyObservers(bid);
  }

  private Item validateItemForAuction(Connection connection, Auction auction)
      throws SQLException {
    if (itemDao == null) {
      return null;
    }
    Item item = itemDao.findById(connection, auction.getItemId()).orElseThrow(() ->
        new IllegalArgumentException("Item not found: " + auction.getItemId()));

    if (!item.isActive()) {
      throw new IllegalStateException("Item is inactive: " + item.getId());
    }
    if (!Objects.equals(item.getOwnerId(), auction.getSellerId())) {
      throw new SecurityException("Seller does not own item: " + item.getId());
    }
    return item;
  }

  @Override
  public List<SessionDAO.AuctionSession> getAllSessions() {
    if (sessionDao == null) {
      return List.of();
    }
    try {
      return sessionDao.findAll();
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to load auction sessions", e);
    }
  }

  @Override
  public Long createAuctionSession(SessionDAO.AuctionSession session) {
    Objects.requireNonNull(session, "session");
    if (sessionDao == null) {
      throw new IllegalStateException("SessionDAO is not configured.");
    }
    try {
      return sessionDao.createSession(session);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to create auction session: " + e.getMessage(), e);
    }
  }

  @Override
  public Map<Long, Integer> getSessionLotCounts() {
    if (auctionDao == null) {
      return Map.of();
    }
    try {
      return auctionDao.countLotsBySession();
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to count session lots", e);
    }
  }

  private void validateSessionForAuction(
      Connection connection, Auction auction, Item item, long sessionId)
      throws SQLException {
    if (sessionDao == null) {
      throw new IllegalStateException("SessionDAO is not configured.");
    }
    if (auction.getStatus() != AuctionStatus.OPEN) {
      throw new IllegalArgumentException("Session auctions must start OPEN");
    }

    SessionDAO.AuctionSession session = sessionDao.findById(connection, sessionId)
        .orElseThrow(() -> new IllegalArgumentException(
            "Auction session not found: " + sessionId));

    if (!"OPEN".equalsIgnoreCase(session.status())) {
      throw new IllegalStateException("Auction session is not open: " + sessionId);
    }
    Instant now = Instant.now();
    if (!now.isBefore(session.submissionDeadlineUtc())
        || !now.isBefore(session.startTimeUtc())) {
      throw new IllegalStateException(
          "Submission deadline has passed for session: " + sessionId);
    }
    if (item != null
        && (item.getCategory() == null
        || !session.category().equalsIgnoreCase(item.getCategory().name()))) {
      throw new IllegalArgumentException(
          "Item category does not match session category: " + session.category());
    }
    if (!Objects.equals(auction.getStartTimeUtc(), session.startTimeUtc())
        || !Objects.equals(auction.getEndTimeUtc(), session.endTimeUtc())) {
      throw new IllegalArgumentException(
          "Auction schedule must match session schedule");
    }

    int maxLots = (session.maxLots() == null) ? DEFAULT_MAX_LOTS : session.maxLots();
    if (auctionDao.countBySessionId(connection, sessionId) >= maxLots) {
      throw new IllegalStateException("Auction session is full: " + sessionId);
    }
  }

  private void drainPendingEvents(Long auctionId) {
    AuctionEventQueue eventQueue = eventQueueFor(auctionId);
    while (true) {
      if (!eventQueue.draining.compareAndSet(false, true)) {
        return;
      }

      try {
        CommittedBidEvent event;
        while ((event = eventQueue.queue.poll()) != null) {
          dispatchCommittedBid(event);
        }
      } finally {
        eventQueue.draining.set(false);
      }
      if (eventQueue.queue.isEmpty()) {
        return;
      }
    }
  }

  private void dispatchCommittedBid(CommittedBidEvent event) {
    try {
      publishBidAccepted(event.auction, event.bid);
    } catch (RuntimeException ignored) {
      // Không để lỗi từ một observer làm chặn các listener khác trong hàng đợi
    }
    for (BidCommitListener listener : bidCommitListeners) {
      try {
        listener.onBidCommitted(event.auction, event.bid, event.committedPrice);
      } catch (RuntimeException ignored) {
        // Cô lập lỗi giữa các listener
      }
    }
  }

  private ReentrantLock lockFor(Long auctionId) {
    if (auctionId == null) {
      return fallbackLock;
    }
    return auctionLocks.computeIfAbsent(auctionId, id -> new ReentrantLock());
  }

  /**
   * Lấy phiên đấu giá từ {@code auctionCache} nếu đã tồn tại; ngược lại nạp lịch sử đặt giá
   * trong per-auction lock rồi lưu vào cache để dùng chung với {@code findAuction}
   * và {@code placeBid}.
   *
   * @param persisted bản ghi phiên đấu giá vừa đọc từ cơ sở dữ liệu
   * @return instance {@code Auction} dùng chung trong bộ nhớ
   * @throws SQLException nếu truy vấn bảng {@code BIDS} thất bại
   */
  private Auction resolveCachedAuction(Auction persisted) throws SQLException {
    Long auctionId = persisted.getId();
    Auction cached = auctionCache.get(auctionId);
    if (cached != null) {
      return cached;
    }

    ReentrantLock lock = lockFor(auctionId);
    lock.lock();
    try {
      Auction existing = auctionCache.get(auctionId);
      if (existing != null) {
        return existing;
      }
      if (bidDao != null) {
        List<Bid> history = bidDao.findByAuctionId(auctionId);
        persisted.loadBidHistory(history);
      }
      auctionCache.put(auctionId, persisted);
      return persisted;
    } finally {
      lock.unlock();
    }
  }

  private AuctionEventQueue eventQueueFor(Long auctionId) {
    if (auctionId == null) {
      return fallbackEventQueue;
    }
    return eventQueues.computeIfAbsent(auctionId, id -> new AuctionEventQueue());
  }

  private void transitionStatus(Auction auction, AuctionStatus targetStatus) {
    if (auctionDao != null && auction.getId() != null) {
      Auction snapshot = new Auction(
          auction.getId(),
          auction.getItemId(),
          auction.getSellerId(),
          auction.getStartingPrice(),
          auction.getStartTimeUtc(),
          auction.getEndTimeUtc(),
          targetStatus,
          auction.getSessionId());
      try {
        auctionDao.updateAuction(snapshot);
      } catch (SQLException e) {
        throw new IllegalStateException("Failed to update auction: " + auction.getId(), e);
      }
    }
    auction.setStatus(targetStatus);
  }

  private static final class AuctionEventQueue {
    private final ConcurrentLinkedQueue<CommittedBidEvent> queue = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean draining = new AtomicBoolean(false);
  }

  private record CommittedBidEvent(Auction auction, Bid bid, long committedPrice) {}
}