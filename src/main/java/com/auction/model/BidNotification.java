package com.auction.model;

import com.auction.pattern.BidObserver;

/** Console-based {@link BidObserver} implementation that logs incoming bids. */
public class BidNotification implements BidObserver {
  private String observerName;

  /**
   * Creates a bid notification observer with a display label.
   *
   * @param observerName name identifying this observer in output messages
   */
  public BidNotification(String observerName) {
    this.observerName = observerName;
  }

  @Override
  public void update(Bid bid) {
    System.out.println(observerName + " New bid found: " + bid.getAmount());
  }
}