package com.auction.service;

import com.auction.database.UserDAO;
import com.auction.exceptions.AuthenticationException;
import com.auction.model.User;

import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;

/** Triển khai dịch vụ xác thực tài khoản sử dụng UserDAO. */
public class AuthServiceImplement implements AuthService {
  private final UserDAO userDao;

  /**
   * Khởi tạo dịch vụ xác thực với UserDAO.
   *
   * @param userDao DAO truy vấn thông tin người dùng
   */
  public AuthServiceImplement(UserDAO userDao) {
    this.userDao = Objects.requireNonNull(userDao, "userDao");
  }

  @Override
  public User authenticate(String username, String password) throws AuthenticationException {
    if (username == null || username.isBlank() || password == null || password.isBlank()) {
      throw new AuthenticationException("Username and password are required");
    }

    try {
      Optional<User> userOpt = userDao.findByUsername(username.trim());
      if (userOpt.isEmpty()) {
        throw new AuthenticationException("Invalid username or password");
      }
      User user = userOpt.get();
      if (!user.isActive()) {
        throw new AuthenticationException("Account is inactive");
      }
      if (!Objects.equals(password, user.getPasswordHash())) {
        throw new AuthenticationException("Invalid username or password");
      }
      return user;
    } catch (SQLException e) {
      throw new IllegalStateException("Database error during authentication", e);
    }
  }
}