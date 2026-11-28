package com.auction.pattern;

import com.auction.model.Bid;

/** Receives notifications when a new bid is accepted. */
public interface Observer {

  /**
   * Handles an accepted bid notification.
   *
   * @param bid accepted bid
   */
  void update(Bid bid);
}
