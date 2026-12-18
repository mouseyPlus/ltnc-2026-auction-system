package com.auction.exceptions;

/** Signals that an auction is not accepting bids. */
public class AuctionClosedException extends RuntimeException {

  /**
   * Creates an exception with a reason.
   *
   * @param message explanation of why the auction is closed
   */
  public AuctionClosedException(String message) {
    super(message);
  }
}
