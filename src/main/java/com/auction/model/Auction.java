package com.auction.model;

import com.auction.enums.AuctionStatus;
import com.auction.pattern.BidObserver;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/*
 * AUCTIONS
 * -----------------------------
 * id              -> auction_id
 * item            -> item_id
 * sellerId        -> seller_id
 * startingPrice   -> starting_price_vnd
 * startTimeUtc    -> start_time_utc
 * endTimeUtc      -> end_time_utc
 * status          -> status
 * sessionId       -> session_id
 */

/** Represents an auction session along with its bid history and observers. */
public class Auction {
  private Long id;
  private Long itemId;
  private Long sessionId;
  private Long startingPrice;
  private Long sellerId;
  private Instant startTimeUtc;
  private Instant endTimeUtc;
  private List<Bid> bids;
  private AuctionStatus status;
  private List<BidObserver> bidObservers;

  // CONSTRUCTOR 6 THAM SO
  /**
   * Creates a new unpersisted auction with a {@code null} identifier.
   *
   * @param itemId identifier of the item being auctioned
   * @param sellerId identifier of the seller who owns the auction
   * @param startingPrice non-negative starting price in VND
   * @param startTimeUtc auction start timestamp in UTC
   * @param endTimeUtc auction end timestamp in UTC
   * @param status initial lifecycle status of the auction
   */
  public Auction(
      Long itemId,
      Long sellerId,
      Long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc,
      AuctionStatus status) {
    this(null, itemId, sellerId, startingPrice, startTimeUtc, endTimeUtc, status);
  }

  // CONSTRUCTOR 7 THAM SO ??
  /**
   * Creates an auction with full persisted or initial field values.
   *
   * @param id auction identifier, or {@code null} if not yet persisted
   * @param itemId identifier of the item being auctioned
   * @param sellerId identifier of the seller who owns the auction
   * @param startingPrice non-negative starting price in VND
   * @param startTimeUtc auction start timestamp in UTC
   * @param endTimeUtc auction end timestamp in UTC
   * @param status current lifecycle status of the auction
   */
  public Auction(
      Long id,
      Long itemId,
      Long sellerId,
      Long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc,
      AuctionStatus status) {
    this(id, itemId, sellerId, startingPrice, startTimeUtc, endTimeUtc, status, null);
  }

  // CONSTRUCTOR 8 THAM SO ??????????? can thong nhat lai cho nay
  /**
   * Creates an auction optionally linked to an auction session.
   *
   * @param id auction ID, or {@code null} for a new auction
   * @param itemId associated item ID
   * @param sellerId seller user ID
   * @param startingPrice starting price
   * @param startTimeUtc start timestamp in UTC
   * @param endTimeUtc end timestamp in UTC
   * @param status initial auction status
   * @param sessionId optional auction session ID, or {@code null} if standalone
   */
  public Auction(
      Long id,
      Long itemId,
      Long sellerId,
      Long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc,
      AuctionStatus status,
      Long sessionId) {
    if (startingPrice == null || startingPrice < 0) {
      throw new IllegalArgumentException("Must be non-negative");
    }
    this.id = id;
    this.itemId = itemId;
    this.sellerId = sellerId;
    this.startingPrice = startingPrice;
    this.bids = new ArrayList<>();
    this.bidObservers = new ArrayList<>();
    this.status = status;
    this.startTimeUtc = startTimeUtc;
    this.endTimeUtc = endTimeUtc;
    this.sessionId = sessionId;
  }

  /**
   * Registers an observer to receive bid updates for this auction.
   *
   * @param observer bid observer to register
   */
  public void addObserver(BidObserver observer) {
    bidObservers.add(observer);
  }

  /**
   * Unregisters a previously registered bid observer.
   *
   * @param observer bid observer to remove
   */
  public void removeObserver(BidObserver observer) {
    bidObservers.remove(observer);
  }

  /**
   * Notifies all registered observers about a newly accepted bid.
   *
   * @param bid accepted bid to broadcast to observers
   */
  public void notifyObservers(Bid bid) {
    for (BidObserver observer : bidObservers) {
      observer.update(bid);
    }
  }

  public AuctionStatus getStatus() {
    return status;
  }

  public void setStatus(AuctionStatus status) {
    this.status = status;
  }

  public Instant getStartTimeUtc() {
    return startTimeUtc;
  }

  public void setStartTimeUtc(Instant startTimeUtc) {
    this.startTimeUtc = startTimeUtc;
  }

  public Instant getEndTimeUtc() {
    return endTimeUtc;
  }

  public void setEndTimeUtc(Instant endTimeUtc) {
    this.endTimeUtc = endTimeUtc;
  }

  public Long getItemId() {
    return itemId;
  }

  public Long getSessionId() {
    return sessionId;
  }

  public void setSessionId(Long sessionId) {
    this.sessionId = sessionId;
  }

  public void setItemId(Long itemId) {
    this.itemId = itemId;
  }

  public Long getStartingPrice() {
    return startingPrice;
  }

  public void setStartingPrice(Long startingPrice) {
    this.startingPrice = startingPrice;
  }

  public Long getSellerId() {
    return sellerId;
  }

  public void setSellerId(Long sellerId) {
    this.sellerId = sellerId;
  }

  public List<Bid> getBids() {
    return Collections.unmodifiableList(bids);
  }

  /**
   * Replaces the in-memory bid list with persisted bid history.
   *
   * @param bidHistory ordered list of persisted bids for this auction
   */
  public void loadBidHistory(List<Bid> bidHistory) {
    bids.clear();
    bids.addAll(bidHistory);
  }

  public Long getId() {
    return id;
  }

  /**
   * Assigns the database-generated identifier once after persistence.
   *
   * @param id generated auction identifier
   */
  public void assignGeneratedId(Long id) {
    if (this.id != null) {
      throw new IllegalStateException("Auction ID already assigned");
    }
    this.id = id;
  }

  /**
   * Appends a newly accepted bid to this auction's bid history.
   *
   * @param bid accepted bid to append
   */
  public void addBid(Bid bid) {
    bids.add(bid);
  }
}