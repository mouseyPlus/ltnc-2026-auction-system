package com.auction.database;

import com.auction.enums.Role;
import com.auction.model.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Provides SQLite persistence operations for users. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class UserDAO {

  private final ConnectionProvider connectionProvider;

  /**
   * Creates a user DAO with a connection provider.
   *
   * @param connectionProvider source of owned SQLite connections
   */
  public UserDAO(ConnectionProvider connectionProvider) {
    this.connectionProvider =
        Objects.requireNonNull(connectionProvider, "connectionProvider");
  }
  // CHECKSTYLE.ON: AbbreviationAsWordInName

  /**
   * Creates a user and all of its roles in one transaction.
   *
   * @param user new user with a null ID
   * @return generated positive user ID
   * @throws SQLException if insertion or transaction management fails
   * @throws IllegalArgumentException if user or creation arguments are invalid
   */
  public Long createUser(User user) throws SQLException {
    if (user == null) {
      throw new IllegalArgumentException("User must not be null");
    }
    if (user.getId() != null) {
      throw new IllegalArgumentException(
          "New users must not have a preassigned id");
    }
    Set<Role> roles = user.getRoles();
    if (roles == null || roles.isEmpty()) {
      throw new IllegalArgumentException("Roles must not be null or empty");
    }

    try (Connection connection = connectionProvider.getConnection()) {
      try {
        connection.setAutoCommit(false);

        long generatedId;
        try (PreparedStatement statement =
            connection.prepareStatement(
                """
                INSERT INTO USERS
                    (username, email, phone, password_hash,
                    display_name, created_at_utc, is_active, avatar_media_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                Statement.RETURN_GENERATED_KEYS)) {
          statement.setString(1, user.getUsername());
          statement.setString(2, user.getEmail());
          statement.setString(3, user.getPhone());
          statement.setString(4, user.getPasswordHash());
          statement.setString(5, user.getDisplayName());
          statement.setString(6, user.getCreatedAtUtc().toString());
          statement.setInt(7, user.isActive() ? 1 : 0);
          if (user.getAvatarMediaId() == null) {
            statement.setNull(8, Types.INTEGER);
          } else {
            statement.setLong(8, user.getAvatarMediaId());
          }
          statement.executeUpdate();

          generatedId = readGeneratedId(connection, statement);
        }

        try (PreparedStatement statement =
            connection.prepareStatement(
                "INSERT INTO USER_ROLES (user_id, role) VALUES (?, ?)")) {
          for (Role role : roles) {
            statement.setLong(1, generatedId);
            statement.setString(2, role.name());
            statement.executeUpdate();
          }
        }

        connection.commit();
        user.assignGeneratedId(generatedId);
        return generatedId;
      } catch (SQLException | RuntimeException failure) {
        rollback(connection, failure);
        throw failure;
      }
    }
  }

  /**
   * Retrieves a complete user by generated ID.
   *
   * @param id positive persisted user ID
   * @return user and complete role set, or empty if not found
   * @throws SQLException if lookup fails
   * @throws IllegalArgumentException if id is null or not positive
   */
  public Optional<User> findById(Long id) throws SQLException {
    if (id == null || id <= 0) {
      throw new IllegalArgumentException("User id must be positive");
    }

    try (Connection connection = connectionProvider.getConnection()) {
      User user;
      try (PreparedStatement statement =
          connection.prepareStatement(
              """
              SELECT user_id, username, email, phone, password_hash,
                     display_name, created_at_utc, is_active, avatar_media_id
              FROM USERS
              WHERE user_id = ?
              """)) {
        statement.setLong(1, id);
        try (ResultSet resultSet = statement.executeQuery()) {
          if (!resultSet.next()) {
            return Optional.empty();
          }
          user =
              new User(
                  resultSet.getLong("user_id"),
                  resultSet.getString("username"),
                  resultSet.getString("email"),
                  resultSet.getString("phone"),
                  resultSet.getString("password_hash"),
                  resultSet.getString("display_name"),
                  Instant.parse(resultSet.getString("created_at_utc")),
                  resultSet.getInt("is_active") == 1,
                  readRoles(connection, id));
          user.setAvatarMediaId(readOptionalLong(resultSet, "avatar_media_id"));
        }
      }
      return Optional.of(user);
    }
  }

  /**
   * Retrieves a complete user by username.
   *
   * @param username non-blank account username
   * @return user and complete role set, or empty if not found
   * @throws SQLException if lookup fails
   */
  public Optional<User> findByUsername(String username) throws SQLException {
    if (username == null || username.isBlank()) {
      return Optional.empty();
    }

    try (Connection connection = connectionProvider.getConnection()) {
      try (PreparedStatement statement = connection.prepareStatement(
          """
              SELECT user_id, username, email, phone, password_hash,
              display_name, created_at_utc, is_active, avatar_media_id
              FROM USERS
              WHERE username = ?
          """)) {
        statement.setString(1, username);

        try (ResultSet resultSet = statement.executeQuery()) {
          if (!resultSet.next()) {
            return Optional.empty();
          }

          long userId = resultSet.getLong("user_id");
          User user = new User(
              userId,
              resultSet.getString("username"),
              resultSet.getString("email"),
              resultSet.getString("phone"),
              resultSet.getString("password_hash"),
              resultSet.getString("display_name"),
              Instant.parse(resultSet.getString("created_at_utc")),
              resultSet.getInt("is_active") == 1,
              readRoles(connection, userId));
          user.setAvatarMediaId(readOptionalLong(resultSet, "avatar_media_id"));
          return Optional.of(user);
        }
      }
    }
  }
  /**
   * Retrieves a complete user by username, email, or phone number.
   *
   * @param identifier username, email, or phone number
   * @return user and complete role set, or empty if not found or ambiguous
   * @throws SQLException if lookup fails
   */

  public Optional<User> findByIdentifier(String identifier)
          throws SQLException {
    if (identifier == null || identifier.isBlank()) {
      return Optional.empty();
    }

    String normalizedIdentifier = identifier.trim();

    try (Connection connection = connectionProvider.getConnection()) {
      try (PreparedStatement statement =
                   connection.prepareStatement(
                           """
                           SELECT user_id, username, email, phone, password_hash,
                                  display_name, created_at_utc, is_active, avatar_media_id
                           FROM USERS
                           WHERE username = ? OR email = ? OR phone = ?
                           LIMIT 2
                           """)) {
        statement.setString(1, normalizedIdentifier);
        statement.setString(2, normalizedIdentifier);
        statement.setString(3, normalizedIdentifier);

        try (ResultSet resultSet = statement.executeQuery()) {
          if (!resultSet.next()) {
            return Optional.empty();
          }

          long userId = resultSet.getLong("user_id");
          String username = resultSet.getString("username");
          String email = resultSet.getString("email");
          String phone = resultSet.getString("phone");
          String passwordHash = resultSet.getString("password_hash");
          String displayName = resultSet.getString("display_name");
          Instant createdAtUtc =
                  Instant.parse(resultSet.getString("created_at_utc"));
          boolean active = resultSet.getInt("is_active") == 1;
          Long avatarMediaId = readOptionalLong(resultSet, "avatar_media_id");

          // Không chọn ngẫu nhiên nếu identifier trùng ở hai tài khoản khác nhau.
          if (resultSet.next()) {
            return Optional.empty();
          }

          User user =
                  new User(
                          userId,
                          username,
                          email,
                          phone,
                          passwordHash,
                          displayName,
                          createdAtUtc,
                          active,
                          readRoles(connection, userId));
          user.setAvatarMediaId(avatarMediaId);

          return Optional.of(user);
        }
      }
    }
  }

  /**
   * Replaces a user's stored password value only if it still matches the expected value.
   *
   * @param userId positive user ID
   * @param expectedPasswordValue current password value
   * @param newPasswordHash replacement password hash
   * @return {@code true} if the value was updated
   * @throws SQLException if the update fails
   */
  public boolean updatePasswordHash(
      long userId, String expectedPasswordValue, String newPasswordHash) throws SQLException {
    if (userId <= 0) {
      throw new IllegalArgumentException("User id must be positive");
    }
    Objects.requireNonNull(expectedPasswordValue, "expectedPasswordValue");
    Objects.requireNonNull(newPasswordHash, "newPasswordHash");

    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                UPDATE USERS
                SET password_hash = ?
                WHERE user_id = ? AND password_hash = ?
                """)) {
      statement.setString(1, newPasswordHash);
      statement.setLong(2, userId);
      statement.setString(3, expectedPasswordValue);
      return statement.executeUpdate() == 1;
    }
  }

  /**
   * Updates a user's display name without modifying any other profile field.
   *
   * @param userId positive user ID
   * @param displayName non-blank display name of at most 100 characters
   * @return {@code true} if a user row was updated
   * @throws SQLException if the update fails
   */
  public boolean updateProfile(long userId, String displayName) throws SQLException {
    if (userId <= 0) {
      throw new IllegalArgumentException("User id must be positive");
    }
    if (displayName == null || displayName.isBlank() || displayName.length() > 100) {
      throw new IllegalArgumentException("Display name must contain 1 to 100 characters");
    }

    try (Connection connection = connectionProvider.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                UPDATE USERS
                SET display_name = ?
                WHERE user_id = ?
                """)) {
      statement.setString(1, displayName);
      statement.setLong(2, userId);
      return statement.executeUpdate() == 1;
    }
  }

  /**
   * Updates editable profile fields for an existing user.
   *
   * @param userId positive user ID
   * @param displayName non-blank display name of at most 100 characters
   * @param email non-blank email address
   * @param phone non-blank phone number
   * @param avatarMediaId optional positive avatar media ID, or {@code null}
   * @return {@code true} if a user row was updated
   * @throws SQLException if the update fails or violates a unique constraint
   */
  public boolean updateProfile(
      long userId, String displayName, String email, String phone, Long avatarMediaId)
      throws SQLException {
    if (userId <= 0) {
      throw new IllegalArgumentException("userId must be positive");
    }
    if (displayName == null || displayName.isBlank() || displayName.length() > 100) {
      throw new IllegalArgumentException("displayName must contain 1 to 100 characters");
    }
    if (email == null || email.isBlank()) {
      throw new IllegalArgumentException("email must not be blank");
    }
    if (phone == null || phone.isBlank()) {
      throw new IllegalArgumentException("phone must not be blank");
    }
    if (avatarMediaId != null && avatarMediaId <= 0) {
      throw new IllegalArgumentException("avatarMediaId must be positive");
    }

    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 UPDATE USERS
                 SET display_name = ?, email = ?, phone = ?, avatar_media_id = ?
                 WHERE user_id = ?
                 """)) {
      statement.setString(1, displayName);
      statement.setString(2, email);
      statement.setString(3, phone);
      if (avatarMediaId == null) {
        statement.setNull(4, Types.INTEGER);
      } else {
        statement.setLong(4, avatarMediaId);
      }
      statement.setLong(5, userId);
      return statement.executeUpdate() == 1;
    }
  }

  /**
   * Updates a user's login username.
   *
   * @param userId positive user ID
   * @param username non-blank unique username of at most 50 characters
   * @return {@code true} if a user row was updated
   * @throws SQLException if the update fails or violates a unique constraint
   */
  public boolean updateUsername(long userId, String username) throws SQLException {
    if (userId <= 0) {
      throw new IllegalArgumentException("User id must be positive");
    }
    if (username == null || username.isBlank() || username.length() > 50) {
      throw new IllegalArgumentException("Username must contain 1 to 50 characters");
    }

    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 UPDATE USERS
                 SET username = ?
                 WHERE user_id = ?
                 """)) {
      statement.setString(1, username);
      statement.setLong(2, userId);
      return statement.executeUpdate() == 1;
    }
  }

  private static Long readOptionalLong(ResultSet resultSet, String column)
      throws SQLException {
    long value = resultSet.getLong(column);
    return resultSet.wasNull() ? null : value;
  }

  private long readGeneratedId(
      Connection connection,
      PreparedStatement insertStatement) throws SQLException {
    try (ResultSet generatedKeys = insertStatement.getGeneratedKeys()) {
      if (generatedKeys.next()) {
        long id = generatedKeys.getLong(1);
        if (id > 0) {
          return id;
        }
      }
    }

    try (Statement statement = connection.createStatement();
        ResultSet resultSet =
            statement.executeQuery("SELECT last_insert_rowid()")) {
      if (resultSet.next()) {
        long id = resultSet.getLong(1);
        if (id > 0) {
          return id;
        }
      }
    }
    throw new SQLException("SQLite did not return a generated user id");
  }

  private Set<Role> readRoles(Connection connection, long userId)
      throws SQLException {
    Set<Role> roles = new LinkedHashSet<>();
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT role FROM USER_ROLES WHERE user_id = ?")) {
      statement.setLong(1, userId);
      try (ResultSet resultSet = statement.executeQuery()) {
        while (resultSet.next()) {
          roles.add(Role.valueOf(resultSet.getString("role")));
        }
      }
    }
    return roles;
  }

  private void rollback(
      Connection connection,
      Throwable failure) {
    try {
      connection.rollback();
    } catch (SQLException rollbackFailure) {
      failure.addSuppressed(rollbackFailure);
    }
  }

}
