package com.auction.service;

import com.auction.model.User;
import java.sql.SQLException;
import java.util.Optional;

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

  /**
   * Finds a user account by its unique identifier.
   *
   * @param userId positive user identifier
   * @return the matching {@link User}, or empty if not found
   * @throws SQLException if a database error occurs
   */
  Optional<User> findById(long userId) throws SQLException;

  /**
   * Updates the authenticated user's display name.
   *
   * @param userId authenticated user ID
   * @param displayName new display name
   * @return the updated user
   * @throws SQLException if persistence fails
   */
  User updateCurrentUserProfile(long userId, String displayName) throws SQLException;

  /**
   * Updates editable profile fields for the authenticated user.
   *
   * @param userId authenticated user ID
   * @param displayName optional new display name, or {@code null} to keep current
   * @param email optional new email address, or {@code null} to keep current
   * @param phone optional new phone number, or {@code null} to keep current
   * @param avatarMediaId optional new avatar media ID, or {@code null} to keep current
   * @return the updated user
   * @throws SQLException if persistence fails or violates a unique constraint
   */
  default User updateCurrentUserProfile(
      long userId,
      String displayName,
      String email,
      String phone,
      Long avatarMediaId) throws SQLException {
    if (email == null && phone == null && avatarMediaId == null && displayName != null) {
      return updateCurrentUserProfile(userId, displayName);
    }
    throw new UnsupportedOperationException(
        "Extended profile updates are not supported by this AuthenticationService");
  }

  /**
   * Updates the login username of the authenticated user.
   *
   * @param userId authenticated user ID
   * @param newUsername replacement unique username
   * @return updated user snapshot
   * @throws SQLException if lookup or persistence fails
   */
  default User changeUsername(long userId, String newUsername) throws SQLException {
    throw new UnsupportedOperationException("Username updates are not supported");
  }

  /**
   * Changes a user's password after verifying the current password.
   *
   * @param userId authenticated user ID
   * @param currentPassword current raw password
   * @param newPassword replacement raw password
   * @return {@code true} if the compare-and-set update succeeds, or {@code false} on conflict
   * @throws SQLException if persistence fails
   */
  boolean changePassword(long userId, String currentPassword, String newPassword)
      throws SQLException;
}