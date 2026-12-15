package com.auction.service;

import com.auction.database.UserDAO;
import com.auction.enums.Role;
import com.auction.exceptions.AuthenticationException;
import com.auction.model.User;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Set;

public class AuthenticationServiceImpl
        implements AuthenticationService {

    private final UserDAO userDAO;

    public AuthenticationServiceImpl(
            UserDAO userDAO) {
        this.userDAO = userDAO;
    }
    @Override
    public User authenticate(
            String username,
            String password) {

        try {
            User user = userDAO.findByUsername(username)
                    .orElseThrow(() ->
                            new AuthenticationException(
                                    "Invalid username or password"
                            )
                    );

            if (!user.isActive()) {
                throw new AuthenticationException(
                        "User account is inactive"
                );
            }

            // Hỗ trợ cả tài khoản hash mới và tài khoản
            // cũ đang lưu mật khẩu dạng plaintext.
            String storedPassword = user.getPasswordHash();

            boolean passwordMatches;

            if (storedPassword.startsWith("pbkdf2_sha256$")) {
                passwordMatches = PasswordHasher.verify(
                        password,
                        storedPassword
                );
            } else {
                passwordMatches = storedPassword.equals(password);
            }

            if (!passwordMatches) {
                throw new AuthenticationException(
                        "Invalid username or password"
                );
            }

            return user;

        } catch (SQLException e) {
            throw new AuthenticationException(
                    "Authentication failed"
            );
        }
    }

    private String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    fieldName + " must not be empty"
            );
        }

        return value.trim();
    }
    @Override
    public User register(
            String username,
            String phone,
            String email,
            String password) throws SQLException {

        // 1. Kiểm tra dữ liệu đầu vào
        username = requireText(username, "Username");
        phone = requireText(phone, "Phone");
        email = requireText(email, "Email");

        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException(
                    "Password must not be empty"
            );
        }

        // 2. Băm mật khẩu
        String passwordHash = PasswordHasher.hash(password);

        // 3. Tạo User mới
        User user = new User(
                username,
                email,
                phone,
                passwordHash,
                username,       // displayName mặc định bằng username
                Instant.now(),
                true,           // tài khoản hoạt động
                Set.of(Role.BIDDER)
        );

        // 4. Lưu user và role vào database
        userDAO.createUser(user);

        // User đã được gán ID sau khi lưu thành công
        return user;
    }
}