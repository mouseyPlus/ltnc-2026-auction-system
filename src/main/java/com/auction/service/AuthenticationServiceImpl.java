package com.auction.service;

import com.auction.database.UserDAO;
import com.auction.enums.Role;
import com.auction.exceptions.AuthenticationException;
import com.auction.model.User;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/** Default implementation of {@link AuthenticationService} backed by {@link UserDAO}. */
public class AuthenticationServiceImpl implements AuthenticationService {

  private final UserDAO userDao;

  /**
   * Creates an authentication service using the given user DAO.
   *
   * @param userDao the DAO used to look up and persist user accounts
   */
  public AuthenticationServiceImpl(UserDAO userDao) {
    this.userDao = userDao;
  }

  @Override
  public User authenticate(String identifier, String password) {
    try {
      User user = userDao.findByIdentifier(identifier)
          .orElseThrow(() ->
              new AuthenticationException("Invalid username, email, phone or password"));

      if (!user.isActive()) {
        throw new AuthenticationException("User account is inactive");
      }

      // Hỗ trợ cả tài khoản hash mới và tài khoản cũ đang lưu mật khẩu dạng plaintext.
      String storedPassword = user.getPasswordHash();
      boolean passwordMatches;

      if (storedPassword.startsWith("pbkdf2_sha256$")) {
        passwordMatches = PasswordHasher.verify(password, storedPassword);
      } else {
        passwordMatches = storedPassword.equals(password);

        if (passwordMatches) {
          String newPasswordHash = PasswordHasher.hash(password);
          userDao.updatePasswordHash(
              user.getId(),
              storedPassword,
              newPasswordHash
          );
        }
      }

      if (!passwordMatches) {
        throw new AuthenticationException("Invalid username or password");
      }

      return user;

    } catch (SQLException e) {
      throw new AuthenticationException("Authentication failed");
    }
  }

  private String requireText(String value, String fieldName) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(fieldName + " must not be empty");
    }

    return value.trim();
  }

  @Override
  public User register(String username, String phone, String email, String password)
      throws SQLException {

    // 1. Kiểm tra dữ liệu đầu vào
    username = requireText(username, "Username");
    phone = requireText(phone, "Phone");
    email = requireText(email, "Email");

    if (password == null || password.isBlank()) {
      throw new IllegalArgumentException("Password must not be empty");
    }

    // 2. Băm mật khẩu
    String passwordHash = PasswordHasher.hash(password);

    // 3. Tạo User mới: BIDDER and SELLER roles
    User user = new User(
        username,
        email,
        phone,
        passwordHash,
        username,       // displayName mặc định bằng username
        Instant.now(),
        true,   // tài khoản hoạt động
        Set.of(Role.BIDDER, Role.SELLER));

    // 4. Lưu user và role vào database
    userDao.createUser(user);

    // User đã được gán ID sau khi lưu thành công
    return user;
  }

  @Override
  public Optional<User> findById(long userId) throws SQLException {
    return userDao.findById(userId);
  }

  @Override
  public User updateCurrentUserProfile(long userId, String displayName) throws SQLException {
    if (userId <= 0) {
      throw new IllegalArgumentException("User id must be positive");
    }
    if (displayName == null || displayName.isBlank()) {
      throw new IllegalArgumentException("Display name must not be blank");
    }
    String normalizedDisplayName = displayName.trim();
    if (normalizedDisplayName.length() > 100) {
      throw new IllegalArgumentException("Display name must not exceed 100 characters");
    }
    if (!userDao.updateProfile(userId, normalizedDisplayName)) {
      throw new SQLException("User profile was not updated");
    }
    return userDao.findById(userId)
        .orElseThrow(() -> new SQLException("User profile was not found after update"));
  }

  @Override
  public boolean changePassword(long userId, String currentPassword, String newPassword)
      throws SQLException {
    if (userId <= 0) {
      throw new IllegalArgumentException("User id must be positive");
    }
    if (newPassword == null || newPassword.isBlank()) {
      throw new IllegalArgumentException("Password must not be empty");
    }

    User user = userDao.findById(userId)
        .orElseThrow(() -> new AuthenticationException("Invalid current password"));
    String currentPasswordHash = user.getPasswordHash();
    boolean currentPasswordMatches =
        currentPasswordHash.startsWith("pbkdf2_sha256$")
            ? PasswordHasher.verify(currentPassword, currentPasswordHash)
            : currentPasswordHash.equals(currentPassword);
    if (!currentPasswordMatches) {
      throw new AuthenticationException("Invalid current password");
    }

    String newPasswordHash = PasswordHasher.hash(newPassword);
    return userDao.updatePasswordHash(userId, currentPasswordHash, newPasswordHash);
  }
}