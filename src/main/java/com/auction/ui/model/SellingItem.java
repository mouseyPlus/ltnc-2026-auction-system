package com.auction.ui.model;

/**
 * Represents a submitted lot in the seller's dashboard.
 */
public record SellingItem(
    long id,
    String name,
    String category,
    String sessionName,
    String imagePath,
    long startingPrice,
    long winningPrice,
    Status status
) {

  /**
   * Represents the current submission status.
   */
  public enum Status {
    PENDING,
    ACTIVE,
    SOLD,
    CANCELLED,
    ENDED
  }
}