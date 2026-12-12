package com.auction.service;

import com.auction.database.UserDAO;
import com.auction.exceptions.AuthenticationException;
import com.auction.model.User;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;

/**
 * Xác thực người dùng qua UserDAO và đối chiếu mật khẩu
 * đã băm bằng PBKDF2.
 */
public class AuthServiceImplement implements AuthService {
  private final UserDAO userDao;

  /**
   * Khởi tạo dịch vụ xác thực gắn với UserDAO.
   *
   * @param userDao DAO truy xuất dữ liệu người dùng từ SQLite
   */
  public AuthServiceImplement(UserDAO userDao) {
    this.userDao = Objects.requireNonNull(userDao, "userDao");
  }

  @Override
  public User authenticate(String username, String password) throws AuthenticationException {
    if (username == null || username.isBlank() || password == null || password.isEmpty()) {
      throw new AuthenticationException(
          "Username and password are required");
    }

    try {
      Optional<User> userOpt =
          userDao.findByUsername(username.trim());

      if (userOpt.isEmpty()) {
        throw new AuthenticationException("Invalid username or password");
      }

      User user = userOpt.get();
      if (!PasswordHasher.verify(password, user.getPasswordHash())) {
        throw new AuthenticationException("Invalid username or password");
      }

      if (!user.isActive()) {
        throw new AuthenticationException("Invalid username or password");
      }

      return user;

    } catch (SQLException e) {
      throw new IllegalStateException("Database error during authentication", e);
    }
  }
}