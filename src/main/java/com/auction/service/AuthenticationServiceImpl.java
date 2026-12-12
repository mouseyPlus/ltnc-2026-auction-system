package com.auction.service;

import com.auction.database.UserDAO;
import com.auction.exceptions.AuthenticationException;
import com.auction.model.User;

import java.sql.SQLException;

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

            User user =
                    userDAO.findByUsername(
                                    username
                            )
                            .orElseThrow(
                                    () ->
                                            new AuthenticationException(
                                                    "Invalid username or password"
                                            )
                            );

            if (!user.isActive()) {

                throw new AuthenticationException(
                        "User account is inactive"
                );
            }

            /*
             * passwordHash hiện tại thực chất
             * đang lưu plain text.
             */
            if (!user.getPasswordHash()
                    .equals(password)) {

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
}