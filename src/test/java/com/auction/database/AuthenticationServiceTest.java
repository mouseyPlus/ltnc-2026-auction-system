package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.enums.Role;
import com.auction.exceptions.AuthenticationException;
import com.auction.model.User;
import com.auction.network.AuctionMessage;
import com.auction.network.AuctionServiceGateway;
import com.auction.network.AuctionServiceGatewayImpl;
import com.auction.service.AuctionServiceImplement;
import com.auction.service.AuthenticationServiceImpl;
import com.auction.service.PasswordHasher;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.HashSet;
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

  @Test
  void gatewayRegistrationHashesPasswordAndPersistsOnlyBidderAndSellerRoles(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO userDao = new UserDAO(support::openConnection);
    AuctionServiceGateway gateway = createGateway(support, userDao);

    AuctionServiceGateway.RegisterResult registered = gateway.register(
        "registered-user", "0912345678", "registered@example.com", "plain-secret");

    assertTrue(registered.isRegistered());
    assertNotNull(registered.getUserId());
    User persisted = userDao.findById(registered.getUserId()).orElseThrow();
    assertFalse("plain-secret".equals(persisted.getPasswordHash()));
    assertTrue(persisted.getPasswordHash().startsWith("pbkdf2_sha256$"));
    assertTrue(PasswordHasher.verify("plain-secret", persisted.getPasswordHash()));
    assertEquals(Set.of(Role.BIDDER, Role.SELLER), persisted.getRoles());
    assertFalse(persisted.getRoles().contains(Role.ADMIN));
    assertEquals(
        Set.of("BIDDER", "SELLER"), storedRoleNames(support, registered.getUserId()));

    AuctionServiceGateway.AuthResult authentication =
        gateway.authenticate("registered-user", "plain-secret");
    assertTrue(authentication.isAuthenticated());
    assertEquals("SELLER", authentication.getRole());
  }

  @Test
  void duplicateRegistrationThroughRealGatewayFailsWithoutDuplicateRows(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO userDao = new UserDAO(support::openConnection);
    AuctionServiceGateway gateway = createGateway(support, userDao);

    AuctionServiceGateway.RegisterResult first = gateway.register(
        "duplicate-user", "0912345679", "duplicate@example.com", "first-secret");
    assertTrue(first.isRegistered());

    AuctionServiceGateway.RegisterResult duplicateUsername = gateway.register(
        "duplicate-user", "0912345680", "other@example.com", "other-secret");
    assertFalse(duplicateUsername.isRegistered());
    assertNull(duplicateUsername.getUserId());
    assertEquals(AuctionMessage.ERR_INVALID_REQUEST, duplicateUsername.getReasonCode());
    assertEquals("Username, email, or phone already exists", duplicateUsername.getMessage());

    AuctionServiceGateway.RegisterResult duplicateEmail = gateway.register(
        "other-user", "0912345681", "duplicate@example.com", "other-secret");
    assertFalse(duplicateEmail.isRegistered());
    assertNull(duplicateEmail.getUserId());
    assertEquals(AuctionMessage.ERR_INVALID_REQUEST, duplicateEmail.getReasonCode());

    AuctionServiceGateway.RegisterResult duplicatePhone = gateway.register(
        "another-user", "0912345679", "another@example.com", "other-secret");
    assertFalse(duplicatePhone.isRegistered());
    assertNull(duplicatePhone.getUserId());
    assertEquals(AuctionMessage.ERR_INVALID_REQUEST, duplicatePhone.getReasonCode());

    assertEquals(1L, countRows(support, "USERS"));
    assertEquals(2L, countRows(support, "USER_ROLES"));
  }

  @Test
  void inactiveAccountCannotAuthenticateAndGatewayReturnsForbidden(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    UserDAO userDao = new UserDAO(support::openConnection);
    User inactive = new User(
        "inactive-user",
        "inactive@example.com",
        "0912345682",
        PasswordHasher.hash("inactive-secret"),
        "Inactive User",
        Instant.now(),
        false,
        Set.of(Role.BIDDER));
    userDao.createUser(inactive);
    AuthenticationServiceImpl service = new AuthenticationServiceImpl(userDao);
    AuctionServiceGateway gateway = createGateway(support, userDao);

    AuthenticationException serviceFailure = assertThrows(
        AuthenticationException.class,
        () -> service.authenticate("inactive-user", "inactive-secret"));
    assertEquals("User account is inactive", serviceFailure.getMessage());

    AuctionServiceGateway.AuthResult result =
        gateway.authenticate("inactive-user", "inactive-secret");
    assertFalse(result.isAuthenticated());
    assertNull(result.getUserId());
    assertEquals(AuctionMessage.ERR_FORBIDDEN, result.getReasonCode());
  }

  private static AuctionServiceGateway createGateway(
      DatabaseTestSupport support, UserDAO userDao) {
    AuctionServiceImplement auctionService = new AuctionServiceImplement(
        new AuctionDAO(support::openConnection),
        new BidDAO(support::openConnection),
        new ItemDAO(support::openConnection));
    return new AuctionServiceGatewayImpl(
        auctionService, new AuthenticationServiceImpl(userDao), null);
  }

  private static Set<String> storedRoleNames(DatabaseTestSupport support, long userId)
      throws Exception {
    Set<String> roles = new HashSet<>();
    try (Connection connection = support.openConnection();
        PreparedStatement statement = connection.prepareStatement(
            "SELECT role FROM USER_ROLES WHERE user_id = ?")) {
      statement.setLong(1, userId);
      try (ResultSet rows = statement.executeQuery()) {
        while (rows.next()) {
          roles.add(rows.getString(1));
        }
      }
    }
    return roles;
  }

  private static long countRows(DatabaseTestSupport support, String table) throws Exception {
    try (Connection connection = support.openConnection();
        Statement statement = connection.createStatement();
        ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
      assertTrue(rows.next());
      return rows.getLong(1);
    }
  }
}