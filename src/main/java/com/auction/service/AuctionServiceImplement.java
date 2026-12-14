package com.auction.service;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ItemDAO;
import com.auction.enums.AuctionStatus;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.InvalidBidException;
import com.auction.model.Auction;
import com.auction.model.Bid;
import com.auction.model.Item;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/** Triển khai nghiệp vụ đấu giá tích hợp lưu trữ SQLite qua AuctionDAO và BidDAO. */
public class AuctionServiceImplement implements AuctionService {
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
  private final Map<Long, Auction> auctionCache = new ConcurrentHashMap<>();

  // CONSTRUCTORS
  /**
   * Khởi tạo service chỉ chạy trong bộ nhớ (giữ tương thích cho các unit test không dùng DB).
   */
  public AuctionServiceImplement() {
    this.auctionDao = null;
    this.bidDao = null;
    this.itemDao = null;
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
          .max(Comparator.comparing(Bid::getAmount)
              .thenComparing(Bid::getTimestamp, Comparator.reverseOrder()))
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

  @Override
  public void createAuction(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    if (!auction.getEndTimeUtc().isAfter(auction.getStartTimeUtc())) {
      throw new IllegalArgumentException("endTimeUtc must be after startTimeUtc");
    }
    if (auctionDao == null) {
      throw new IllegalStateException("AuctionDAO is not configured.");
    }

    try {
      validateItemForAuction(auction);
      auctionDao.createAuction(auction);
      auctionCache.put(auction.getId(), auction);
      lockFor(auction.getId());
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to create auction: " + e.getMessage(), e);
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

  private void validateItemForAuction(Auction auction) throws SQLException {
    if (itemDao == null) {
      return;
    }
    Item item = itemDao.findById(auction.getItemId()).orElseThrow(() ->
        new IllegalArgumentException("Item not found: " + auction.getItemId()));

    if (!item.isActive()) {
      throw new IllegalStateException("Item is inactive: " + item.getId());
    }
    if (!Objects.equals(item.getOwnerId(), auction.getSellerId())) {
      throw new SecurityException("Seller does not own item: " + item.getId());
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
          targetStatus);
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