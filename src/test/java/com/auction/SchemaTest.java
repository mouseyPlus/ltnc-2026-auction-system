package com.auction;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchemaTest {

    private static final String SCHEMA_RESOURCE = "/db/schema.sql";

    @Test
    void createsExpectedTablesIndexesAndEnablesForeignKeys() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);

            assertEquals(
                Set.of(
                    "USERS",
                    "USER_ROLES",
                    "ITEMS",
                    "AUCTION_SESSIONS",
                    "AUCTIONS",
                    "BIDS",
                    "MEDIA",
                    "MEDIA_UPLOAD_CHUNKS",
                    "ITEM_MEDIA",
                    "USER_FAVORITES",
                    "LISTING_SUBMISSIONS"),
                objectNames(connection, "table")
            );

            assertTrue(objectNames(connection, "index").containsAll(Set.of(
                "ux_auctions_active_item",
                "idx_auctions_item_id",
                "idx_items_owner_id",
                "idx_auctions_status_start_time",
                "idx_auctions_session_id",
                "idx_bids_auction_time",
                "idx_bids_bidder_time",
                "idx_bids_auction_amount",
                "ux_item_media_position",
                "ux_item_media_cover",
                "idx_item_media_media_id",
                "idx_media_owner_state_expiry",
                "idx_user_favorites_user_created_item"
            )));

            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("PRAGMA foreign_keys")) {
                assertTrue(resultSet.next());
                assertEquals(1, resultSet.getInt(1));
            }
        }
    }

    @Test
    void foreignKeyRejectsRoleForNonexistentUser() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);

            assertThrows(SQLException.class, () -> executeUpdate(connection,
                "INSERT INTO USER_ROLES (user_id, role) VALUES (999, 'BIDDER')"));
        }
    }

    @Test
    void usersTableContainsPhoneColumn() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);

            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("PRAGMA table_info(USERS)")) {
                boolean phoneColumnFound = false;
                while (resultSet.next()) {
                    if ("phone".equals(resultSet.getString("name"))) {
                        phoneColumnFound = true;
                    }
                }
                assertTrue(phoneColumnFound);
            }
        }
    }

    @Test
    void usersAvatarMediaIdIsNullableInteger() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);

            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("PRAGMA table_info(USERS)")) {
                boolean avatarColumnFound = false;
                while (resultSet.next()) {
                    if ("avatar_media_id".equals(resultSet.getString("name"))) {
                        avatarColumnFound = true;
                        assertEquals("INTEGER", resultSet.getString("type"));
                        assertEquals(0, resultSet.getInt("notnull"));
                        assertNull(resultSet.getString("dflt_value"));
                    }
                }
                assertTrue(avatarColumnFound);
            }
        }
    }

    @Test
    void avatarMediaIdRemainsWithoutForeignKeyForLegacyValues() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);

            try (Statement statement = connection.createStatement();
                 ResultSet resultSet =
                     statement.executeQuery("PRAGMA foreign_key_list(USERS)")) {
                while (resultSet.next()) {
                    assertFalse("avatar_media_id".equals(resultSet.getString("from")));
                }
            }
        }
    }

    @Test
    void mediaForeignKeysUseExpectedDeleteActions() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);

            assertForeignKeyAction(
                connection, "MEDIA", "uploaded_by_user_id", "USERS", "user_id", "RESTRICT");
            assertForeignKeyAction(
                connection, "MEDIA_UPLOAD_CHUNKS", "media_id", "MEDIA", "media_id", "CASCADE");
            assertForeignKeyAction(
                connection, "ITEM_MEDIA", "item_id", "ITEMS", "item_id", "RESTRICT");
            assertForeignKeyAction(
                connection, "ITEM_MEDIA", "media_id", "MEDIA", "media_id", "RESTRICT");
        }
    }

    @Test
    void itemLocationAndImagePathAreNullableTextColumns() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);

            Set<String> itemColumns = new HashSet<>();
            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("PRAGMA table_info(ITEMS)")) {
                while (resultSet.next()) {
                    String name = resultSet.getString("name");
                    if ("location".equals(name) || "image_path".equals(name)) {
                        itemColumns.add(name);
                        assertEquals("TEXT", resultSet.getString("type"));
                        assertEquals(0, resultSet.getInt("notnull"));
                        assertNull(resultSet.getString("dflt_value"));
                    }
                }
            }
            assertEquals(Set.of("location", "image_path"), itemColumns);

            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("PRAGMA table_info(AUCTIONS)")) {
                while (resultSet.next()) {
                    assertFalse(Set.of("location", "image_path")
                        .contains(resultSet.getString("name")));
                }
            }
        }
    }

    @Test
    void userCannotHaveNullPhone() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);

            assertThrows(SQLException.class, () -> executeUpdate(connection, """
                    INSERT INTO USERS (
                        user_id, username, email, phone, password_hash, display_name, created_at_utc
                    ) VALUES (1, 'user1', 'user1@example.com', NULL, 'hash', 'User 1',
                              '2026-01-01T00:00:00Z')
                    """));
        }
    }

    @Test
    void userPhonesMustBeUnique() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);
            insertValidUser(connection, 1, "0900000001");

            assertThrows(SQLException.class, () -> insertValidUser(connection, 2, "0900000001"));
        }
    }

    @Test
    void usersWithDifferentPhonesCanBeInserted() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);
            insertValidUser(connection, 1, "0900000001");

            assertDoesNotThrow(() -> insertValidUser(connection, 2, "0900000002"));
        }
    }

    @Test
    void activeAuctionIsUniquePerItem() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);
            insertValidUser(connection, 1, "0900000001");
            insertValidItem(connection, 1, 1);
            insertAuction(connection, 1, 1, "OPEN");

            assertThrows(SQLException.class, () -> insertAuction(connection, 2, 1, "RUNNING"));
        }
    }

    @Test
    void historicalAuctionAllowsNewActiveAuction() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);
            insertValidUser(connection, 1, "0900000001");
            insertValidItem(connection, 1, 1);
            insertAuction(connection, 1, 1, "FINISHED");

            assertDoesNotThrow(() -> insertAuction(connection, 2, 1, "OPEN"));
        }
    }

    @Test
    void auctionStatusRejectsPaid() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            executeSchema(connection);
            insertValidUser(connection, 1, "0900000001");
            insertValidItem(connection, 1, 1);

            assertThrows(SQLException.class, () -> insertAuction(connection, 1, 1, "PAID"));
        }
    }

    private void insertValidUser(Connection connection, int userId, String phone) throws SQLException {
        executeUpdate(connection, """
                INSERT INTO USERS (
                    user_id, username, email, phone, password_hash, display_name, created_at_utc
                ) VALUES (%d, 'user%d', 'user%d@example.com', '%s', 'hash', 'User %d',
                          '2026-01-01T00:00:00Z')
                """.formatted(userId, userId, userId, phone, userId));
    }

    private void insertValidItem(Connection connection, int itemId, int ownerId) throws SQLException {
        executeUpdate(connection, """
                INSERT INTO ITEMS (
                    item_id, owner_id, name, category, created_at_utc
                ) VALUES (%d, %d, 'Item %d', 'ART', '2026-01-01T00:00:00Z')
                """.formatted(itemId, ownerId, itemId));
    }

    private void insertAuction(Connection connection, int auctionId, int itemId, String status)
        throws SQLException {
        executeUpdate(connection, """
                INSERT INTO AUCTIONS (
                    auction_id, item_id, seller_id, starting_price_vnd,
                    start_time_utc, end_time_utc, status
                ) VALUES (%d, %d, 1, 100, '2026-01-02T00:00:00Z', '2026-01-03T00:00:00Z', '%s')
                """.formatted(auctionId, itemId, status));
    }

    private void executeUpdate(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private void assertForeignKeyAction(
        Connection connection,
        String table,
        String sourceColumn,
        String referencedTable,
        String referencedColumn,
        String expectedAction) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet foreignKeys =
                 statement.executeQuery("PRAGMA foreign_key_list(" + table + ")")) {
            while (foreignKeys.next()) {
                if (sourceColumn.equalsIgnoreCase(foreignKeys.getString("from"))
                    && referencedTable.equalsIgnoreCase(foreignKeys.getString("table"))
                    && referencedColumn.equalsIgnoreCase(foreignKeys.getString("to"))) {
                    assertEquals(expectedAction, foreignKeys.getString("on_delete"));
                    return;
                }
            }
        }
        throw new AssertionError(
            "Missing foreign key "
                + table
                + "."
                + sourceColumn
                + " -> "
                + referencedTable
                + "."
                + referencedColumn);
    }

    private void executeSchema(Connection connection) throws IOException, SQLException {
        try (InputStream input = getClass().getResourceAsStream(SCHEMA_RESOURCE)) {
            if (input == null) {
                throw new IOException("Schema resource not found: " + SCHEMA_RESOURCE);
            }

            String schema = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(schema);
            }
        }
    }

    private Set<String> objectNames(Connection connection, String type) throws SQLException {
        String query = """
                SELECT name
                FROM sqlite_master
                WHERE type = ?
                AND name NOT GLOB 'sqlite_*'
                """;

        try (var statement = connection.prepareStatement(query)) {
            statement.setString(1, type);
            try (ResultSet resultSet = statement.executeQuery()) {
                Set<String> names = new HashSet<>();
                while (resultSet.next()) {
                    names.add(resultSet.getString("name"));
                }
                return names;
            }
        }
    }
}