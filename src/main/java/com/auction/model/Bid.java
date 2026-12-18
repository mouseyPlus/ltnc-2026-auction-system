package com.auction.model;

import java.time.Instant;

/** Represents an accepted bid in an auction. */
public class Bid {

  private Long bidId;
  private final Long bidderId;
  private final Long amount;
  private final Instant timestamp;
  private final Long auctionId;

  /**
   * Creates a bid.
   *
   * @param bidId persisted positive ID, or null for a new bid
   * @param bidderId positive bidder ID
   * @param auctionId positive auction ID
   * @param amount positive bid amount in VND
   * @param timestamp non-null bid time
   */
  public Bid(
      Long bidId,
      Long bidderId,
      Long auctionId,
      Long amount,
      Instant timestamp) {
    if (bidId != null && bidId <= 0) {
      throw new IllegalArgumentException("Bid id must be positive");
    }
    this.bidId = bidId;
    this.bidderId = requirePositive(bidderId, "bidderId");
    this.auctionId = requirePositive(auctionId, "auctionId");
    this.amount = requireNonNegative(amount, "amount");
    if (timestamp == null) {
      throw new IllegalArgumentException("timestamp must not be null");
    }
    this.timestamp = timestamp;
  }

  public Long getAuctionId() {
    return auctionId;
  }

  public Instant getTimestamp() {
    return timestamp;
  }

  public Long getAmount() {
    return amount;
  }

  public Long getBidderId() {
    return bidderId;
  }

  public synchronized Long getBidId() {
    return bidId;
  }

  /**
   * Assigns the database-generated ID after successful insertion.
   *
   * @param bidId positive generated bid ID
   */
  public synchronized void assignGeneratedId(Long bidId) {
    if (bidId == null || bidId <= 0) {
      throw new IllegalArgumentException("Generated bid id must be positive");
    }
    if (this.bidId != null) {
      throw new IllegalStateException("Bid id has already been assigned");
    }
    this.bidId = bidId;
  }

  private static Long requireNonNegative(Long value, String fieldName) {
    if (value == null || value < 0) {
      throw new IllegalArgumentException(fieldName + " must be non-negative");
    }
    return value;
  }

  private static Long requirePositive(Long value, String fieldName) {
    if (value == null || value <= 0) {
      throw new IllegalArgumentException(
              fieldName + " must be positive");
    }
    return value;
  }
}
