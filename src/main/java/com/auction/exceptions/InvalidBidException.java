package com.auction.exceptions;

/** Signals that a bid does not satisfy auction rules. */
public class InvalidBidException extends RuntimeException {

  /**
   * Creates an exception with a reason.
   *
   * @param message explanation of why the bid is invalid
   */
  public InvalidBidException(String message) {
    super(message);
  }
}
