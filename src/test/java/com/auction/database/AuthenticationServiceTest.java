package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    UserDAO userDao = new UserDAO(support::openConnection);
    User legacyUser = new User(
        "legacy",
        "legacy@example.com",
        "0900000001",
        "old-password",
        "Legacy User",
        Instant.now(),
        true,
        Set.of(Role.BIDDER));
    userDao.createUser(legacyUser);
    AuthenticationServiceImpl service = new AuthenticationServiceImpl(userDao);

    service.authenticate("legacy", "old-password");
    String storedPassword = userDao.findByUsername("legacy").orElseThrow().getPasswordHash();

    assertTrue(storedPassword.startsWith("pbkdf2_sha256$"));
    assertTrue(PasswordHasher.verify("old-password", storedPassword));
    assertThrows(
        AuthenticationException.class,
        () -> service.authenticate("legacy", "wrong-password"));
    assertEquals(
        storedPassword,
        userDao.findByUsername("legacy").orElseThrow().getPasswordHash());
  }

  @Test
  void profileUpdateChangesOnlyDisplayName(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO userDao = new UserDAO(support::openConnection);
    User user = new User(
        "profile-user",
        "profile@example.com",
        "0900000010",
        PasswordHasher.hash("old-password"),
        "Before",
        Instant.now(),
        true,
        Set.of(Role.BIDDER));
    user.setAvatarMediaId(42L);
    userDao.createUser(user);
    AuthenticationServiceImpl service = new AuthenticationServiceImpl(userDao);

    User updated = service.updateCurrentUserProfile(user.getId(), "  After  ");

    assertEquals("After", updated.getDisplayName());
    assertEquals(42L, updated.getAvatarMediaId());
    assertEquals("profile-user", updated.getUsername());
    assertEquals(Set.of(Role.BIDDER), updated.getRoles());
    assertTrue(PasswordHasher.verify("old-password", updated.getPasswordHash()));
  }

  @Test
  void profileUpdateRejectsBlankDisplayName(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO userDao = new UserDAO(support::openConnection);
    User user = new User(
        "blank-profile-user",
        "blank-profile@example.com",
        "0900000011",
        PasswordHasher.hash("old-password"),
        "Before",
        Instant.now(),
        true,
        Set.of(Role.BIDDER));
    userDao.createUser(user);
    AuthenticationServiceImpl service = new AuthenticationServiceImpl(userDao);

    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateCurrentUserProfile(user.getId(), "  "));
    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateCurrentUserProfile(user.getId(), "x".repeat(101)));
    assertEquals("Before", userDao.findById(user.getId()).orElseThrow().getDisplayName());
  }

  @Test
  void changingPasswordHashesNewPasswordAndRejectsWrongCurrentPassword(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO userDao = new UserDAO(support::openConnection);
    User user = new User(
        "password-user",
        "password@example.com",
        "0900000012",
        PasswordHasher.hash("old-password"),
        "Password User",
        Instant.now(),
        true,
        Set.of(Role.BIDDER));
    userDao.createUser(user);
    AuthenticationServiceImpl service = new AuthenticationServiceImpl(userDao);

    assertTrue(service.changePassword(user.getId(), "old-password", "new-password"));
    String newHash = userDao.findById(user.getId()).orElseThrow().getPasswordHash();
    assertTrue(PasswordHasher.verify("new-password", newHash));
    assertFalse(PasswordHasher.verify("old-password", newHash));
    assertThrows(
        AuthenticationException.class,
        () -> service.changePassword(user.getId(), "wrong-password", "another-password"));
    assertThrows(
        AuthenticationException.class,
        () -> service.authenticate("password-user", "old-password"));
    assertEquals(user.getId(), service.authenticate("password-user", "new-password").getId());
  }

  @Test
  void legacyPlaintextPasswordCanBeChangedAndIsStoredAsPbkdf2(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO userDao = new UserDAO(support::openConnection);
    User user = new User(
        "legacy-change-user",
        "legacy-change@example.com",
        "0900000015",
        "legacy-password",
        "Legacy User",
        Instant.now(),
        true,
        Set.of(Role.BIDDER));
    userDao.createUser(user);
    AuthenticationServiceImpl service = new AuthenticationServiceImpl(userDao);

    assertTrue(service.changePassword(user.getId(), "legacy-password", "replacement-password"));

    String storedPassword = userDao.findById(user.getId()).orElseThrow().getPasswordHash();
    assertTrue(storedPassword.startsWith("pbkdf2_sha256$"));
    assertTrue(PasswordHasher.verify("replacement-password", storedPassword));
    assertThrows(
        AuthenticationException.class,
        () -> service.authenticate("legacy-change-user", "legacy-password"));
    assertEquals(user.getId(), service.authenticate(
        "legacy-change-user", "replacement-password").getId());
  }

  @Test
  void concurrentPasswordUpdateReturnsConflict(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO backingDao = new UserDAO(support::openConnection);
    User user = new User(
        "racing-password-user",
        "racing-password@example.com",
        "0900000013",
        PasswordHasher.hash("old-password"),
        "Racing User",
        Instant.now(),
        true,
        Set.of(Role.BIDDER));
    backingDao.createUser(user);
    UserDAO racingDao = new UserDAO(support::openConnection) {
      @Override
      public boolean updatePasswordHash(
          long userId, String expectedPasswordValue, String newPasswordHash) {
        return false;
      }
    };
    AuthenticationServiceImpl service = new AuthenticationServiceImpl(racingDao);

    assertFalse(service.changePassword(user.getId(), "old-password", "new-password"));
    assertTrue(PasswordHasher.verify(
        "old-password",
        backingDao.findById(user.getId()).orElseThrow().getPasswordHash()));
  }

  @Test
  void profileWithoutAvatarRemainsReadable(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO userDao = new UserDAO(support::openConnection);
    User user = new User(
        "no-avatar-user",
        "no-avatar@example.com",
        "0900000014",
        "stored-hash",
        "No Avatar",
        Instant.now(),
        true,
        Set.of(Role.BIDDER));
    userDao.createUser(user);

    assertNull(userDao.findById(user.getId()).orElseThrow().getAvatarMediaId());
  }
}