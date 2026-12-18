package com.auction.ui.model;

import java.time.Instant;

/** Represents an individual lot within an auction session. */
public record AuctionLot(
    long auctionId,
    long itemId,
    Long sessionId,
    String name,
    String description,
    String category,
    String location,
    Long coverMediaId,
    long startingPrice,
    long currentPrice,
    Long minimumNextBid,
    String status,
    Instant startTimeUtc,
    Instant endTimeUtc,
    int bidCount) {

  public boolean isLive() {
    return "RUNNING".equals(status);
  }

  public boolean isUpcoming() {
    return "OPEN".equals(status);
  }

  public boolean isEnded() {
    return "FINISHED".equals(status)
        || "CANCELED".equals(status);
  }
}