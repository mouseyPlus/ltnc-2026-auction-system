package com.auction.service;

import com.auction.exceptions.AuthenticationException;
import com.auction.model.User;

/** Dịch vụ xác thực tài khoản người dùng ở tầng nghiệp vụ. */
public interface AuthService {
  /**
   * Kiểm tra thông tin đăng nhập và trả về thông tin người dùng hợp lệ.
   *
   * @param username tên đăng nhập
   * @param password mật khẩu người dùng nhập
   * @return đối tượng {@link User} đầy đủ vai trò nếu hợp lệ
   * @throws AuthenticationException nếu sai thông tin đăng nhập hoặc tài khoản bị khóa
   */
  User authenticate(String username, String password) throws AuthenticationException;
}