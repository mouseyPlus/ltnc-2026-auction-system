package com.auction.ui.model;

import java.time.Instant;

/**
 * Represents an auction session displayed in the seller interface.
 */
public record AuctionSession(
    long id,
    String name,
    String description,
    String category,
    Instant startTimeUtc,
    Instant endTimeUtc,
    Instant submissionDeadlineUtc,
    int maxLots,
    int currentLots,
    String status) {

  /**
   * Returns the number of remaining spaces in the auction session.
   *
   * @return the number of available lot spaces
   */
  public int availableLots() {
    return Math.max(0, maxLots - currentLots);
  }

  public boolean isFull() {
    return currentLots >= maxLots;
  }

  /**
   * Checks whether the auction session is open for submissions.
   *
   * @return true if submissions are currently accepted
   */
  public boolean isSubmissionOpen() {
    Instant now = Instant.now();
    return "OPEN".equals(status)
        && now.isBefore(submissionDeadlineUtc)
        && now.isBefore(startTimeUtc);
  }

  public boolean isSelectable() {
    return isSubmissionOpen() && !isFull();
  }

  /**
   * Calculates the proportion of occupied lot spaces.
   *
   * @return the capacity usage ratio between zero and one
   */
  public double capacityProgress() {
    if (maxLots <= 0) {
      return 0;
    }

    return Math.min(1.0, (double) currentLots / maxLots);
  }
}
