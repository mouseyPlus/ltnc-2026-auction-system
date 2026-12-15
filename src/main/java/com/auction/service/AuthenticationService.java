package com.auction.service;

import com.auction.model.User;
import java.sql.SQLException;
public interface AuthenticationService {
    User authenticate(
            String username,
            String password
    );
    User register(
            String username,
            String phone,
            String email,
            String password
    ) throws SQLException;
}