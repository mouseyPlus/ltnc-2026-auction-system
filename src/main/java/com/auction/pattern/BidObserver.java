package com.auction.pattern;

import com.auction.model.Bid;

/** Observer interface for receiving notifications when a new bid is placed. */
public interface BidObserver {
  /**
   * Handles a newly accepted bid event.
   *
   * @param bid accepted bid triggering the notification
   */
  void update(Bid bid);
}