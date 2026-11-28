package com.auction.model;

import com.auction.enums.AuctionStatus;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.InvalidBidException;
import com.auction.pattern.Observer;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/** Represents an auction and its in-memory bid history. */
public class Auction {

  private Long id;
  private Long itemId;
  private Long startingPrice;
  private Long sellerId;
  private Instant startTimeUtc;
  private Instant endTimeUtc;
  private final List<Bid> bids = new ArrayList<>();
  private AuctionStatus status;
  private final ReentrantLock bidLock = new ReentrantLock();
  private final List<Observer> observers = new ArrayList<>();
  private final Deque<PendingBidNotification> pendingNotifications =
      new ArrayDeque<>();
  private boolean dispatchingNotifications;

  /**
   * Creates an auction.
   *
   * @param id persisted positive ID, or null for a new auction
   * @param itemId positive ID of the listed item
   * @param sellerId positive ID of the seller
   * @param startingPrice non-negative starting price in VND
   * @param startTimeUtc auction start time
   * @param endTimeUtc auction end time, after the start time
   * @param status auction status
   */
  public Auction(
      Long id,
      Long itemId,
      Long sellerId,
      Long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc,
      AuctionStatus status) {
    if (id != null && id <= 0) {
      throw new IllegalArgumentException("Auction id must be positive");
    }
    this.id = id;
    this.itemId = requirePositive(itemId, "itemId");
    this.sellerId = requirePositive(sellerId, "sellerId");
    this.startingPrice = requireNonNegative(startingPrice, "startingPrice");
    validateTimeRange(startTimeUtc, endTimeUtc);
    this.startTimeUtc = startTimeUtc;
    this.endTimeUtc = endTimeUtc;
    if (status == null) {
      throw new IllegalArgumentException("status must not be null");
    }
    this.status = status;
  }

  /**
   * Returns this auction's ID, or {@code null} if it has not been persisted.
   *
   * @return the auction ID
   */
  public Long getId() {
    bidLock.lock();
    try {
      return id;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Assigns the database-generated ID after successful insertion.
   *
   * @param id positive generated ID
   */
  public void assignGeneratedId(Long id) {
    if (id == null || id <= 0) {
      throw new IllegalArgumentException("Generated auction id must be positive");
    }
    bidLock.lock();
    try {
      if (this.id != null) {
        throw new IllegalStateException("Auction id has already been assigned");
      }
      this.id = id;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Returns the latest accepted bid amount, or the starting price if there
   * are no bids.
   *
   * @return the current auction price
   */
  public Long getCurrentPrice() {
    bidLock.lock();
    try {
      return currentPriceLocked();
    } finally {
      bidLock.unlock();
    }
  }

  private Long currentPriceLocked() {
    if (bids.isEmpty()) {
      return startingPrice;
    }
    return bids.get(bids.size() - 1).getAmount();
  }

  private long calculateMinimumIncrement() {
    long price = currentPriceLocked();
    long increment = price / 100;
    if (price % 100 != 0) {
      increment++;
    }
    return Math.max(1L, increment);
  }

  private boolean isValidBid(Bid bid) {
    long currentPrice = currentPriceLocked();
    long increment = calculateMinimumIncrement();
    if (currentPrice > Long.MAX_VALUE - increment) {
      return false;
    }
    long minimumBid = currentPrice + increment;
    return bid.getAmount() >= minimumBid;
  }

  /**
   * Accepts a valid bid and schedules the registered observers for notification.
   *
   * @param bid bid to place
   * @return {@code true} when the bid is accepted
   * @throws InvalidBidException if the bid is null, belongs to another auction,
   *     is from the seller, or does not meet the minimum increment
   * @throws AuctionClosedException if the auction is not open or running, or
   *     its end time has been reached
   */
  public boolean placeBid(Bid bid)
      throws InvalidBidException, AuctionClosedException {
    boolean shouldDispatchNotifications;
    bidLock.lock();
    try {
      if (bid == null) {
        throw new InvalidBidException("Bid must not be null");
      }
      if (status != AuctionStatus.OPEN && status != AuctionStatus.RUNNING) {
        throw new AuctionClosedException("Auction is not running");
      }
      if (bid.getBidderId().equals(sellerId)) {
        throw new InvalidBidException("Seller cannot bid on own auction");
      }
      if (!bid.getAuctionId().equals(id)) {
        throw new InvalidBidException("Bid does not belong to this auction");
      }
      if (!Instant.now().isBefore(endTimeUtc)) {
        throw new AuctionClosedException("Auction has expired");
      }
      if (!isValidBid(bid)) {
        throw new InvalidBidException(
            "Bid amount must be greater than current price");
      }
      bids.add(bid);
      pendingNotifications.addLast(
          new PendingBidNotification(bid, new ArrayList<>(observers)));
      shouldDispatchNotifications = !dispatchingNotifications;
      if (shouldDispatchNotifications) {
        dispatchingNotifications = true;
      }
    } finally {
      bidLock.unlock();
    }
    if (shouldDispatchNotifications) {
      dispatchPendingNotifications();
    }
    return true;
  }

  private void dispatchPendingNotifications() {
    while (true) {
      PendingBidNotification notification;
      bidLock.lock();
      try {
        notification = pendingNotifications.pollFirst();
        if (notification == null) {
          dispatchingNotifications = false;
          return;
        }
      } finally {
        bidLock.unlock();
      }

      for (Observer observer : notification.observers()) {
        try {
          observer.update(notification.bid());
        } catch (RuntimeException ignored) {
          // A listener failure must not invalidate an accepted bid or skip peers.
        }
      }
    }
  }

  /**
   * Restores persisted bids in chronological order without notifying observers.
   *
   * @param restoredBids persisted bid history
   */
  public void restoreBids(List<Bid> restoredBids) {
    if (restoredBids == null) {
      throw new IllegalArgumentException("Bids must not be null");
    }
    List<Bid> copy = new ArrayList<>(restoredBids);
    if (copy.contains(null)) {
      throw new IllegalArgumentException("Bids must not contain null");
    }
    bidLock.lock();
    try {
      for (Bid bid : copy) {
        if (!bid.getAuctionId().equals(id)) {
          throw new IllegalArgumentException(
              "Restored bid does not belong to this auction");
        }
      }
      bids.clear();
      bids.addAll(copy);
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Transitions this auction from {@link AuctionStatus#OPEN} to
   * {@link AuctionStatus#RUNNING}.
   *
   * @throws IllegalStateException if the auction is not open
   */
  public void startAuction() {
    bidLock.lock();
    try {
      if (status != AuctionStatus.OPEN) {
        throw new IllegalStateException("Auction should be OPEN first");
      }
      status = AuctionStatus.RUNNING;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Transitions this auction from {@link AuctionStatus#RUNNING} to
   * {@link AuctionStatus#FINISHED}.
   *
   * @throws IllegalStateException if the auction is not running
   */
  public void finishAuction() {
    bidLock.lock();
    try {
      if (status != AuctionStatus.RUNNING) {
        throw new IllegalStateException("Auction isn't RUNNING");
      }
      status = AuctionStatus.FINISHED;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Transitions this auction from {@link AuctionStatus#FINISHED} to
   * {@link AuctionStatus#PAID}.
   *
   * @throws IllegalStateException if the auction is not finished
   */
  public void markAsPaid() {
    bidLock.lock();
    try {
      if (status != AuctionStatus.FINISHED) {
        throw new IllegalStateException("Only FINISHED auctions can be paid");
      }
      status = AuctionStatus.PAID;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Cancels this auction unless it is already finished or paid.
   *
   * @throws IllegalStateException if the auction is finished or paid
   */
  public void cancelAuction() {
    bidLock.lock();
    try {
      if (status == AuctionStatus.PAID || status == AuctionStatus.FINISHED) {
        throw new IllegalStateException("Cannot cancel completed auction");
      }
      status = AuctionStatus.CANCELED;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Registers an observer to receive notifications for accepted bids.
   *
   * @param observer observer to register
   */
  public void addObserver(Observer observer) {
    bidLock.lock();
    try {
      observers.add(observer);
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Removes an observer if it is registered.
   *
   * @param observer observer to remove
   */
  public void removeObserver(Observer observer) {
    bidLock.lock();
    try {
      observers.remove(observer);
    } finally {
      bidLock.unlock();
    }
  }

  private record PendingBidNotification(Bid bid, List<Observer> observers) {}

  /**
   * Returns this auction's current status.
   *
   * @return the current status
   */
  public AuctionStatus getStatus() {
    bidLock.lock();
    try {
      return status;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Sets this auction's status.
   *
   * @param status non-null status to set
   * @throws IllegalArgumentException if {@code status} is null
   */
  public void setStatus(AuctionStatus status) {
    bidLock.lock();
    try {
      if (status == null) {
        throw new IllegalArgumentException("status must not be null");
      }
      this.status = status;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Returns this auction's start time.
   *
   * @return the UTC start time
   */
  public Instant getStartTimeUtc() {
    bidLock.lock();
    try {
      return startTimeUtc;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Sets the start time while preserving a valid auction time range.
   *
   * @param startTimeUtc new start time
   * @throws IllegalArgumentException if the time is null or is not before the
   *     current end time
   */
  public void setStartTimeUtc(Instant startTimeUtc) {
    bidLock.lock();
    try {
      validateTimeRange(startTimeUtc, endTimeUtc);
      this.startTimeUtc = startTimeUtc;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Returns this auction's end time.
   *
   * @return the UTC end time
   */
  public Instant getEndTimeUtc() {
    bidLock.lock();
    try {
      return endTimeUtc;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Sets the end time while preserving a valid auction time range.
   *
   * @param endTimeUtc new end time
   * @throws IllegalArgumentException if the time is null or is not after the
   *     current start time
   */
  public void setEndTimeUtc(Instant endTimeUtc) {
    bidLock.lock();
    try {
      validateTimeRange(startTimeUtc, endTimeUtc);
      this.endTimeUtc = endTimeUtc;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Returns the ID of the item listed in this auction.
   *
   * @return the item ID
   */
  public Long getItemId() {
    bidLock.lock();
    try {
      return itemId;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Sets the listed item's ID.
   *
   * @param itemId positive item ID
   * @throws IllegalArgumentException if {@code itemId} is null or not positive
   */
  public void setItemId(Long itemId) {
    bidLock.lock();
    try {
      this.itemId = requirePositive(itemId, "itemId");
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Returns this auction's starting price.
   *
   * @return the non-negative starting price
   */
  public Long getStartingPrice() {
    bidLock.lock();
    try {
      return startingPrice;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Sets this auction's starting price.
   *
   * @param startingPrice non-negative starting price
   * @throws IllegalArgumentException if {@code startingPrice} is null or negative
   */
  public void setStartingPrice(Long startingPrice) {
    bidLock.lock();
    try {
      this.startingPrice = requireNonNegative(startingPrice, "startingPrice");
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Returns the ID of the seller who owns this auction.
   *
   * @return the seller ID
   */
  public Long getSellerId() {
    bidLock.lock();
    try {
      return sellerId;
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Sets the ID of the seller who owns this auction.
   *
   * @param sellerId positive seller ID
   * @throws IllegalArgumentException if {@code sellerId} is null or not positive
   */
  public void setSellerId(Long sellerId) {
    bidLock.lock();
    try {
      this.sellerId = requirePositive(sellerId, "sellerId");
    } finally {
      bidLock.unlock();
    }
  }

  /**
   * Returns an unmodifiable snapshot of this auction's bid history.
   *
   * @return a defensive copy of the bids in their current order
   */
  public List<Bid> getBids() {
    bidLock.lock();
    try {
      return Collections.unmodifiableList(new ArrayList<>(bids));
    } finally {
      bidLock.unlock();
    }
  }

  private static Long requirePositive(Long value, String fieldName) {
    if (value == null || value <= 0) {
      throw new IllegalArgumentException(fieldName + " must be positive");
    }
    return value;
  }

  private static Long requireNonNegative(Long value, String fieldName) {
    if (value == null || value < 0) {
      throw new IllegalArgumentException(fieldName + " must not be negative");
    }
    return value;
  }

  private static void validateTimeRange(Instant startTimeUtc, Instant endTimeUtc) {
    if (startTimeUtc == null || endTimeUtc == null) {
      throw new IllegalArgumentException("Auction times must not be null");
    }
    if (!endTimeUtc.isAfter(startTimeUtc)) {
      throw new IllegalArgumentException("Auction end time must follow start time");
    }
  }
}
