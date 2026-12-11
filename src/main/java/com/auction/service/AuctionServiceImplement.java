package com.auction.service;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.enums.AuctionStatus;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.InvalidBidException;
import com.auction.model.Auction;
import com.auction.model.Bid;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/** Triển khai nghiệp vụ đấu giá tích hợp lưu trữ SQLite qua AuctionDAO và BidDAO. */
public class AuctionServiceImplement implements AuctionService {
  private final ReentrantLock bidLock = new ReentrantLock();
  private final AuctionDAO auctionDao;
  private final BidDAO bidDao;
  private final Map<Long, Auction> auctionCache = new ConcurrentHashMap<>();

  // CONSTRUCTORS
  /**
   * Khởi tạo service chỉ chạy trong bộ nhớ (giữ tương thích cho các unit test không dùng DB).
   */
  public AuctionServiceImplement() {
    this.auctionDao = null;
    this.bidDao = null;
  }

  /**
   * Khởi tạo service gắn với tầng lưu trữ SQLite.
   *
   * @param auctionDao DAO quản lý phiên đấu giá
   * @param bidDao DAO quản lý lượt đặt giá
   */
  public AuctionServiceImplement(AuctionDAO auctionDao, BidDAO bidDao) {
    this.auctionDao = Objects.requireNonNull(auctionDao, "auctionDao");
    this.bidDao = Objects.requireNonNull(bidDao, "bidDao");
  }

  public void startAuction(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    bidLock.lock();

    try {
      if (Instant.now().isBefore(auction.getStartTimeUtc())) {
        throw new IllegalStateException("Auction cannot start yet");
      }
      if (auction.getStatus() != AuctionStatus.OPEN) {
        throw new IllegalStateException("Auction should be OPEN first");
      }
      auction.setStatus(AuctionStatus.RUNNING);
      persistAuctionUpdate(auction);
    } finally {
      bidLock.unlock();
    }
  }

  public void finishAuction(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    bidLock.lock();

    try {
      if (auction.getStatus() != AuctionStatus.RUNNING) {
        throw new IllegalStateException("Auction isn't RUNNING");
      }
      auction.setStatus(AuctionStatus.FINISHED);
      persistAuctionUpdate(auction);
    } finally {
      bidLock.unlock();
    }
  }

  public Bid determineWinner(Auction auction) {
    return auction.getBids().stream()
        .max(Comparator.comparing(Bid::getAmount)
            .thenComparing(Bid::getTimestamp, Comparator.reverseOrder()))
        .orElse(null);
  }

  public void cancelAuction(Auction auction) {
    Objects.requireNonNull(auction, "auction");
    bidLock.lock();

    try {
      if (auction.getStatus() == AuctionStatus.FINISHED) {
        throw new IllegalStateException("Cannot cancel completed auction");
      }
      auction.setStatus(AuctionStatus.CANCELED);
      persistAuctionUpdate(auction);
    } finally {
      bidLock.unlock();
    }
  }

  @Override
  public Long getCurrentPrice(Auction auction) {
    if (auction.getBids().isEmpty()) {
      return auction.getStartingPrice();
    }
    return auction.getBids().get(auction.getBids().size() - 1).getAmount();
  }

  @Override
  public Bid getHighestBid(Auction auction) {
    return determineWinner(auction);
  }

  @Override
  public long calculateMinimumIncrement(Auction auction) {
    long currentPrice = getCurrentPrice(auction);
    long increment = (currentPrice + 99) / 100;
    return Math.max(1L, increment);
  }

  private boolean isValidBid(Bid bid, Auction auction) {
    long currentPrice = getCurrentPrice(auction);
    long minimumBid = Math.addExact(currentPrice,calculateMinimumIncrement(auction));
    return (bid.getAmount() >= minimumBid);
  }

  // VALIDATIONS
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

  public void validateBid(Auction auction, Bid bid)
      throws InvalidBidException, AuctionClosedException {
    validateStatus(auction);
    validateAuctionTime(auction);
    validateBidAuction(auction, bid);
    validateSellerBid(auction, bid);
    validateBidIncrement(auction, bid);
  }

  public boolean placeBid(Auction auction, Bid bid)
      throws InvalidBidException, AuctionClosedException {
    Objects.requireNonNull(auction, "auction");
    Objects.requireNonNull(bid, "bid");

    bidLock.lock();
    try {
      validateBid(auction, bid);
      if (bidDao != null) {
        bidDao.createBid(bid);
      }
      recordPersistedBid(auction, bid);
      publishBidAccepted(auction, bid);
      return true;
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to persist bid: " + e.getMessage(), e);
    } finally {
      bidLock.unlock();
    }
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

    bidLock.lock();
    try {
      auctionDao.createAuction(auction);
      auctionCache.put(auction.getId(), auction);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to create auction: " + e.getMessage(), e);
    } finally {
      bidLock.unlock();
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

    bidLock.lock();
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
      bidLock.unlock();
    }
  }

  private void persistAuctionUpdate(Auction auction) {
    if (auctionDao == null || auction.getId() == null) {
      return;
    }
    try {
      auctionDao.updateAuction(auction);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to update auction: " + auction.getId(), e);
    }
  }
}