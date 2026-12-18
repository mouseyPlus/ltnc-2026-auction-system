package com.auction.ui.model;

import com.auction.enums.AuctionStatus;
import java.time.Instant;
import java.util.Locale;

/**
 * Represents an auction session displayed in the buyer and seller interfaces.
 */
public record AuctionSession(
    long id,
    String name,
    String description,
    String location,
    String viewingTime,
    String category,
    Instant startTimeUtc,
    Instant endTimeUtc,
    Instant submissionDeadlineUtc,
    int maxLots,
    int currentLots,
    String status) {

  /**
   * Creates an auction session without session-level location or viewing time.
   *
   * @param id session ID
   * @param name session name
   * @param description session description
   * @param category session category
   * @param startTimeUtc scheduled start time in UTC
   * @param endTimeUtc scheduled end time in UTC
   * @param submissionDeadlineUtc lot submission deadline in UTC
   * @param maxLots maximum number of lots allowed in the session
   * @param currentLots current number of lots submitted to the session
   * @param status session lifecycle status
   */
  public AuctionSession(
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
    this(
        id,
        name,
        description,
        null,
        null,
        category,
        startTimeUtc,
        endTimeUtc,
        submissionDeadlineUtc,
        maxLots,
        currentLots,
        status);
  }

  /**
   * Returns whether the session is visible to buyers.
   *
   * <p>Public visibility is an explicit allow-list of buyer-facing lifecycle
   * statuses: {@code OPEN}, {@code CLOSED}, {@code COMPLETED}, and
   * {@code CANCELED}. {@code DRAFT} sessions stay private, as do sessions with
   * a missing or unrecognized status. Visibility is independent of the
   * submission deadline and of seller submission eligibility.</p>
   *
   * @return true if the session may be displayed publicly
   */
  public boolean isPubliclyVisible() {
    if (status == null) {
      return false;
    }
    return switch (status.trim().toUpperCase(Locale.ENGLISH)) {
      case "OPEN", "CLOSED", "COMPLETED", "CANCELED" -> true;
      case "DRAFT" -> false;
      default -> false;
    };
  }

  /** Returns the buyer-facing status without changing submission eligibility. */
  public AuctionStatus displayStatus() {
    String lifecycle = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
    if ("CANCELED".equals(lifecycle)) {
      return AuctionStatus.CANCELED;
    }
    Instant now = Instant.now();
    if ("COMPLETED".equals(lifecycle) || !now.isBefore(endTimeUtc)) {
      return AuctionStatus.FINISHED;
    }
    return now.isBefore(startTimeUtc) ? AuctionStatus.OPEN : AuctionStatus.RUNNING;
  }

  /** Returns the buyer-facing status label. */
  public String displayStatusLabel() {
    return switch (displayStatus()) {
      case OPEN -> "UPCOMING";
      case RUNNING -> "HAPPENING NOW";
      case FINISHED -> "ENDED";
      case CANCELED -> "CANCELLED";
    };
  }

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
