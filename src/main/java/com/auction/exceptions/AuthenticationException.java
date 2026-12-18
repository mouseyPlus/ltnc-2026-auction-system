package com.auction.exceptions;

/** Signals an authentication failure. */
public class AuthenticationException extends RuntimeException {

  /**
   * Creates an exception with a reason.
   *
   * @param message explanation of the authentication failure
   */
  public AuthenticationException(String message) {
    super(message);
  }
}
