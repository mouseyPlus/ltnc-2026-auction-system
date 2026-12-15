package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.enums.Role;
import com.auction.exceptions.AuthenticationException;
import com.auction.model.User;
import com.auction.service.AuthenticationServiceImpl;
import com.auction.service.PasswordHasher;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuthenticationServiceTest {

  @Test
  void successfulLegacyLoginMigratesPasswordToHash(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO userDAO = new UserDAO(support::openConnection);
    User legacyUser = new User(
        "legacy",
        "legacy@example.com",
        "0900000001",
        "old-password",
        "Legacy User",
        Instant.now(),
        true,
        Set.of(Role.BIDDER));
    userDAO.createUser(legacyUser);
    AuthenticationServiceImpl service = new AuthenticationServiceImpl(userDAO);

    service.authenticate("legacy", "old-password");

    String storedPassword = userDAO.findByUsername("legacy").orElseThrow().getPasswordHash();
    assertTrue(storedPassword.startsWith("pbkdf2_sha256$"));
    assertTrue(PasswordHasher.verify("old-password", storedPassword));
    assertThrows(
        AuthenticationException.class,
        () -> service.authenticate("legacy", "wrong-password"));
    assertEquals(
        storedPassword,
        userDAO.findByUsername("legacy").orElseThrow().getPasswordHash());
  }
}
