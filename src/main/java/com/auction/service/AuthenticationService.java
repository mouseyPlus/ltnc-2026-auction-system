package com.auction.service;
import com.auction.model.User;
public interface AuthenticationService {
    User authenticate(
            String username,
            String password
    );
}