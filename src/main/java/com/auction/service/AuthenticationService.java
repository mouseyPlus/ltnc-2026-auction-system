package com.auction.service;

import com.auction.model.User;
import java.sql.SQLException;

/** Service for user authentication and account registration. */
public interface AuthenticationService {

  /**
   * Authenticates a user with the provided credentials.
   *
   * @param identifier the account username, email, or phone number
   * @param password the raw account password
   * @return the authenticated {@link User}
   */
  User authenticate(String identifier, String password);

  /**
   * Registers a new user account.
   *
   * @param username the desired username
   * @param phone the user's phone number
   * @param email the user's email address
   * @param password the raw password to hash and store
   * @return the newly created {@link User} with its assigned ID
   * @throws SQLException if saving the user fails or violates a unique constraint
   */
  User register(String username, String phone, String email, String password)
      throws SQLException;
}