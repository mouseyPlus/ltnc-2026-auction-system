package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseInitializerVersionTest {

  @Test
  void versionOneDatabaseWithAllApplicationTablesMissingIsRejected(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("missing-tables.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.execute("PRAGMA user_version = 1");

      assertThrows(
          SQLException.class,
          () -> DatabaseInitializer.initialize(connection));

      try (ResultSet tables =
               statement.executeQuery(
                   "SELECT COUNT(*) FROM sqlite_master "
                       + "WHERE type = 'table' AND ("
                       + "name = 'USERS' OR name = 'USER_ROLES' "
                       + "OR name = 'ITEMS' OR name = 'AUCTIONS' "
                       + "OR name = 'BIDS')")) {
        assertTrue(tables.next());
        assertEquals(0, tables.getInt(1));
      }
      try (ResultSet version =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(1, version.getInt(1));
      }
    }
  }

  @Test
  void genuinelyEmptyVersionZeroDatabaseInitializesSuccessfully(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("fresh.db").toAbsolutePath());
         Statement statement = connection.createStatement();
         ResultSet version =
             statement.executeQuery("PRAGMA user_version")) {
      assertTrue(version.next());
      assertEquals(0, version.getInt(1));
    }

    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("fresh.db").toAbsolutePath())) {
      try (Statement statement = connection.createStatement();
           ResultSet applicationTables =
               statement.executeQuery(
                   "SELECT COUNT(*) FROM sqlite_master "
                       + "WHERE type = 'table' AND name IN "
                       + "(\"USERS\", \"USER_ROLES\", \"ITEMS\", "
                       + "\"AUCTIONS\", \"BIDS\")")) {
        assertTrue(applicationTables.next());
        assertEquals(0, applicationTables.getInt(1));
      }

      DatabaseInitializer.initialize(connection);
    }

    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("fresh.db").toAbsolutePath());
         Statement statement = connection.createStatement();
         ResultSet version =
             statement.executeQuery("PRAGMA user_version")) {
      assertTrue(version.next());
      assertEquals(13, version.getInt(1));
    }
  }

  @Test
  void freshDatabaseInitializesAtVersionTwelve(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement();
         ResultSet resultSet =
             statement.executeQuery("PRAGMA user_version")) {
      assertTrue(resultSet.next());
      assertEquals(13, resultSet.getInt(1));
    }

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement();
         ResultSet columns = statement.executeQuery("PRAGMA table_info(ITEMS)")) {
      Set<String> newColumns = new LinkedHashSet<>();
      while (columns.next()) {
        String name = columns.getString("name");
        if ("location".equals(name)
            || "image_path".equals(name)
            || "owner_name".equals(name)
            || "owner_email".equals(name)
            || "owner_phone".equals(name)) {
          newColumns.add(name);
          assertEquals("TEXT", columns.getString("type"));
          assertEquals(0, columns.getInt("notnull"));
          assertNull(columns.getString("dflt_value"));
        }
      }
      assertEquals(
          Set.of(
              "location", "image_path", "owner_name", "owner_email", "owner_phone"),
          newColumns);
    }

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement();
         ResultSet columns = statement.executeQuery("PRAGMA table_info(AUCTION_SESSIONS)")) {
      Set<String> sessionColumns = new LinkedHashSet<>();
      while (columns.next()) {
        String name = columns.getString("name");
        if ("location".equals(name) || "viewing_time".equals(name)) {
          sessionColumns.add(name);
          assertEquals("TEXT", columns.getString("type"));
          assertEquals(0, columns.getInt("notnull"));
          assertNull(columns.getString("dflt_value"));
        }
      }
      assertEquals(Set.of("location", "viewing_time"), sessionColumns);
    }
  }

  @Test
  void freshInitializationCanBeRepeated(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);

    try (Connection connection = support.openConnection()) {
      DatabaseInitializer.initialize(connection);
      DatabaseInitializer.initialize(connection);
    }

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement();
         ResultSet resultSet =
             statement.executeQuery("PRAGMA user_version")) {
      assertTrue(resultSet.next());
      assertEquals(13, resultSet.getInt(1));
    }
  }

  @Test
  void versionSixMigrationPreservesAvatarAndLegacyImagePath(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO USERS (
              user_id, username, email, phone, password_hash, display_name,
              created_at_utc, avatar_media_id
          ) VALUES (
              1, 'profile', 'profile@example.com', '0900000001', 'hash', 'Profile',
              '2026-01-01T00:00:00Z', 987654
          )
          """);
      statement.executeUpdate(
          """
          INSERT INTO ITEMS (
              item_id, owner_id, name, category, created_at_utc, image_path
          ) VALUES (10, 1, 'Legacy item', 'ART', '2026-01-01T00:00:00Z',
                    'legacy/images/item.jpg')
          """);
      statement.execute("DROP TABLE MEDIA_UPLOAD_CHUNKS");
      statement.execute("DROP TABLE ITEM_MEDIA");
      statement.execute("DROP TABLE MEDIA");
      statement.execute("PRAGMA user_version = 6");

      DatabaseInitializer.initialize(connection);
      DatabaseInitializer.initialize(connection);

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
      try (ResultSet user =
               statement.executeQuery(
                   "SELECT password_hash, display_name, avatar_media_id "
                       + "FROM USERS WHERE user_id = 1")) {
        assertTrue(user.next());
        assertEquals("hash", user.getString("password_hash"));
        assertEquals("Profile", user.getString("display_name"));
        assertEquals(987654L, user.getLong("avatar_media_id"));
      }
      try (ResultSet item =
               statement.executeQuery(
                   "SELECT image_path FROM ITEMS WHERE item_id = 10")) {
        assertTrue(item.next());
        assertEquals("legacy/images/item.jpg", item.getString("image_path"));
      }
      try (ResultSet avatarForeignKeys =
               statement.executeQuery("PRAGMA foreign_key_list(USERS)")) {
        while (avatarForeignKeys.next()) {
          assertFalse("avatar_media_id".equals(avatarForeignKeys.getString("from")));
        }
      }
    }
  }

  @Test
  void freshSchemaAndVersionSixMigrationHaveIdenticalVersionSevenMediaConstraints(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport freshSupport =
        new DatabaseTestSupport(temporaryDirectory.resolve("fresh"));
    DatabaseTestSupport migratedSupport =
        new DatabaseTestSupport(temporaryDirectory.resolve("migrated"));

    try (Connection connection = migratedSupport.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE ITEM_MEDIA");
      statement.execute("DROP TABLE MEDIA_UPLOAD_CHUNKS");
      statement.execute("DROP TABLE MEDIA");
      statement.execute("PRAGMA user_version = 6");
      DatabaseInitializer.initialize(connection);
    }

    Map<String, String> freshDefinitions;
    try (Connection connection = freshSupport.openConnection()) {
      freshDefinitions = mediaSchemaDefinitions(connection);
    }
    Map<String, String> migratedDefinitions;
    try (Connection connection = migratedSupport.openConnection()) {
      migratedDefinitions = mediaSchemaDefinitions(connection);
    }

    assertEquals(freshDefinitions, migratedDefinitions);
  }

  @Test
  void failedVersionSixMigrationRollsBackTablesAndVersion(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE MEDIA_UPLOAD_CHUNKS");
      statement.execute("DROP TABLE ITEM_MEDIA");
      statement.execute("DROP TABLE MEDIA");
      statement.execute("CREATE TABLE MEDIA (media_id INTEGER PRIMARY KEY, upload_id TEXT)");
      statement.execute("PRAGMA user_version = 6");

      assertThrows(SQLException.class, () -> DatabaseInitializer.initialize(connection));

      assertFalse(tableExists(statement, "MEDIA_UPLOAD_CHUNKS"));
      assertFalse(tableExists(statement, "ITEM_MEDIA"));
      assertTrue(columnExists(statement, "MEDIA", "upload_id"));
      assertFalse(columnExists(statement, "MEDIA", "state"));
      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(6, version.getInt(1));
      }
      assertTrue(connection.getAutoCommit());
    }
  }

  @Test
  void incompatibleVersionSevenSchemaIsRejected(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("DROP INDEX ux_item_media_cover");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("ux_item_media_cover"));
    }
  }

  @Test
  void versionSevenSchemaWithIncorrectForeignKeyDeleteActionIsRejected(
      @TempDir Path temporaryDirectory) throws Exception {
    String schema = loadUnmodifiedSchema();
    String expectedForeignKey =
        "FOREIGN KEY (uploaded_by_user_id) REFERENCES USERS (user_id) ON DELETE RESTRICT";
    assertTrue(schema.contains(expectedForeignKey));
    String incompatibleSchema =
        schema.replace(
            expectedForeignKey,
            "FOREIGN KEY (uploaded_by_user_id) REFERENCES USERS (user_id) ON DELETE CASCADE");

    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("incorrect-fk-action.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(incompatibleSchema);
      statement.execute("PRAGMA user_version = 7");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("ON DELETE RESTRICT"));
      assertTrue(failure.getMessage().contains("MEDIA.uploaded_by_user_id"));
    }
  }

  @Test
  void versionSevenMigratesToElevenWithoutChangingExistingData(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO USERS (
              user_id, username, email, phone, password_hash, display_name,
              created_at_utc, avatar_media_id
          ) VALUES (
              1, 'favorite-owner', 'owner@example.test', '0900000001', 'hash', 'Owner',
              '2026-01-01T00:00:00Z', 30
          )
          """);
      statement.executeUpdate(
          """
          INSERT INTO ITEMS (
              item_id, owner_id, name, description, location, category,
              created_at_utc, is_active, image_path
          ) VALUES (
              10, 1, 'Migrated item', 'Description', 'Hanoi', 'ART',
              '2026-01-02T00:00:00Z', 0, 'legacy/path.jpg'
          )
          """);
      statement.executeUpdate(
          """
          INSERT INTO AUCTIONS (
              auction_id, item_id, seller_id, starting_price_vnd,
              start_time_utc, end_time_utc, status
          ) VALUES (
              20, 10, 1, 100, '2026-01-03T00:00:00Z',
              '2026-01-04T00:00:00Z', 'FINISHED'
          )
          """);
      statement.executeUpdate(
          """
          INSERT INTO MEDIA (
              media_id, upload_id, uploaded_by_user_id, storage_key, state,
              expected_size_bytes, next_offset, size_bytes, content_type, sha256,
              created_at_utc, expires_at_utc, completed_at_utc
          ) VALUES (
              30, '00000000-0000-0000-0000-000000000030', 1,
              '00000000-0000-0000-0000-000000000031', 'READY',
              1, 1, 1, 'image/png',
              '0000000000000000000000000000000000000000000000000000000000000000',
              '2026-01-01T00:00:00Z', '2026-02-01T00:00:00Z', '2026-01-01T00:00:01Z'
          )
          """);
      statement.executeUpdate(
          "INSERT INTO ITEM_MEDIA (item_id, media_id, position, is_cover) "
              + "VALUES (10, 30, 0, 1)");
      statement.execute("DROP TABLE USER_FAVORITES");
      statement.execute("PRAGMA user_version = 7");

      DatabaseInitializer.initialize(connection);

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
      try (ResultSet rows =
          statement.executeQuery(
              """
              SELECT u.display_name, u.avatar_media_id, i.name, i.is_active,
                     i.image_path, i.owner_name, i.owner_email, i.owner_phone,
                     a.status, m.state, im.is_cover
              FROM USERS u
              JOIN ITEMS i ON i.owner_id = u.user_id
              JOIN AUCTIONS a ON a.item_id = i.item_id
              JOIN ITEM_MEDIA im ON im.item_id = i.item_id
              JOIN MEDIA m ON m.media_id = im.media_id
              WHERE u.user_id = 1 AND i.item_id = 10 AND a.auction_id = 20
              """)) {
        assertTrue(rows.next());
        assertEquals("Owner", rows.getString("display_name"));
        assertEquals(30, rows.getLong("avatar_media_id"));
        assertEquals("Migrated item", rows.getString("name"));
        assertEquals(0, rows.getInt("is_active"));
        assertEquals("legacy/path.jpg", rows.getString("image_path"));
        assertEquals("Owner", rows.getString("owner_name"));
        assertEquals("owner@example.test", rows.getString("owner_email"));
        assertEquals("0900000001", rows.getString("owner_phone"));
        assertEquals("FINISHED", rows.getString("status"));
        assertEquals("READY", rows.getString("state"));
        assertEquals(1, rows.getInt("is_cover"));
        assertFalse(rows.next());
      }
      assertTrue(tableExists(statement, "USER_FAVORITES"));
      assertTrue(tableExists(statement, "USER_SESSION_FAVORITES"));
      assertTrue(tableExists(statement, "LISTING_SUBMISSIONS"));
      assertTrue(tableExists(statement, "ITEM_DETAILS"));
      assertTrue(tableExists(statement, "LISTING_CONTACTS"));
      try (ResultSet violations = statement.executeQuery("PRAGMA foreign_key_check")) {
        assertFalse(violations.next());
      }
    }
  }

  @Test
  void versionFiveMigrationAddsNullableAvatarColumnAndPreservesUsers(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          "INSERT INTO USERS (username, email, phone, password_hash, display_name, "
              + "created_at_utc) VALUES "
              + "('profile', 'profile@example.com', '0900000099', 'hash', 'Profile', "
              + "'2026-01-01T00:00:00Z')");
      statement.execute("ALTER TABLE USERS DROP COLUMN avatar_media_id");
      statement.execute("PRAGMA user_version = 5");

      DatabaseInitializer.initialize(connection);

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
      try (ResultSet user =
               statement.executeQuery(
                   "SELECT user_id, username, avatar_media_id FROM USERS")) {
        assertTrue(user.next());
        assertEquals(1L, user.getLong("user_id"));
        assertEquals("profile", user.getString("username"));
        assertNull(user.getObject("avatar_media_id"));
      }
    }
  }

  @Test
  void versionFourMigrationPreservesAuctionsAndBids(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("version-four.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadSchema());
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES "
              + "(1, 'user1', 'user1@example.com', '0900000001', 'hash', "
              + "'User 1', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO ITEMS (item_id, owner_id, name, category, created_at_utc) "
              + "VALUES (10, 1, 'Item 10', 'ART', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO AUCTIONS (auction_id, item_id, seller_id, "
              + "starting_price_vnd, start_time_utc, end_time_utc, status) "
              + "VALUES (20, 10, 1, 100, '2026-01-01T00:00:00Z', "
              + "'2026-01-02T00:00:00Z', 'FINISHED')");
      statement.executeUpdate(
          "INSERT INTO BIDS (bid_id, auction_id, bidder_id, amount_vnd, "
              + "bid_time_utc) VALUES "
              + "(30, 20, 1, 300, '2026-01-01T12:00:00Z')");
      statement.execute("PRAGMA user_version = 4");

      DatabaseInitializer.initialize(connection);

      try (ResultSet auction =
               statement.executeQuery(
                   "SELECT auction_id, start_time_utc, end_time_utc, status, session_id "
                       + "FROM AUCTIONS WHERE auction_id = 20")) {
        assertTrue(auction.next());
        assertEquals(20, auction.getInt("auction_id"));
        assertEquals("2026-01-01T00:00:00Z", auction.getString("start_time_utc"));
        assertEquals("2026-01-02T00:00:00Z", auction.getString("end_time_utc"));
        assertEquals("FINISHED", auction.getString("status"));
        assertNull(auction.getString("session_id"));
      }
      try (ResultSet bid =
               statement.executeQuery(
                   "SELECT bid_id, auction_id, amount_vnd, bid_time_utc "
                       + "FROM BIDS WHERE bid_id = 30")) {
        assertTrue(bid.next());
        assertEquals(30, bid.getInt("bid_id"));
        assertEquals(20, bid.getInt("auction_id"));
        assertEquals(300, bid.getInt("amount_vnd"));
        assertEquals("2026-01-01T12:00:00Z", bid.getString("bid_time_utc"));
      }
      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
      try (ResultSet violations = statement.executeQuery("PRAGMA foreign_key_check")) {
        assertFalse(violations.next());
      }
    }
  }

  @Test
  void failedVersionFourMigrationRollsBackSchemaAndVersion(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("version-four-rollback.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadSchema());
      statement.execute("CREATE INDEX idx_auctions_session_id ON AUCTIONS(item_id)");
      statement.execute("PRAGMA user_version = 4");

      assertThrows(SQLException.class, () -> DatabaseInitializer.initialize(connection));

      assertFalse(tableExists(statement, "AUCTION_SESSIONS"));
      assertFalse(columnExists(statement, "AUCTIONS", "session_id"));
      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(4, version.getInt(1));
      }
      assertTrue(connection.getAutoCommit());
    }
  }

  @Test
  void versionThreeMigrationPreservesItemsAndAddsNullableColumns(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("version-three.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadVersionThreeSchema());
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES "
              + "(1, 'user1', 'user1@example.com', '0900000001', 'hash', "
              + "'User 1', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO ITEMS (item_id, owner_id, name, description, category, "
              + "created_at_utc, is_active) VALUES "
              + "(10, 1, 'Item 10', 'Original description', 'ART', "
              + "'2026-01-01T00:00:00Z', 0)");
      statement.execute("PRAGMA user_version = 3");

      DatabaseInitializer.initialize(connection);

      try (ResultSet item =
               statement.executeQuery(
                   "SELECT item_id, owner_id, name, description, category, "
                       + "created_at_utc, is_active, location, image_path "
                       + "FROM ITEMS WHERE item_id = 10")) {
        assertTrue(item.next());
        assertEquals(10, item.getInt("item_id"));
        assertEquals(1, item.getInt("owner_id"));
        assertEquals("Item 10", item.getString("name"));
        assertEquals("Original description", item.getString("description"));
        assertEquals("ART", item.getString("category"));
        assertEquals("2026-01-01T00:00:00Z", item.getString("created_at_utc"));
        assertEquals(0, item.getInt("is_active"));
        assertNull(item.getString("location"));
        assertNull(item.getString("image_path"));
        assertFalse(item.next());
      }

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }

      DatabaseInitializer.initialize(connection);
      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
    }
  }

  @Test
  void failedVersionThreeMigrationRollsBackSchemaAndVersion(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("version-three-rollback.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadVersionThreeSchema());
      statement.execute("ALTER TABLE ITEMS ADD COLUMN image_path TEXT DEFAULT ''");
      statement.execute("PRAGMA user_version = 3");

      assertThrows(SQLException.class, () -> DatabaseInitializer.initialize(connection));

      Set<String> itemColumns = new LinkedHashSet<>();
      try (ResultSet columns = statement.executeQuery("PRAGMA table_info(ITEMS)")) {
        while (columns.next()) {
          itemColumns.add(columns.getString("name"));
        }
      }
      assertFalse(itemColumns.contains("location"));
      assertTrue(itemColumns.contains("image_path"));
      assertTrue(connection.getAutoCommit());

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(3, version.getInt(1));
      }
    }
  }

  @Test
  void compatibleVersionZeroDatabaseIsAdoptedWithoutLosingData(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("compatible-v0.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadSchema());
      statement.execute("PRAGMA user_version = 0");
      statement.executeUpdate(
          "INSERT INTO USERS "
              + "(username, email, phone, password_hash, display_name, "
              + "created_at_utc, is_active) "
              + "VALUES ('preserved', 'preserved@example.com', '0900000001', "
              + "'hash', 'Preserved User', '2026-01-01T00:00:00Z', 1)");

      DatabaseInitializer.initialize(connection);

      try (ResultSet resultSet =
               statement.executeQuery(
                   "SELECT username, email, phone FROM USERS "
                       + "WHERE username = 'preserved'")) {
        assertTrue(resultSet.next());
        assertEquals("preserved", resultSet.getString(1));
        assertEquals("preserved@example.com", resultSet.getString(2));
        assertEquals("0900000001", resultSet.getString(3));
      }

      try (ResultSet versionResult =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(versionResult.next());
        assertEquals(13, versionResult.getInt(1));
      }
    }
  }

  @Test
  void versionOneMigrationPreservesAuctionBidAndIndexData(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("migration.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadVersionOneSchema());
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES "
              + "(1, 'user1', 'user1@example.com', '0900000001', 'hash', "
              + "'User 1', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO ITEMS (item_id, owner_id, name, description, category, "
              + "created_at_utc, is_active) VALUES "
              + "(10, 1, 'Item 10', 'Preserved item description', 'ART', "
              + "'2026-01-01T00:00:00Z', 0)");
      statement.executeUpdate(
          "INSERT INTO AUCTIONS (auction_id, item_id, seller_id, "
              + "starting_price_vnd, start_time_utc, end_time_utc, status) "
              + "VALUES (20, 10, 1, 100, '2026-01-01T00:00:00Z', "
              + "'2026-01-02T00:00:00Z', 'PAID'), "
              + "(21, 10, 1, 200, '2026-01-01T00:00:00Z', "
              + "'2026-01-02T00:00:00Z', 'FINISHED')");
      statement.executeUpdate(
          "INSERT INTO BIDS (bid_id, auction_id, bidder_id, amount_vnd, "
              + "bid_time_utc) VALUES "
              + "(30, 20, 1, 300, '2026-01-01T12:00:00Z')");
      statement.execute("PRAGMA user_version = 1");

      DatabaseInitializer.initialize(connection);

      try (ResultSet item =
               statement.executeQuery(
                   "SELECT item_id, owner_id, name, description, category, "
                       + "created_at_utc, is_active FROM ITEMS WHERE item_id = 10")) {
        assertTrue(item.next());
        assertEquals(10, item.getInt("item_id"));
        assertEquals(1, item.getInt("owner_id"));
        assertEquals("Item 10", item.getString("name"));
        assertEquals("Preserved item description", item.getString("description"));
        assertEquals("ART", item.getString("category"));
        assertEquals("2026-01-01T00:00:00Z", item.getString("created_at_utc"));
        assertEquals(0, item.getInt("is_active"));
        assertFalse(item.next());
      }

      try (ResultSet auctions =
               statement.executeQuery(
                   "SELECT auction_id, status FROM AUCTIONS ORDER BY auction_id")) {
        assertTrue(auctions.next());
        assertEquals(20, auctions.getInt("auction_id"));
        assertEquals("FINISHED", auctions.getString("status"));
        assertTrue(auctions.next());
        assertEquals(21, auctions.getInt("auction_id"));
        assertEquals("FINISHED", auctions.getString("status"));
        assertFalse(auctions.next());
      }
      try (ResultSet bids =
               statement.executeQuery(
                   "SELECT bid_id, auction_id FROM BIDS WHERE bid_id = 30")) {
        assertTrue(bids.next());
        assertEquals(30, bids.getInt("bid_id"));
        assertEquals(20, bids.getInt("auction_id"));
      }
      try (ResultSet indexes =
               statement.executeQuery(
                   "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' "
                       + "AND name IN ('ux_auctions_active_item', "
                       + "'idx_auctions_item_id', "
                       + "'idx_auctions_status_start_time', "
                       + "'idx_bids_auction_time', 'idx_bids_bidder_time', "
                       + "'idx_bids_auction_amount')")) {
        assertTrue(indexes.next());
        assertEquals(6, indexes.getInt(1));
      }
      try (ResultSet violations =
               statement.executeQuery("PRAGMA foreign_key_check")) {
        assertFalse(violations.next());
      }
      try (ResultSet version =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
    }
  }

  @Test
  void versionTwoCategoryMigrationPreservesItemsAndUpdatesCheck(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("category-migration.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadLegacyCategorySchema());
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES "
              + "(1, 'user1', 'user1@example.com', '0900000001', 'hash', "
              + "'User 1', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO ITEMS "
              + "(item_id, owner_id, name, description, category, "
              + "created_at_utc, is_active) "
              + "VALUES (10, 1, 'Item 10', 'Original description', 'ART', "
              + "'2026-01-01T00:00:00Z', 0), "
              + "(11, 1, 'Item 11', NULL, 'VEHICLE', "
              + "'2026-01-02T00:00:00Z', 1)");
      statement.executeUpdate(
          "INSERT INTO AUCTIONS "
              + "(auction_id, item_id, seller_id, starting_price_vnd, "
              + "start_time_utc, end_time_utc, status) "
              + "VALUES (20, 10, 1, 1500, '2026-01-03T00:00:00Z', "
              + "'2026-01-04T00:00:00Z', 'FINISHED')");
      statement.execute("PRAGMA user_version = 2");

      DatabaseInitializer.initialize(connection);

      try (ResultSet columns = statement.executeQuery("PRAGMA table_info(ITEMS)")) {
        Set<String> nullableMetadataColumns = new LinkedHashSet<>();
        while (columns.next()) {
          String name = columns.getString("name");
          if ("location".equals(name) || "image_path".equals(name)) {
            assertEquals(0, columns.getInt("notnull"));
            nullableMetadataColumns.add(name);
          }
        }
        assertEquals(Set.of("location", "image_path"), nullableMetadataColumns);
      }

      try (ResultSet items =
               statement.executeQuery(
                   "SELECT item_id, owner_id, name, description, category, "
                       + "created_at_utc, is_active, location, image_path "
                       + "FROM ITEMS ORDER BY item_id")) {
        assertTrue(items.next());
        assertEquals(10, items.getInt("item_id"));
        assertEquals(1, items.getInt("owner_id"));
        assertEquals("Item 10", items.getString("name"));
        assertEquals("Original description", items.getString("description"));
        assertEquals("ART", items.getString("category"));
        assertEquals("2026-01-01T00:00:00Z", items.getString("created_at_utc"));
        assertEquals(0, items.getInt("is_active"));
        assertNull(items.getString("location"));
        assertNull(items.getString("image_path"));
        assertTrue(items.next());
        assertEquals(11, items.getInt("item_id"));
        assertEquals(1, items.getInt("owner_id"));
        assertEquals("Item 11", items.getString("name"));
        assertNull(items.getString("description"));
        assertEquals("VEHICLE", items.getString("category"));
        assertEquals("2026-01-02T00:00:00Z", items.getString("created_at_utc"));
        assertEquals(1, items.getInt("is_active"));
        assertNull(items.getString("location"));
        assertNull(items.getString("image_path"));
        assertFalse(items.next());
      }
      try (ResultSet auctions =
               statement.executeQuery(
                   "SELECT auction_id, item_id, seller_id, starting_price_vnd, "
                       + "start_time_utc, end_time_utc, status FROM AUCTIONS "
                       + "WHERE auction_id = 20")) {
        assertTrue(auctions.next());
        assertEquals(20, auctions.getInt("auction_id"));
        assertEquals(10, auctions.getInt("item_id"));
        assertEquals(1, auctions.getInt("seller_id"));
        assertEquals(1500, auctions.getInt("starting_price_vnd"));
        assertEquals("2026-01-03T00:00:00Z", auctions.getString("start_time_utc"));
        assertEquals("2026-01-04T00:00:00Z", auctions.getString("end_time_utc"));
        assertEquals("FINISHED", auctions.getString("status"));
        assertFalse(auctions.next());
      }
      try (ResultSet violations =
               statement.executeQuery("PRAGMA foreign_key_check")) {
        assertFalse(violations.next());
      }
      try (ResultSet foreignKeys =
               statement.executeQuery("PRAGMA foreign_key_list(AUCTIONS)")) {
        boolean referencesItems = false;
        while (foreignKeys.next()) {
          if ("ITEMS".equalsIgnoreCase(foreignKeys.getString("table"))
              && "item_id".equalsIgnoreCase(foreignKeys.getString("from"))
              && "item_id".equalsIgnoreCase(foreignKeys.getString("to"))) {
            referencesItems = true;
          }
        }
        assertTrue(referencesItems);
      }
      try (ResultSet schema =
               statement.executeQuery(
                   "SELECT sql FROM sqlite_master WHERE type = 'table' "
                       + "AND name = 'ITEMS'")) {
        assertTrue(schema.next());
        assertTrue(schema.getString("sql").contains("'JEWELRY'"));
        assertFalse(schema.getString("sql").contains("'ELECTRONICS'"));
      }
      try (ResultSet version =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
      try (ResultSet ownerIndex =
               statement.executeQuery(
                   "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' "
                       + "AND name = 'idx_items_owner_id'")) {
        assertTrue(ownerIndex.next());
        assertEquals(1, ownerIndex.getInt(1));
      }
      statement.executeUpdate(
          "INSERT INTO ITEMS (item_id, owner_id, name, category, created_at_utc) "
              + "VALUES (12, 1, 'Item 12', 'JEWELRY', '2026-01-01T00:00:00Z')");
      assertThrows(
          SQLException.class,
          () ->
              statement.executeUpdate(
                  "INSERT INTO ITEMS "
                      + "(item_id, owner_id, name, category, created_at_utc) "
                      + "VALUES (13, 1, 'Item 13', 'ELECTRONICS', "
                      + "'2026-01-01T00:00:00Z')"));
    }
  }

  @Test
  void categoryMigrationRejectsElectronicsWithoutChangingDatabase(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("electronics-migration.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadLegacyCategorySchema());
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES "
              + "(1, 'user1', 'user1@example.com', '0900000001', 'hash', "
              + "'User 1', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO ITEMS (item_id, owner_id, name, category, created_at_utc) "
              + "VALUES (10, 1, 'Item 10', 'ELECTRONICS', "
              + "'2026-01-01T00:00:00Z')");
      statement.execute("PRAGMA user_version = 2");
      String originalItemsSchema;
      try (ResultSet schema =
               statement.executeQuery(
                   "SELECT sql FROM sqlite_master WHERE type = 'table' "
                       + "AND name = 'ITEMS'")) {
        assertTrue(schema.next());
        originalItemsSchema = schema.getString("sql");
      }

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("manual reclassification"));
      try (ResultSet item =
               statement.executeQuery(
                   "SELECT category FROM ITEMS WHERE item_id = 10")) {
        assertTrue(item.next());
        assertEquals("ELECTRONICS", item.getString("category"));
      }
      try (ResultSet schema =
               statement.executeQuery(
                   "SELECT sql FROM sqlite_master WHERE type = 'table' "
                       + "AND name = 'ITEMS'")) {
        assertTrue(schema.next());
        assertEquals(originalItemsSchema, schema.getString("sql"));
      }
      try (ResultSet version =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(2, version.getInt(1));
      }
    }
  }

  @Test
  void failedVersionOneMigrationRollsBackAllChanges(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("migration-rollback.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadVersionOneSchema());
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES "
              + "(1, 'user1', 'user1@example.com', '0900000001', 'hash', "
              + "'User 1', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO ITEMS (item_id, owner_id, name, category, created_at_utc) "
              + "VALUES (10, 1, 'Item 10', 'ART', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO AUCTIONS (auction_id, item_id, seller_id, "
              + "starting_price_vnd, start_time_utc, end_time_utc, status) "
              + "VALUES (20, 10, 1, 100, '2026-01-01T00:00:00Z', "
              + "'2026-01-02T00:00:00Z', 'PAID')");
      statement.execute("PRAGMA foreign_keys = OFF");
      statement.executeUpdate(
          "INSERT INTO BIDS (bid_id, auction_id, bidder_id, amount_vnd, "
              + "bid_time_utc) VALUES "
              + "(30, 999, 1, 300, '2026-01-01T12:00:00Z')");
      statement.execute("PRAGMA foreign_keys = ON");
      statement.execute("PRAGMA user_version = 1");

      assertThrows(SQLException.class, () -> DatabaseInitializer.initialize(connection));

      try (ResultSet auction =
               statement.executeQuery(
                   "SELECT status FROM AUCTIONS WHERE auction_id = 20")) {
        assertTrue(auction.next());
        assertEquals("PAID", auction.getString("status"));
      }
      try (ResultSet version =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(1, version.getInt(1));
      }
      try (ResultSet foreignKeys =
               statement.executeQuery("PRAGMA foreign_keys")) {
        assertTrue(foreignKeys.next());
        assertEquals(1, foreignKeys.getInt(1));
      }
    }
  }

  @Test
  void legacyDatabaseWithoutPhoneIsRejected(@TempDir Path temporaryDirectory)
      throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("legacy.db").toAbsolutePath())) {
      try (Statement statement = connection.createStatement()) {
        statement.execute(
            "CREATE TABLE USERS ("
                + "user_id INTEGER PRIMARY KEY, "
                + "username TEXT NOT NULL UNIQUE, "
                + "email TEXT NOT NULL UNIQUE, "
                + "password_hash TEXT NOT NULL, "
                + "display_name TEXT NOT NULL, "
                + "created_at_utc TEXT NOT NULL, "
                + "is_active INTEGER NOT NULL DEFAULT 1 "
                + "CHECK (is_active IN (0, 1)))");
        statement.executeUpdate(
            "INSERT INTO USERS "
                + "(username, email, password_hash, display_name, "
                + "created_at_utc, is_active) "
                + "VALUES ('legacy', 'legacy@example.com', 'hash', "
                + "'Legacy User', '2026-01-01T00:00:00Z', 1)");
      }

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("phone"));

      try (Statement statement = connection.createStatement();
           ResultSet columns =
               statement.executeQuery("PRAGMA table_info(USERS)")) {
        boolean phoneFound = false;
        while (columns.next()) {
          phoneFound |= "phone".equals(columns.getString(2));
        }
        assertTrue(!phoneFound);
      }

      try (Statement statement = connection.createStatement();
           ResultSet users =
               statement.executeQuery("SELECT username FROM USERS")) {
        assertTrue(users.next());
        assertEquals("legacy", users.getString(1));
      }

      try (Statement statement = connection.createStatement();
           ResultSet version =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(0, version.getInt(1));
      }
    }
  }

  @Test
  void versionOneDatabaseWithMissingTableIsRejected(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE BIDS");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("Incompatible database schema"));
    }
  }

  @Test
  void unsupportedHigherVersionIsRejected(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("PRAGMA user_version = 14");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("Unsupported schema version"));
      try (ResultSet resultSet =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(resultSet.next());
        assertEquals(14, resultSet.getInt(1));
      }
    }
  }

  @Test
  void versionEightMigratesSequentiallyThroughNineAndTenToElevenAndPreservesExistingRows(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO USERS (
              user_id, username, email, phone, password_hash, display_name, created_at_utc
          ) VALUES (1, 'seller', 'seller@example.test', '0900000001',
                    'hash', 'Seller', '2026-01-01T00:00:00Z')
          """);
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_phone");
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_email");
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_name");
      statement.execute("DROP TABLE LISTING_SUBMISSIONS");
      statement.execute("DROP TABLE ITEM_DETAILS");
      statement.execute("DROP TABLE LISTING_CONTACTS");
      statement.execute("PRAGMA user_version = 8");

      DatabaseInitializer.initialize(connection);

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
      try (ResultSet user =
               statement.executeQuery("SELECT username FROM USERS WHERE user_id = 1")) {
        assertTrue(user.next());
        assertEquals("seller", user.getString(1));
      }
      assertTrue(tableExists(statement, "LISTING_SUBMISSIONS"));
      assertTrue(tableExists(statement, "ITEM_DETAILS"));
      assertTrue(tableExists(statement, "LISTING_CONTACTS"));
      assertTrue(columnExists(statement, "ITEMS", "owner_name"));
      assertTrue(columnExists(statement, "ITEMS", "owner_email"));
      assertTrue(columnExists(statement, "ITEMS", "owner_phone"));
    }
  }

  @Test
  void versionNineMigratesSequentiallyToElevenAndPreservesExistingRows(
      @TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO USERS (
              user_id, username, email, phone, password_hash, display_name, created_at_utc
          ) VALUES (1, 'seller', 'seller@example.test', '0900000001',
                    'hash', 'Seller', '2026-01-01T00:00:00Z')
          """);
      statement.executeUpdate(
          """
          INSERT INTO ITEMS (
              item_id, owner_id, name, description, location, category,
              created_at_utc, is_active
          ) VALUES (10, 1, 'Migrated item', 'Description', 'Hanoi', 'ART',
                    '2026-01-02T00:00:00Z', 1)
          """);
      statement.executeUpdate(
          """
          INSERT INTO AUCTIONS (
              auction_id, item_id, seller_id, starting_price_vnd,
              start_time_utc, end_time_utc, status
          ) VALUES (20, 10, 1, 100, '2026-01-03T00:00:00Z',
                    '2026-01-04T00:00:00Z', 'OPEN')
          """);
      statement.executeUpdate(
          """
          INSERT INTO LISTING_SUBMISSIONS (
              user_id, submission_id, payload_sha256, item_id, auction_id, created_at_utc
          ) VALUES (
              1, '00000000-0000-4000-8000-000000000001',
              '0000000000000000000000000000000000000000000000000000000000000000',
              10, 20, '2026-01-02T00:00:00Z'
          )
          """);
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_phone");
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_email");
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_name");
      statement.execute("DROP TABLE ITEM_DETAILS");
      statement.execute("DROP TABLE LISTING_CONTACTS");
      statement.execute("PRAGMA user_version = 9");

      DatabaseInitializer.initialize(connection);
      DatabaseInitializer.initialize(connection);

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
      assertTrue(tableExists(statement, "ITEM_DETAILS"));
      assertTrue(tableExists(statement, "LISTING_CONTACTS"));
      assertTrue(columnExists(statement, "ITEMS", "owner_name"));
      assertTrue(columnExists(statement, "ITEMS", "owner_email"));
      assertTrue(columnExists(statement, "ITEMS", "owner_phone"));
      try (ResultSet user = statement.executeQuery(
          "SELECT username FROM USERS WHERE user_id = 1")) {
        assertTrue(user.next());
        assertEquals("seller", user.getString(1));
      }
      try (ResultSet item = statement.executeQuery(
          "SELECT name, location, owner_name, owner_email, owner_phone "
              + "FROM ITEMS WHERE item_id = 10")) {
        assertTrue(item.next());
        assertEquals("Migrated item", item.getString(1));
        assertEquals("Hanoi", item.getString(2));
        assertEquals("Seller", item.getString(3));
        assertEquals("seller@example.test", item.getString(4));
        assertEquals("0900000001", item.getString(5));
      }
      try (ResultSet auction = statement.executeQuery(
          "SELECT status, starting_price_vnd FROM AUCTIONS WHERE auction_id = 20")) {
        assertTrue(auction.next());
        assertEquals("OPEN", auction.getString(1));
        assertEquals(100, auction.getInt(2));
      }
      try (ResultSet submission = statement.executeQuery(
          "SELECT item_id, auction_id FROM LISTING_SUBMISSIONS "
              + "WHERE user_id = 1 "
              + "AND submission_id = '00000000-0000-4000-8000-000000000001'")) {
        assertTrue(submission.next());
        assertEquals(10, submission.getInt(1));
        assertEquals(20, submission.getInt(2));
      }
      try (ResultSet itemDetails = statement.executeQuery(
          "SELECT COUNT(*) FROM ITEM_DETAILS")) {
        assertTrue(itemDetails.next());
        assertEquals(0, itemDetails.getInt(1));
      }
      try (ResultSet contacts = statement.executeQuery(
          "SELECT COUNT(*) FROM LISTING_CONTACTS")) {
        assertTrue(contacts.next());
        assertEquals(0, contacts.getInt(1));
      }
    }
  }

  @Test
  void failedVersionNineToTenMigrationRollsBackTablesAndVersion(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE ITEM_DETAILS");
      statement.execute("DROP TABLE LISTING_CONTACTS");
      statement.execute("CREATE TABLE ITEM_DETAILS (invalid INTEGER)");
      statement.execute("PRAGMA user_version = 9");

      assertThrows(SQLException.class, () -> DatabaseInitializer.initialize(connection));

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(9, version.getInt(1));
      }
      assertTrue(tableExists(statement, "ITEM_DETAILS"));
      assertTrue(columnExists(statement, "ITEM_DETAILS", "invalid"));
      assertFalse(columnExists(statement, "ITEM_DETAILS", "category_detail"));
      assertFalse(tableExists(statement, "LISTING_CONTACTS"));
      assertTrue(connection.getAutoCommit());
    }
  }

  @Test
  void versionTenMigratesToElevenAndBackfillsOwnerContact(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO USERS (
              user_id, username, email, phone, password_hash, display_name, created_at_utc
          ) VALUES
              (1, 'seller-one', 'seller1@example.test', '0900000001', 'hash',
               'Seller One', '2026-01-01T00:00:00Z'),
              (2, 'seller-two', 'seller2@example.test', '0900000002', 'hash',
               'Seller Two', '2026-01-01T00:00:00Z')
          """);
      statement.executeUpdate(
          """
          INSERT INTO ITEMS (
              item_id, owner_id, name, description, location, category,
              created_at_utc, is_active
          ) VALUES
              (10, 1, 'First item', 'First description', 'Hanoi', 'ART',
               '2026-01-02T00:00:00Z', 1),
              (11, 2, 'Second item', NULL, 'Da Nang', 'VEHICLE',
               '2026-01-03T00:00:00Z', 0)
          """);
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_phone");
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_email");
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_name");
      statement.execute("PRAGMA user_version = 10");

      DatabaseInitializer.initialize(connection);
      DatabaseInitializer.initialize(connection);

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
      Set<String> ownerColumns = new LinkedHashSet<>();
      try (ResultSet columns = statement.executeQuery("PRAGMA table_info(ITEMS)")) {
        while (columns.next()) {
          String name = columns.getString("name");
          if ("owner_name".equals(name)
              || "owner_email".equals(name)
              || "owner_phone".equals(name)) {
            ownerColumns.add(name);
            assertEquals("TEXT", columns.getString("type"));
            assertEquals(0, columns.getInt("notnull"));
            assertNull(columns.getString("dflt_value"));
          }
        }
      }
      assertEquals(Set.of("owner_name", "owner_email", "owner_phone"), ownerColumns);
      try (ResultSet items = statement.executeQuery(
          "SELECT item_id, owner_name, owner_email, owner_phone "
              + "FROM ITEMS ORDER BY item_id")) {
        assertTrue(items.next());
        assertEquals(10, items.getInt("item_id"));
        assertEquals("Seller One", items.getString("owner_name"));
        assertEquals("seller1@example.test", items.getString("owner_email"));
        assertEquals("0900000001", items.getString("owner_phone"));
        assertTrue(items.next());
        assertEquals(11, items.getInt("item_id"));
        assertEquals("Seller Two", items.getString("owner_name"));
        assertEquals("seller2@example.test", items.getString("owner_email"));
        assertEquals("0900000002", items.getString("owner_phone"));
        assertFalse(items.next());
      }
      assertTrue(tableExists(statement, "ITEM_DETAILS"));
      assertTrue(tableExists(statement, "LISTING_CONTACTS"));
      try (ResultSet violations = statement.executeQuery("PRAGMA foreign_key_check")) {
        assertFalse(violations.next());
      }
    }
  }

  @Test
  void failedVersionTenToElevenMigrationRollsBackColumnsBackfillAndVersion(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO USERS (
              user_id, username, email, phone, password_hash, display_name, created_at_utc
          ) VALUES (1, 'seller', 'seller@example.test', '0900000001',
                    'hash', 'Seller', '2026-01-01T00:00:00Z')
          """);
      statement.executeUpdate(
          """
          INSERT INTO ITEMS (
              item_id, owner_id, name, description, location, category,
              created_at_utc, is_active
          ) VALUES (10, 1, 'Migrated item', 'Description', 'Hanoi', 'ART',
                    '2026-01-02T00:00:00Z', 1)
          """);
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_phone");
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_email");
      statement.execute("ALTER TABLE ITEMS DROP COLUMN owner_name");
      statement.execute(
          "ALTER TABLE ITEMS ADD COLUMN owner_name TEXT NOT NULL DEFAULT 'legacy'");
      statement.execute("PRAGMA user_version = 10");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("owner_name"));

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(10, version.getInt(1));
      }
      assertTrue(columnExists(statement, "ITEMS", "owner_name"));
      assertFalse(columnExists(statement, "ITEMS", "owner_email"));
      assertFalse(columnExists(statement, "ITEMS", "owner_phone"));
      try (ResultSet item = statement.executeQuery(
          "SELECT owner_name FROM ITEMS WHERE item_id = 10")) {
        assertTrue(item.next());
        assertEquals("legacy", item.getString(1));
      }
      assertTrue(connection.getAutoCommit());
    }
  }

  @Test
  void versionElevenMigratesToTwelveAddingSessionLocationAndViewingTime(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO AUCTION_SESSIONS (
              session_id, name, description, category, start_time_utc,
              end_time_utc, submission_deadline_utc, max_lots, status,
              created_at_utc
          ) VALUES (
              1, 'Legacy session', 'Preserved description', 'ART',
              '2026-02-01T00:00:00Z', '2026-02-05T00:00:00Z',
              '2026-01-25T00:00:00Z', 15, 'OPEN', '2026-01-01T00:00:00Z'
          )
          """);
      statement.execute("ALTER TABLE AUCTION_SESSIONS DROP COLUMN viewing_time");
      statement.execute("ALTER TABLE AUCTION_SESSIONS DROP COLUMN location");
      statement.execute("PRAGMA user_version = 11");

      DatabaseInitializer.initialize(connection);
      DatabaseInitializer.initialize(connection);

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(13, version.getInt(1));
      }
      Set<String> sessionColumns = new LinkedHashSet<>();
      try (ResultSet columns = statement.executeQuery(
          "PRAGMA table_info(AUCTION_SESSIONS)")) {
        while (columns.next()) {
          String name = columns.getString("name");
          if ("location".equals(name) || "viewing_time".equals(name)) {
            sessionColumns.add(name);
            assertEquals("TEXT", columns.getString("type"));
            assertEquals(0, columns.getInt("notnull"));
            assertNull(columns.getString("dflt_value"));
          }
        }
      }
      assertEquals(Set.of("location", "viewing_time"), sessionColumns);
      try (ResultSet session = statement.executeQuery(
          "SELECT name, description, location, viewing_time "
              + "FROM AUCTION_SESSIONS WHERE session_id = 1")) {
        assertTrue(session.next());
        assertEquals("Legacy session", session.getString("name"));
        assertEquals("Preserved description", session.getString("description"));
        assertNull(session.getString("location"));
        assertNull(session.getString("viewing_time"));
      }
      assertTrue(connection.getAutoCommit());
    }
  }

  @Test
  void failedVersionElevenToTwelveMigrationRollsBackColumnsAndVersion(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("ALTER TABLE AUCTION_SESSIONS DROP COLUMN viewing_time");
      statement.execute("ALTER TABLE AUCTION_SESSIONS DROP COLUMN location");
      statement.execute(
          "ALTER TABLE AUCTION_SESSIONS ADD COLUMN location TEXT NOT NULL DEFAULT 'legacy'");
      statement.execute("PRAGMA user_version = 11");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("location"));

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(11, version.getInt(1));
      }
      assertTrue(columnExists(statement, "AUCTION_SESSIONS", "location"));
      assertFalse(columnExists(statement, "AUCTION_SESSIONS", "viewing_time"));
      assertTrue(connection.getAutoCommit());
    }
  }

  @Test
  void freshAndVersionNineMigratedSchemasHaveEquivalentVersionTenDefinitions(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport freshSupport =
        new DatabaseTestSupport(temporaryDirectory.resolve("fresh"));
    DatabaseTestSupport migratedSupport =
        new DatabaseTestSupport(temporaryDirectory.resolve("migrated"));

    try (Connection connection = migratedSupport.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE ITEM_DETAILS");
      statement.execute("DROP TABLE LISTING_CONTACTS");
      statement.execute("PRAGMA user_version = 9");
      DatabaseInitializer.initialize(connection);
    }

    Map<String, String> freshDefinitions = versionTenSchemaDefinitions(freshSupport);
    Map<String, String> migratedDefinitions = versionTenSchemaDefinitions(migratedSupport);
    assertEquals(Set.of("ITEM_DETAILS", "LISTING_CONTACTS"), freshDefinitions.keySet());
    assertEquals(freshDefinitions, migratedDefinitions);
  }

  @Test
  void versionEightToNineMigrationFailureRollsBackVersionChange(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE ITEM_DETAILS");
      statement.execute("DROP TABLE LISTING_CONTACTS");
      statement.execute("DROP TABLE LISTING_SUBMISSIONS");
      statement.execute("CREATE TABLE LISTING_SUBMISSIONS (invalid INTEGER)");
      statement.execute("PRAGMA user_version = 8");

      assertThrows(SQLException.class, () -> DatabaseInitializer.initialize(connection));

      try (ResultSet version = statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(8, version.getInt(1));
      }
      assertFalse(tableExists(statement, "ITEM_DETAILS"));
      assertFalse(tableExists(statement, "LISTING_CONTACTS"));
      assertTrue(connection.getAutoCommit());
    }
  }

  @Test
  void versionTwoDatabaseWithMissingUsersPrimaryKeyIsRejected(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("missing-users-pk.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      String schema = loadSchema().replace(
          "user_id INTEGER PRIMARY KEY,", "user_id INTEGER,");
      statement.executeUpdate(schema);
      statement.execute("PRAGMA user_version = 2");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("primary key"));
      try (ResultSet version =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(2, version.getInt(1));
      }
    }
  }

  @Test
  void versionTwoDatabaseWithMissingUserRolesForeignKeyIsRejected(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("missing-role-fk.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadSchema());
      statement.execute("DROP TABLE USER_ROLES");
      statement.execute(
          "CREATE TABLE USER_ROLES ("
              + "user_id INTEGER NOT NULL, "
              + "role TEXT NOT NULL "
              + "CHECK (role IN ('BIDDER', 'SELLER', 'ADMIN')), "
              + "PRIMARY KEY (user_id, role))");
      statement.execute("PRAGMA user_version = 2");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("foreign key"));
      try (ResultSet version =
               statement.executeQuery("PRAGMA user_version")) {
        assertTrue(version.next());
        assertEquals(2, version.getInt(1));
      }
    }
  }

  @Test
  void userRolesCompositeKeyWithoutNotNullIsRejected(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("missing-role-not-null.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadSchema());
      statement.execute("DROP TABLE USER_ROLES");
      statement.execute(
          "CREATE TABLE USER_ROLES ("
              + "user_id INTEGER, "
              + "role TEXT, "
              + "PRIMARY KEY (user_id, role), "
              + "FOREIGN KEY (user_id) REFERENCES USERS (user_id) "
              + "ON DELETE RESTRICT)");
      statement.execute(
          "PRAGMA foreign_key_check");
      statement.execute("PRAGMA user_version = 2");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("NOT NULL"));
    }
  }

  @Test
  void partialUniqueIndexCannotReplaceFullPhoneUniqueConstraint(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("partial-phone.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      String schema = loadSchema()
          .replace("username TEXT NOT NULL UNIQUE,", "username TEXT NOT NULL,")
          .replace("email TEXT NOT NULL UNIQUE,", "email TEXT NOT NULL,")
          .replace("phone TEXT NOT NULL UNIQUE,", "phone TEXT NOT NULL,");
      statement.executeUpdate(schema);
      statement.execute(
          "CREATE UNIQUE INDEX ux_phone_partial "
              + "ON USERS (phone) WHERE phone <> ''");
      statement.execute("PRAGMA user_version = 2");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("UNIQUE"));
    }
  }

  @Test
  void activeAuctionIndexWithExtendedPredicateIsRejected(
      @TempDir Path temporaryDirectory) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve("extended-active-index.db").toAbsolutePath());
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(loadSchema());
      statement.execute("DROP INDEX ux_auctions_active_item");
      statement.execute(
          "CREATE UNIQUE INDEX ux_auctions_active_item "
              + "ON AUCTIONS (item_id) "
              + "WHERE status IN ('OPEN', 'RUNNING') AND 1 = 0");
      statement.execute("PRAGMA user_version = 2");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains("incompatible predicate"));
    }
  }

  @Test
  void itemsCategoryCheckIsRequired(@TempDir Path temporaryDirectory)
      throws Exception {
    String original =
        "category TEXT NOT NULL CHECK "
            + "(category IN ('JEWELRY', 'ART', 'VEHICLE'))";
    assertSchemaCheckIsRequired(
        temporaryDirectory,
        "missing-items-category-check.db",
        original,
        "category TEXT NOT NULL",
        "ITEMS.category");
  }

  @Test
  void auctionsStatusCheckIsRequired(@TempDir Path temporaryDirectory)
      throws Exception {
    String original =
        "status TEXT NOT NULL CHECK (\n"
            + "        status IN ('OPEN', 'RUNNING', 'FINISHED', 'CANCELED')\n"
            + "    )";
    assertSchemaCheckIsRequired(
        temporaryDirectory,
        "missing-auctions-status-check.db",
        original,
        "status TEXT NOT NULL",
        "AUCTIONS.status");
  }

  @Test
  void auctionsEndTimeCheckIsRequired(@TempDir Path temporaryDirectory)
      throws Exception {
    String original = "    CHECK (end_time_utc > start_time_utc),";
    assertSchemaCheckIsRequired(
        temporaryDirectory,
        "missing-auctions-end-time-check.db",
        original,
        "",
        "AUCTIONS.end_time_utc");
  }

  private void assertSchemaCheckIsRequired(
      Path temporaryDirectory,
      String databaseName,
      String originalFragment,
      String replacement,
      String expectedMessage) throws Exception {
    try (Connection connection =
             java.sql.DriverManager.getConnection(
                 "jdbc:sqlite:"
                     + temporaryDirectory.resolve(databaseName).toAbsolutePath());
         Statement statement = connection.createStatement()) {
      String schema =
          loadSchema().replace("\r\n", "\n");
      assertTrue(
          schema.contains(originalFragment),
          "Test schema did not contain expected fragment");
      String malformedSchema =
          schema.replace(originalFragment, replacement);
      assertFalse(
          malformedSchema.equals(schema),
          "Malformed schema replacement did not change schema");
      assertFalse(
          malformedSchema.contains(originalFragment),
          "Malformed schema still contains replaced constraint");

      statement.executeUpdate(malformedSchema);
      statement.execute("PRAGMA user_version = 2");

      SQLException failure =
          assertThrows(
              SQLException.class,
              () -> DatabaseInitializer.initialize(connection));
      assertTrue(failure.getMessage().contains(expectedMessage));
    }
  }

  @Test
  void foreignKeysRemainEnabledThroughInitialization(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      DatabaseInitializer.initialize(connection);

      try (ResultSet resultSet =
               statement.executeQuery("PRAGMA foreign_keys")) {
        assertTrue(resultSet.next());
        assertEquals(1, resultSet.getInt(1));
      }

      assertThrows(
          SQLException.class,
          () ->
              statement.executeUpdate(
                  "INSERT INTO USER_ROLES (user_id, role) "
                      + "VALUES (999, 'BIDDER')"));
    }
  }

  private String loadSchema() throws IOException {
    try (InputStream input =
             getClass().getResourceAsStream("/db/schema.sql")) {
      if (input == null) {
        throw new IOException("Schema resource not found");
      }
      String schema =
          new String(input.readAllBytes(), StandardCharsets.UTF_8)
              .replace("\r\n", "\n");
      schema = removeMarkedSection(schema, "SESSION TABLE");
      schema = removeMarkedSection(schema, "SESSION COLUMN");
      schema = removeMarkedSection(schema, "SESSION FK");
      schema = removeMarkedSection(schema, "SESSION OBJECTS");
      return schema.replace(
          "FOREIGN KEY (seller_id) REFERENCES USERS (user_id) ON DELETE RESTRICT,\n    );",
          "FOREIGN KEY (seller_id) REFERENCES USERS (user_id) ON DELETE RESTRICT\n    );");
    }
  }

  private String loadUnmodifiedSchema() throws IOException {
    try (InputStream input = getClass().getResourceAsStream("/db/schema.sql")) {
      if (input == null) {
        throw new IOException("Schema resource not found");
      }
      return new String(input.readAllBytes(), StandardCharsets.UTF_8)
          .replace("\r\n", "\n");
    }
  }

  private static Map<String, String> versionTenSchemaDefinitions(
      DatabaseTestSupport support) throws SQLException {
    Map<String, String> definitions = new TreeMap<>();
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement();
         ResultSet resultSet = statement.executeQuery(
             """
             SELECT name, sql
             FROM sqlite_master
             WHERE type = 'table'
               AND name IN ('ITEM_DETAILS', 'LISTING_CONTACTS')
             ORDER BY name
             """)) {
      while (resultSet.next()) {
        definitions.put(
            resultSet.getString("name"),
            normalizeDefinition(resultSet.getString("sql")));
      }
    }
    return definitions;
  }

  private static Map<String, String> mediaSchemaDefinitions(Connection connection)
      throws SQLException {
    Map<String, String> definitions = new TreeMap<>();
    try (Statement statement = connection.createStatement();
         ResultSet resultSet =
             statement.executeQuery(
                 """
                 SELECT name, sql
                 FROM sqlite_master
                 WHERE name IN (
                     'MEDIA',
                     'MEDIA_UPLOAD_CHUNKS',
                     'ITEM_MEDIA',
                     'idx_media_owner_state_expiry',
                     'idx_item_media_media_id',
                     'ux_item_media_position',
                     'ux_item_media_cover'
                 )
                 ORDER BY name
                 """)) {
      while (resultSet.next()) {
        definitions.put(
            resultSet.getString("name"),
            normalizeDefinition(resultSet.getString("sql")));
      }
    }
    return definitions;
  }

  private static String normalizeDefinition(String sql) {
    return sql.replaceAll("\\s+", "")
        .replace("IFNOTEXISTS", "")
        .replace("ifnotexists", "")
        .toLowerCase(java.util.Locale.ROOT);
  }

  private String removeMarkedSection(String schema, String section)
      throws IOException {
    String startMarker = "-- V5 " + section + " START";
    String endMarker = "-- V5 " + section + " END";
    int start = schema.indexOf(startMarker);
    int end = schema.indexOf(endMarker);
    if (start < 0 || end < start) {
      throw new IOException("Version 5 schema markers missing for " + section);
    }
    int afterEnd = schema.indexOf('\n', end);
    if (afterEnd < 0) {
      afterEnd = schema.length();
    } else {
      afterEnd++;
    }
    return schema.substring(0, start) + schema.substring(afterEnd);
  }

  private boolean tableExists(Statement statement, String tableName)
      throws SQLException {
    try (ResultSet resultSet =
             statement.executeQuery(
                 "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = '"
                     + tableName
                     + "'")) {
      return resultSet.next();
    }
  }

  private boolean columnExists(
      Statement statement, String tableName, String columnName) throws SQLException {
    try (ResultSet columns =
             statement.executeQuery("PRAGMA table_info(" + tableName + ")")) {
      while (columns.next()) {
        if (columnName.equals(columns.getString("name"))) {
          return true;
        }
      }
      return false;
    }
  }

  private String loadVersionOneSchema() throws IOException {
    String schema = loadLegacyCategorySchema();
    String currentStatuses =
        "status IN ('OPEN', 'RUNNING', 'FINISHED', 'CANCELED')";
    String versionOneStatuses =
        "status IN ('OPEN', 'RUNNING', 'FINISHED', 'PAID', 'CANCELED')";
    if (!schema.contains(currentStatuses)) {
      throw new IOException("Current auction status constraint was not found");
    }
    return schema.replace(currentStatuses, versionOneStatuses);
  }

  private String loadVersionThreeSchema() throws IOException {
    String schema = loadSchema().replace("\r\n", "\n");
    String versionFourColumns = "    location TEXT,\n    image_path TEXT,\n";
    if (!schema.contains(versionFourColumns)) {
      throw new IOException("Version 4 item columns were not found");
    }
    return schema.replace(versionFourColumns, "");
  }

  private String loadLegacyCategorySchema() throws IOException {
    String currentCategoryCheck =
        "category TEXT NOT NULL CHECK "
            + "(category IN ('JEWELRY', 'ART', 'VEHICLE'))";
    String legacyCategoryCheck =
        "category TEXT NOT NULL CHECK "
            + "(category IN ('ELECTRONICS', 'ART', 'VEHICLE'))";
    String schema = loadSchema();
    if (!schema.contains(currentCategoryCheck)) {
      throw new IOException("Current item category constraint was not found");
    }
    return schema.replace(currentCategoryCheck, legacyCategoryCheck);
  }
}