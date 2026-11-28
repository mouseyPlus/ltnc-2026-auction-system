package com.auction.model;

import com.auction.pattern.Observer;

/** Observer that prints a message when a new bid arrives. */
public class BidNotification implements Observer {
  private String observerName;

  /**
   * Creates a notification observer.
   *
   * @param observerName observer label shown in the notification
   */
  public BidNotification(String observerName) {
    this.observerName = observerName;
  }

  @Override
  public void update(Bid bid) {
    System.out.println(observerName + " New bid found: " + bid.getAmount());
  }
}
