package com.auction.database;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Loads the database schema and initializes the auction database. */
public final class DatabaseInitializer {

  private static final String SCHEMA_RESOURCE = "/db/schema.sql";
  private static final int VERSION_FOUR = 4;
  private static final int VERSION_FIVE = 5;
  private static final int VERSION_SIX = 6;
  private static final int VERSION_SEVEN = 7;
  private static final int VERSION_EIGHT = 8;
  private static final int VERSION_NINE = 9;
  private static final int VERSION_TEN = 10;
  private static final int VERSION_ELEVEN = 11;
  private static final int VERSION_TWELVE = 12;
  private static final int VERSION_THIRTEEN = 13;
  private static final int VERSION_FOURTEEN = 14;
  private static final int CURRENT_SCHEMA_VERSION = VERSION_FOURTEEN;
  private static final String MEDIA_TABLE_SQL =
      """
      CREATE TABLE IF NOT EXISTS MEDIA (
          media_id INTEGER PRIMARY KEY,
          upload_id TEXT NOT NULL UNIQUE
              CHECK (
                  length(upload_id) = 36
                  AND substr(upload_id, 9, 1) = '-'
                  AND substr(upload_id, 14, 1) = '-'
                  AND substr(upload_id, 19, 1) = '-'
                  AND substr(upload_id, 24, 1) = '-'
                  AND length(replace(upload_id, '-', '')) = 32
                  AND replace(upload_id, '-', '') NOT GLOB '*[^0-9a-f]*'
              ),
          uploaded_by_user_id INTEGER NOT NULL,
          storage_key TEXT NOT NULL UNIQUE
              CHECK (
                  length(storage_key) = 36
                  AND substr(storage_key, 9, 1) = '-'
                  AND substr(storage_key, 14, 1) = '-'
                  AND substr(storage_key, 19, 1) = '-'
                  AND substr(storage_key, 24, 1) = '-'
                  AND length(replace(storage_key, '-', '')) = 32
                  AND replace(storage_key, '-', '') NOT GLOB '*[^0-9a-f]*'
              ),
          state TEXT NOT NULL CHECK (state IN ('PENDING', 'READY')),
          expected_size_bytes INTEGER NOT NULL
              CHECK (
                  typeof(expected_size_bytes) = 'integer'
                  AND expected_size_bytes BETWEEN 1 AND 10485760
              ),
          next_offset INTEGER NOT NULL DEFAULT 0
              CHECK (
                  typeof(next_offset) = 'integer'
                  AND next_offset BETWEEN 0 AND expected_size_bytes
              ),
          size_bytes INTEGER,
          content_type TEXT,
          sha256 TEXT,
          created_at_utc TEXT NOT NULL,
          expires_at_utc TEXT NOT NULL,
          completed_at_utc TEXT,
          CHECK (
              (
                  state = 'PENDING'
                  AND size_bytes IS NULL
                  AND content_type IS NULL
                  AND sha256 IS NULL
                  AND completed_at_utc IS NULL
              )
              OR
              (
                  state = 'READY'
                  AND next_offset = expected_size_bytes
                  AND typeof(size_bytes) = 'integer'
                  AND size_bytes = expected_size_bytes
                  AND content_type IS NOT NULL
                  AND content_type IN ('image/jpeg', 'image/png')
                  AND sha256 IS NOT NULL
                  AND length(sha256) = 64
                  AND sha256 NOT GLOB '*[^0-9a-f]*'
                  AND completed_at_utc IS NOT NULL
              )
          ),
          FOREIGN KEY (uploaded_by_user_id)
              REFERENCES USERS (user_id) ON DELETE RESTRICT
      )
      """;
  private static final String MEDIA_UPLOAD_CHUNKS_TABLE_SQL =
      """
      CREATE TABLE IF NOT EXISTS MEDIA_UPLOAD_CHUNKS (
          media_id INTEGER NOT NULL,
          byte_offset INTEGER NOT NULL
              CHECK (typeof(byte_offset) = 'integer' AND byte_offset >= 0),
          byte_length INTEGER NOT NULL
              CHECK (typeof(byte_length) = 'integer' AND byte_length BETWEEN 1 AND 24576),
          sha256 TEXT NOT NULL
              CHECK (
                  length(sha256) = 64
                  AND sha256 NOT GLOB '*[^0-9a-f]*'
              ),
          created_at_utc TEXT NOT NULL,
          PRIMARY KEY (media_id, byte_offset),
          FOREIGN KEY (media_id) REFERENCES MEDIA (media_id) ON DELETE CASCADE
      )
      """;
  private static final String ITEM_MEDIA_TABLE_SQL =
      """
      CREATE TABLE IF NOT EXISTS ITEM_MEDIA (
          item_id INTEGER NOT NULL,
          media_id INTEGER NOT NULL,
          position INTEGER NOT NULL
              CHECK (typeof(position) = 'integer' AND position BETWEEN 0 AND 5),
          is_cover INTEGER NOT NULL
              CHECK (typeof(is_cover) = 'integer' AND is_cover IN (0, 1)),
          UNIQUE (item_id, media_id),
          FOREIGN KEY (item_id) REFERENCES ITEMS (item_id) ON DELETE RESTRICT,
          FOREIGN KEY (media_id) REFERENCES MEDIA (media_id) ON DELETE RESTRICT
      )
      """;
  private static final String ITEM_MEDIA_POSITION_INDEX_SQL =
      "CREATE UNIQUE INDEX IF NOT EXISTS ux_item_media_position "
          + "ON ITEM_MEDIA (item_id, position)";
  private static final String ITEM_MEDIA_COVER_INDEX_SQL =
      "CREATE UNIQUE INDEX IF NOT EXISTS ux_item_media_cover "
          + "ON ITEM_MEDIA (item_id) WHERE is_cover = 1";
  private static final String ITEM_MEDIA_MEDIA_INDEX_SQL =
      "CREATE INDEX IF NOT EXISTS idx_item_media_media_id ON ITEM_MEDIA (media_id)";
  private static final String MEDIA_OWNER_STATE_INDEX_SQL =
      "CREATE INDEX IF NOT EXISTS idx_media_owner_state_expiry "
          + "ON MEDIA (uploaded_by_user_id, state, expires_at_utc)";
  private static final String USER_FAVORITES_TABLE_SQL =
      """
      CREATE TABLE IF NOT EXISTS USER_FAVORITES (
          user_id INTEGER NOT NULL,
          item_id INTEGER NOT NULL,
          created_at_utc TEXT NOT NULL
              CHECK (julianday(created_at_utc) IS NOT NULL),
          PRIMARY KEY (user_id, item_id),
          FOREIGN KEY (user_id) REFERENCES USERS (user_id) ON DELETE RESTRICT,
          FOREIGN KEY (item_id) REFERENCES ITEMS (item_id) ON DELETE RESTRICT
      )
      """;
  private static final String USER_FAVORITES_ORDER_INDEX_SQL =
      "CREATE INDEX IF NOT EXISTS idx_user_favorites_user_created_item "
          + "ON USER_FAVORITES (user_id, created_at_utc DESC, item_id ASC)";
  private static final String USER_SESSION_FAVORITES_TABLE_SQL =
      """
      CREATE TABLE IF NOT EXISTS USER_SESSION_FAVORITES (
          user_id INTEGER NOT NULL,
          session_id INTEGER NOT NULL,
          created_at_utc TEXT NOT NULL
              CHECK (julianday(created_at_utc) IS NOT NULL),
          PRIMARY KEY (user_id, session_id),
          FOREIGN KEY (user_id) REFERENCES USERS (user_id) ON DELETE RESTRICT,
          FOREIGN KEY (session_id) REFERENCES AUCTION_SESSIONS (session_id)
              ON DELETE RESTRICT
      )
      """;
  private static final String USER_SESSION_FAVORITES_ORDER_INDEX_SQL =
      "CREATE INDEX IF NOT EXISTS idx_user_session_favorites_user_created_session "
          + "ON USER_SESSION_FAVORITES (user_id, created_at_utc DESC, session_id ASC)";
  private static final String LISTING_SUBMISSIONS_TABLE_SQL =
      """
      CREATE TABLE IF NOT EXISTS LISTING_SUBMISSIONS (
          user_id INTEGER NOT NULL,
          submission_id TEXT NOT NULL
              CHECK (
                  length(submission_id) = 36
                  AND substr(submission_id, 9, 1) = '-'
                  AND substr(submission_id, 14, 1) = '-'
                  AND substr(submission_id, 19, 1) = '-'
                  AND substr(submission_id, 24, 1) = '-'
                  AND length(replace(submission_id, '-', '')) = 32
                  AND replace(submission_id, '-', '') NOT GLOB '*[^0-9a-f]*'
              ),
          payload_sha256 TEXT NOT NULL
              CHECK (
                  length(payload_sha256) = 64
                  AND payload_sha256 NOT GLOB '*[^0-9a-f]*'
              ),
          item_id INTEGER,
          auction_id INTEGER,
          created_at_utc TEXT NOT NULL CHECK (julianday(created_at_utc) IS NOT NULL),
          PRIMARY KEY (user_id, submission_id),
          UNIQUE (item_id),
          UNIQUE (auction_id),
          CHECK (
              (item_id IS NULL AND auction_id IS NULL)
              OR (
                  typeof(item_id) = 'integer' AND item_id > 0
                  AND typeof(auction_id) = 'integer' AND auction_id > 0
              )
          ),
          FOREIGN KEY (user_id) REFERENCES USERS (user_id) ON DELETE RESTRICT,
          FOREIGN KEY (item_id) REFERENCES ITEMS (item_id) ON DELETE RESTRICT,
          FOREIGN KEY (auction_id) REFERENCES AUCTIONS (auction_id) ON DELETE RESTRICT
      )
      """;
  private static final String ITEM_DETAILS_TABLE_SQL =
      """
      CREATE TABLE IF NOT EXISTS ITEM_DETAILS (
          item_id INTEGER PRIMARY KEY,
          category_detail TEXT
              CHECK (
                  category_detail IS NULL
                  OR length(trim(category_detail)) BETWEEN 1 AND 250
              ),
          signature TEXT
              CHECK (
                  signature IS NULL
                  OR signature IN ('SIGNED', 'UNSIGNED', 'NOT_SURE')
              ),
          provenance TEXT
              CHECK (
                  provenance IS NULL
                  OR length(trim(provenance)) BETWEEN 1 AND 2000
              ),
          item_condition TEXT
              CHECK (
                  item_condition IS NULL
                  OR length(trim(item_condition)) BETWEEN 1 AND 500
              ),
          FOREIGN KEY (item_id) REFERENCES ITEMS (item_id) ON DELETE RESTRICT
      )
      """;
  private static final String LISTING_CONTACTS_TABLE_SQL =
      """
      CREATE TABLE IF NOT EXISTS LISTING_CONTACTS (
          auction_id INTEGER PRIMARY KEY,
          full_name TEXT NOT NULL
              CHECK (length(trim(full_name)) BETWEEN 1 AND 160),
          email TEXT NOT NULL
              CHECK (length(email) BETWEEN 3 AND 254),
          country_code TEXT NOT NULL
              CHECK (
                  length(country_code) BETWEEN 2 AND 5
                  AND substr(country_code, 1, 1) = '+'
              ),
          phone TEXT NOT NULL
              CHECK (length(phone) BETWEEN 7 AND 15),
          FOREIGN KEY (auction_id) REFERENCES AUCTIONS (auction_id) ON DELETE RESTRICT
      )
      """;
  private static final String SESSION_TABLE_SQL =
      """
      CREATE TABLE AUCTION_SESSIONS (
          session_id INTEGER PRIMARY KEY,
          name TEXT NOT NULL,
          description TEXT,
          location TEXT,
          viewing_time TEXT,
          category TEXT NOT NULL CHECK (category IN ('ART', 'JEWELRY', 'VEHICLE')),
          start_time_utc TEXT NOT NULL,
          end_time_utc TEXT NOT NULL,
          submission_deadline_utc TEXT NOT NULL,
          max_lots INTEGER NOT NULL DEFAULT 15
              CHECK (typeof(max_lots) = 'integer' AND max_lots BETWEEN 1 AND 15),
          status TEXT NOT NULL
              CHECK (status IN ('DRAFT', 'OPEN', 'CLOSED', 'COMPLETED', 'CANCELED')),
          created_at_utc TEXT NOT NULL,
          CHECK (
              julianday(start_time_utc) IS NOT NULL
              AND julianday(end_time_utc) IS NOT NULL
              AND julianday(submission_deadline_utc) IS NOT NULL
              AND julianday(created_at_utc) IS NOT NULL
              AND julianday(end_time_utc) > julianday(start_time_utc)
              AND julianday(submission_deadline_utc) < julianday(start_time_utc)
          )
      )
      """;
  private static final String SESSION_LOOKUP_INDEX_SQL =
      "CREATE INDEX idx_auctions_session_id ON AUCTIONS (session_id)";
  private static final Set<String> SESSION_TRIGGERS =
      Set.of(
          "trg_auctions_session_insert",
          "trg_auctions_session_immutable",
          "trg_auctions_session_schedule_update",
          "trg_auctions_session_delete",
          "trg_items_session_category_update",
          "trg_sessions_schedule_immutable",
          "trg_sessions_capacity_update");
  private static final Map<String, String> SESSION_TRIGGER_SQL =
      Map.of(
          "trg_auctions_session_insert",
          """
          CREATE TRIGGER trg_auctions_session_insert
          BEFORE INSERT ON AUCTIONS
          WHEN NEW.session_id IS NOT NULL
          BEGIN
              SELECT CASE
                  WHEN NEW.status <> 'OPEN'
                  THEN RAISE(ABORT, 'session auctions must start OPEN')
              END;
              SELECT CASE
                  WHEN NOT EXISTS (
                      SELECT 1
                      FROM AUCTION_SESSIONS
                      WHERE session_id = NEW.session_id
                        AND status = 'OPEN'
                        AND julianday(submission_deadline_utc) IS NOT NULL
                        AND julianday('now') IS NOT NULL
                        AND julianday('now') < julianday(submission_deadline_utc)
                  )
                  THEN RAISE(ABORT, 'session is not accepting submissions')
              END;
              SELECT CASE
                  WHEN NOT EXISTS (
                      SELECT 1
                      FROM ITEMS i
                      JOIN AUCTION_SESSIONS s ON s.session_id = NEW.session_id
                      WHERE i.item_id = NEW.item_id
                        AND i.category = s.category
                  )
                  THEN RAISE(ABORT, 'item category does not match session category')
              END;
              SELECT CASE
                  WHEN NOT EXISTS (
                      SELECT 1
                      FROM AUCTION_SESSIONS
                      WHERE session_id = NEW.session_id
                        AND start_time_utc = NEW.start_time_utc
                        AND end_time_utc = NEW.end_time_utc
                  )
                  THEN RAISE(ABORT, 'auction schedule does not match session schedule')
              END;
              SELECT CASE
                  WHEN (
                      SELECT COUNT(*)
                      FROM AUCTIONS
                      WHERE session_id = NEW.session_id
                  ) >= (
                      SELECT max_lots
                      FROM AUCTION_SESSIONS
                      WHERE session_id = NEW.session_id
                  )
                  THEN RAISE(ABORT, 'session lot capacity exceeded')
              END;
          END
          """,
          "trg_auctions_session_delete",
          """
          CREATE TRIGGER trg_auctions_session_delete
          BEFORE DELETE ON AUCTIONS
          WHEN OLD.session_id IS NOT NULL
          BEGIN
              SELECT RAISE(ABORT, 'session lot registrations cannot be deleted');
          END
          """,
          "trg_auctions_session_immutable",
          """
          CREATE TRIGGER trg_auctions_session_immutable
          BEFORE UPDATE OF session_id ON AUCTIONS
          WHEN NEW.session_id IS NOT OLD.session_id
          BEGIN
              SELECT RAISE(ABORT, 'auction session assignment is immutable');
          END
          """,
          "trg_auctions_session_schedule_update",
          """
          CREATE TRIGGER trg_auctions_session_schedule_update
          BEFORE UPDATE OF start_time_utc, end_time_utc ON AUCTIONS
          WHEN OLD.session_id IS NOT NULL
           AND NOT EXISTS (
              SELECT 1
              FROM AUCTION_SESSIONS
              WHERE session_id = OLD.session_id
                AND start_time_utc = NEW.start_time_utc
                AND end_time_utc = NEW.end_time_utc
           )
          BEGIN
              SELECT RAISE(ABORT, 'auction schedule does not match session schedule');
          END
          """,
          "trg_items_session_category_update",
          """
          CREATE TRIGGER trg_items_session_category_update
          BEFORE UPDATE OF category ON ITEMS
          WHEN NEW.category IS NOT OLD.category
           AND EXISTS (
              SELECT 1
              FROM AUCTIONS a
              JOIN AUCTION_SESSIONS s ON s.session_id = a.session_id
              WHERE a.item_id = OLD.item_id
                AND NEW.category <> s.category
           )
          BEGIN
              SELECT RAISE(ABORT, 'item category conflicts with session category');
          END
          """,
          "trg_sessions_schedule_immutable",
          """
          CREATE TRIGGER trg_sessions_schedule_immutable
          BEFORE UPDATE OF category, start_time_utc, end_time_utc,
                           submission_deadline_utc ON AUCTION_SESSIONS
          WHEN EXISTS (
              SELECT 1 FROM AUCTIONS WHERE session_id = OLD.session_id
          )
           AND (
              NEW.category IS NOT OLD.category
              OR NEW.start_time_utc IS NOT OLD.start_time_utc
              OR NEW.end_time_utc IS NOT OLD.end_time_utc
              OR NEW.submission_deadline_utc IS NOT OLD.submission_deadline_utc
           )
          BEGIN
              SELECT RAISE(ABORT, 'session schedule/category is immutable after submission');
          END
          """,
          "trg_sessions_capacity_update",
          """
          CREATE TRIGGER trg_sessions_capacity_update
          BEFORE UPDATE OF max_lots ON AUCTION_SESSIONS
          WHEN NEW.max_lots < (
              SELECT COUNT(*)
              FROM AUCTIONS
              WHERE session_id = OLD.session_id
          )
          BEGIN
              SELECT RAISE(ABORT, 'max_lots is below existing lot count');
          END
          """);
  private static final Set<String> APPLICATION_TABLES =
      Set.of("USERS", "USER_ROLES", "ITEMS", "AUCTIONS", "BIDS");
  private static final Map<String, Set<String>> REQUIRED_COLUMNS =
      Map.of(
          "USERS",
          Set.of(
              "user_id",
              "username",
              "email",
              "phone",
              "password_hash",
              "display_name",
              "created_at_utc",
              "is_active"),
          "USER_ROLES",
          Set.of("user_id", "role"),
          "ITEMS",
          Set.of(
              "item_id",
              "owner_id",
              "name",
              "description",
              "category",
              "created_at_utc",
              "is_active"),
          "AUCTIONS",
          Set.of(
              "auction_id",
              "item_id",
              "seller_id",
              "starting_price_vnd",
              "start_time_utc",
              "end_time_utc",
              "status"),
          "BIDS",
          Set.of(
              "bid_id",
              "auction_id",
              "bidder_id",
              "amount_vnd",
              "bid_time_utc"));

  private DatabaseInitializer() {}

  /**
   * Initializes the database schema using a connection obtained from
   * {@link DatabaseConnection}.
   *
   * <p>The connection is automatically closed after initialization.</p>
   *
   * @throws SQLException if a database connection cannot be obtained
   *     or the schema initialization fails
   */
  public static void initialize() throws SQLException {
    try (Connection connection = DatabaseConnection.getConnection()) {
      initialize(connection);
    }
  }

  /**
   * Initializes the database schema using the provided connection.
   *
   * @param connection database connection used to initialize the schema
   * @throws SQLException if the connection is null or schema initialization fails
   */
  public static void initialize(Connection connection) throws SQLException {
    if (connection == null) {
      throw new SQLException("Database connection must not be null");
    }

    int version = getUserVersion(connection);
    if (version > CURRENT_SCHEMA_VERSION) {
      throw incompatibleDatabase(
          "Unsupported schema version "
              + version
              + "; this application supports version "
              + CURRENT_SCHEMA_VERSION);
    }

    Set<String> applicationTables = findApplicationTables(connection);
    if (applicationTables.isEmpty()) {
      if (version == 0 && findAllTables(connection).isEmpty()) {
        initializeFreshDatabase(connection);
        return;
      }
      throw incompatibleDatabase(
          "existing database is missing all required application tables");
    }

    if (!applicationTables.contains("USERS")) {
      throw incompatibleDatabase("existing database is missing the required USERS table");
    }

    Set<String> userColumns = findColumns(connection, "USERS");
    if (!userColumns.contains("phone")) {
      throw new SQLException(
          "USERS table is missing the required phone column. "
              + "An explicit data migration is required; "
              + "the database schema and user_version have not been modified.");
    }

    if (version == 1) {
      validateCurrentSchema(connection, true, true);
      ensureItemCategoriesCanBeMigrated(connection);
      migrateVersionOneToTwo(connection);
      migrateVersionTwoToThree(connection);
      migrateVersionThreeToFour(connection);
      migrateVersionFourToFive(connection);
      migrateVersionFiveToSix(connection);
      migrateVersionSixToSeven(connection);
      migrateVersionSevenToEight(connection);
    } else if (version == 0) {
      boolean hasLegacyPaidStatus = hasLegacyPaidStatusConstraint(connection);
      boolean hasLegacyItemCategories =
          hasLegacyItemsCategoryConstraint(connection);
      validateCurrentSchema(connection, hasLegacyPaidStatus, true);
      if (hasLegacyItemCategories) {
        ensureItemCategoriesCanBeMigrated(connection);
      }
      if (hasLegacyPaidStatus) {
        migrateVersionOneToTwo(connection);
      }
      migrateVersionTwoToThree(connection);
      migrateVersionThreeToFour(connection);
      migrateVersionFourToFive(connection);
      migrateVersionFiveToSix(connection);
      migrateVersionSixToSeven(connection);
      migrateVersionSevenToEight(connection);
    } else if (version == 2) {
      boolean hasLegacyItemCategories =
          hasLegacyItemsCategoryConstraint(connection);
      validateCurrentSchema(connection, false, true);
      if (hasLegacyItemCategories) {
        ensureItemCategoriesCanBeMigrated(connection);
      }
      migrateVersionTwoToThree(connection);
      migrateVersionThreeToFour(connection);
      migrateVersionFourToFive(connection);
      migrateVersionFiveToSix(connection);
      migrateVersionSixToSeven(connection);
      migrateVersionSevenToEight(connection);
    } else if (version == 3) {
      migrateVersionThreeToFour(connection);
      migrateVersionFourToFive(connection);
      migrateVersionFiveToSix(connection);
      migrateVersionSixToSeven(connection);
      migrateVersionSevenToEight(connection);
    } else if (version == VERSION_FOUR) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      migrateVersionFourToFive(connection);
      migrateVersionFiveToSix(connection);
      migrateVersionSixToSeven(connection);
      migrateVersionSevenToEight(connection);
    } else if (version == VERSION_FIVE) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      migrateVersionFiveToSix(connection);
      migrateVersionSixToSeven(connection);
      migrateVersionSevenToEight(connection);
    } else if (version == VERSION_SEVEN) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      validateVersionSevenSchema(connection);
      migrateVersionSevenToEight(connection);
    } else if (version == VERSION_EIGHT) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      validateVersionSevenSchema(connection);
      validateVersionEightSchema(connection);
    } else if (version == VERSION_NINE) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      validateVersionSevenSchema(connection);
      validateVersionEightSchema(connection);
      validateVersionNineSchema(connection);
    } else if (version == VERSION_TEN) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      validateVersionSevenSchema(connection);
      validateVersionEightSchema(connection);
      validateVersionNineSchema(connection);
      validateVersionTenSchema(connection);
    } else if (version == VERSION_ELEVEN) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      validateVersionSevenSchema(connection);
      validateVersionEightSchema(connection);
      validateVersionNineSchema(connection);
      validateVersionTenSchema(connection);
      validateVersionElevenSchema(connection);
    } else if (version == VERSION_TWELVE) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      validateVersionSevenSchema(connection);
      validateVersionEightSchema(connection);
      validateVersionNineSchema(connection);
      validateVersionTenSchema(connection);
      validateVersionElevenSchema(connection);
      validateVersionTwelveSchema(connection);
    } else if (version == VERSION_THIRTEEN) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      validateVersionSevenSchema(connection);
      validateVersionEightSchema(connection);
      validateVersionNineSchema(connection);
      validateVersionTenSchema(connection);
      validateVersionElevenSchema(connection);
      validateVersionTwelveSchema(connection);
      validateVersionThirteenSchema(connection);
    } else if (version == CURRENT_SCHEMA_VERSION) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      validateVersionSevenSchema(connection);
      validateVersionEightSchema(connection);
      validateVersionNineSchema(connection);
      validateVersionTenSchema(connection);
      validateVersionElevenSchema(connection);
      validateVersionTwelveSchema(connection);
      validateVersionThirteenSchema(connection);
      validateVersionFourteenSchema(connection);
    } else if (version == VERSION_SIX) {
      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      migrateVersionSixToSeven(connection);
      migrateVersionSevenToEight(connection);
    } else {
      throw incompatibleDatabase(
          "unsupported schema version " + version);
    }

    if (getUserVersion(connection) == VERSION_EIGHT) {
      migrateVersionEightToNine(connection);
    }
    if (getUserVersion(connection) == VERSION_NINE) {
      migrateVersionNineToTen(connection);
    }
    if (getUserVersion(connection) == VERSION_TEN) {
      migrateVersionTenToEleven(connection);
    }
    if (getUserVersion(connection) == VERSION_ELEVEN) {
      migrateVersionElevenToTwelve(connection);
    }
    if (getUserVersion(connection) == VERSION_TWELVE) {
      migrateVersionTwelveToThirteen(connection);
    }
    if (getUserVersion(connection) == VERSION_THIRTEEN) {
      migrateVersionThirteenToFourteen(connection);
    }
  }

  private static void initializeFreshDatabase(Connection connection) throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    try {
      connection.setAutoCommit(false);
      String schemaSql = loadSchema();
      try (Statement statement = connection.createStatement()) {
        statement.executeUpdate(schemaSql);
      }

      validateCurrentSchema(connection, false, false);
      validateVersionFourColumns(connection);
      validateVersionFiveSchema(connection);
      validateVersionSixSchema(connection);
      validateVersionSevenSchema(connection);
      validateVersionEightSchema(connection);
      validateVersionNineSchema(connection);
      validateVersionTenSchema(connection);
      validateVersionElevenSchema(connection);
      validateVersionTwelveSchema(connection);
      validateVersionThirteenSchema(connection);
      validateVersionFourteenSchema(connection);
      setUserVersion(connection, CURRENT_SCHEMA_VERSION);
      connection.commit();
    } catch (SQLException exception) {
      rollback(connection, exception);
      throw exception;
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static int getUserVersion(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
         var resultSet = statement.executeQuery("PRAGMA user_version")) {
      if (!resultSet.next()) {
        throw incompatibleDatabase("unable to read PRAGMA user_version");
      }
      return resultSet.getInt(1);
    }
  }

  private static Set<String> findApplicationTables(Connection connection)
      throws SQLException {
    Set<String> tables = new LinkedHashSet<>();
    String sql =
        "SELECT name FROM sqlite_master "
            + "WHERE type = 'table' AND name NOT LIKE 'sqlite_%'";
    try (Statement statement = connection.createStatement();
         var resultSet = statement.executeQuery(sql)) {
      while (resultSet.next()) {
        String name = resultSet.getString("name");
        if (APPLICATION_TABLES.contains(name)) {
          tables.add(name);
        }
      }
    }
    return tables;
  }

  private static Set<String> findAllTables(Connection connection)
      throws SQLException {
    Set<String> tables = new LinkedHashSet<>();
    String sql =
        "SELECT name FROM sqlite_master "
            + "WHERE type = 'table' AND name NOT LIKE 'sqlite_%'";
    try (Statement statement = connection.createStatement();
         var resultSet = statement.executeQuery(sql)) {
      while (resultSet.next()) {
        tables.add(resultSet.getString("name"));
      }
    }
    return tables;
  }

  private static Set<String> findColumns(Connection connection, String tableName)
      throws SQLException {
    Set<String> columns = new LinkedHashSet<>();
    try (Statement statement = connection.createStatement();
         var resultSet =
             statement.executeQuery("PRAGMA table_info(" + tableName + ")")) {
      while (resultSet.next()) {
        columns.add(resultSet.getString("name"));
      }
    }
    return columns;
  }

  private static void validateCurrentSchema(
      Connection connection,
      boolean allowPaidAuctionStatus,
      boolean allowLegacyItemCategories) throws SQLException {
    Set<String> tables = findApplicationTables(connection);
    Set<String> missingTables = new LinkedHashSet<>(APPLICATION_TABLES);
    missingTables.removeAll(tables);
    if (!missingTables.isEmpty()) {
      throw incompatibleDatabase(
          "existing database is missing required application tables: " + missingTables);
    }

    for (Map.Entry<String, Set<String>> entry : REQUIRED_COLUMNS.entrySet()) {
      Set<String> actualColumns = findColumns(connection, entry.getKey());
      Set<String> missingColumns =
          new LinkedHashSet<>(entry.getValue());
      missingColumns.removeAll(actualColumns);
      if (!missingColumns.isEmpty()) {
        throw incompatibleDatabase(
            "table "
                + entry.getKey()
                + " is missing required columns: "
                + missingColumns);
      }
    }

    validatePhoneConstraint(connection);
    validateUniqueColumn(connection, "username");
    validateUniqueColumn(connection, "email");
    validateRequiredNonNullUsersColumns(connection);
    validateNotNullColumns(
        connection,
        "USER_ROLES",
        Set.of("user_id", "role"));
    validateNotNullColumns(
        connection,
        "ITEMS",
        Set.of("owner_id"));
    validateNotNullColumns(
        connection,
        "AUCTIONS",
        Set.of("item_id", "seller_id"));
    validateNotNullColumns(
        connection,
        "BIDS",
        Set.of("auction_id", "bidder_id"));
    validatePrimaryKey(connection, "USERS", Set.of("user_id"));
    validateCompositePrimaryKey(connection, "USER_ROLES", Set.of("user_id", "role"));
    validateCompositePrimaryKey(connection, "ITEMS", Set.of("item_id"));
    validateCompositePrimaryKey(connection, "AUCTIONS", Set.of("auction_id"));
    validateCompositePrimaryKey(connection, "BIDS", Set.of("bid_id"));
    validateUsersChecks(connection);
    validateUserRolesConstraints(connection);
    validateItemsChecks(connection, allowLegacyItemCategories);
    validateAuctionsChecks(connection, allowPaidAuctionStatus);
    validateActiveAuctionIndex(connection);
    validateForeignKey(
        connection, "ITEMS", "owner_id", "USERS", "user_id");
    validateForeignKey(
        connection, "AUCTIONS", "item_id", "ITEMS", "item_id");
    validateForeignKey(
        connection, "AUCTIONS", "seller_id", "USERS", "user_id");
    validateForeignKey(
        connection, "BIDS", "auction_id", "AUCTIONS", "auction_id");
    validateForeignKey(
        connection, "BIDS", "bidder_id", "USERS", "user_id");
  }

  private static void validateVersionFourColumns(Connection connection)
      throws SQLException {
    Set<String> validatedColumns = new LinkedHashSet<>();
    try (Statement statement = connection.createStatement();
         var resultSet = statement.executeQuery("PRAGMA table_info(ITEMS)")) {
      while (resultSet.next()) {
        String name = resultSet.getString("name");
        if ("location".equals(name) || "image_path".equals(name)) {
          String type = resultSet.getString("type");
          if (!"TEXT".equalsIgnoreCase(type)
              || resultSet.getInt("notnull") != 0
              || resultSet.getString("dflt_value") != null) {
            throw incompatibleDatabase(
                "ITEMS."
                    + name
                    + " must be nullable TEXT without a default value");
          }
          validatedColumns.add(name);
        }
      }
    }

    Set<String> missingColumns = new LinkedHashSet<>(Set.of("location", "image_path"));
    missingColumns.removeAll(validatedColumns);
    if (!missingColumns.isEmpty()) {
      throw incompatibleDatabase(
          "ITEMS is missing required version 4 columns: " + missingColumns);
    }
  }

  private static void validateVersionFiveSchema(Connection connection)
      throws SQLException {
    Set<String> tables = findAllTables(connection);
    if (!tables.contains("AUCTION_SESSIONS")) {
      throw incompatibleDatabase("AUCTION_SESSIONS table is missing");
    }

    Set<String> sessionColumns = findColumns(connection, "AUCTION_SESSIONS");
    Set<String> expectedSessionColumns =
        Set.of(
            "session_id",
            "name",
            "description",
            "category",
            "start_time_utc",
            "end_time_utc",
            "submission_deadline_utc",
            "max_lots",
            "status",
            "created_at_utc");
    if (!sessionColumns.containsAll(expectedSessionColumns)) {
      Set<String> missing = new LinkedHashSet<>(expectedSessionColumns);
      missing.removeAll(sessionColumns);
      throw incompatibleDatabase(
          "AUCTION_SESSIONS is missing required columns: " + missing);
    }
    validatePrimaryKey(connection, "AUCTION_SESSIONS", Set.of("session_id"));
    validateNotNullColumns(
        connection,
        "AUCTION_SESSIONS",
        Set.of(
            "name",
            "category",
            "start_time_utc",
            "end_time_utc",
            "submission_deadline_utc",
            "max_lots",
            "status",
            "created_at_utc"));

    String sessionTableSql =
        normalizeSql(findCreateTableSql(connection, "AUCTION_SESSIONS"));
    if (!sessionTableSql.contains("categoryin('art','jewelry','vehicle')")
        || !sessionTableSql.contains(
        "statusin('draft','open','closed','completed','canceled')")
        || !sessionTableSql.contains(
        "typeof(max_lots)='integer'andmax_lotsbetween1and15")
        || !sessionTableSql.contains(
        "julianday(submission_deadline_utc)<julianday(start_time_utc)")
        || !sessionTableSql.contains(
        "julianday(end_time_utc)>julianday(start_time_utc)")) {
      throw incompatibleDatabase(
          "AUCTION_SESSIONS is missing required constraints");
    }

    Set<String> auctionColumns = findColumns(connection, "AUCTIONS");
    if (!auctionColumns.contains("session_id")) {
      throw incompatibleDatabase("AUCTIONS.session_id is missing");
    }
    validateForeignKey(
        connection,
        "AUCTIONS",
        "session_id",
        "AUCTION_SESSIONS",
        "session_id");
    validateSessionLookupIndex(connection);
    validateSessionTriggers(connection);
  }

  private static void validateVersionSixSchema(Connection connection)
      throws SQLException {
    try (Statement statement = connection.createStatement();
         var columns = statement.executeQuery("PRAGMA table_info(USERS)")) {
      while (columns.next()) {
        if ("avatar_media_id".equals(columns.getString("name"))) {
          if (!"INTEGER".equalsIgnoreCase(columns.getString("type"))
              || columns.getInt("notnull") != 0
              || columns.getString("dflt_value") != null) {
            throw incompatibleDatabase(
                "USERS.avatar_media_id must be nullable INTEGER without a default value");
          }
          return;
        }
      }
    }
    throw incompatibleDatabase("USERS.avatar_media_id column is missing");
  }

  private static void validateVersionSevenSchema(Connection connection)
      throws SQLException {
    Set<String> tables = findAllTables(connection);
    if (!tables.containsAll(
        Set.of("MEDIA", "MEDIA_UPLOAD_CHUNKS", "ITEM_MEDIA"))) {
      throw incompatibleDatabase("one or more version 7 media tables are missing");
    }

    validateColumns(
        connection,
        "MEDIA",
        Set.of(
            "media_id",
            "upload_id",
            "uploaded_by_user_id",
            "storage_key",
            "state",
            "expected_size_bytes",
            "next_offset",
            "size_bytes",
            "content_type",
            "sha256",
            "created_at_utc",
            "expires_at_utc",
            "completed_at_utc"));
    validatePrimaryKey(connection, "MEDIA", Set.of("media_id"));
    validateNotNullColumns(
        connection,
        "MEDIA",
        Set.of(
            "upload_id",
            "uploaded_by_user_id",
            "storage_key",
            "state",
            "expected_size_bytes",
            "next_offset",
            "created_at_utc",
            "expires_at_utc"));
    validateForeignKeyAction(
        connection, "MEDIA", "uploaded_by_user_id", "USERS", "user_id", "RESTRICT");
    String mediaSql = normalizeSql(findCreateTableSql(connection, "MEDIA"));
    if (!mediaSql.contains("upload_idtextnotnulluniquecheck(length(upload_id)=36")
        || !mediaSql.contains("substr(upload_id,9,1)='-'")
        || !mediaSql.contains("substr(upload_id,14,1)='-'")
        || !mediaSql.contains("substr(upload_id,19,1)='-'")
        || !mediaSql.contains("substr(upload_id,24,1)='-'")
        || !mediaSql.contains("length(replace(upload_id,'-',''))=32")
        || !mediaSql.contains("replace(upload_id,'-','')notglob'*[^0-9a-f]*'")
        || !mediaSql.contains("storage_keytextnotnulluniquecheck(length(storage_key)=36")
        || !mediaSql.contains("substr(storage_key,9,1)='-'")
        || !mediaSql.contains("substr(storage_key,14,1)='-'")
        || !mediaSql.contains("substr(storage_key,19,1)='-'")
        || !mediaSql.contains("substr(storage_key,24,1)='-'")
        || !mediaSql.contains("length(replace(storage_key,'-',''))=32")
        || !mediaSql.contains("replace(storage_key,'-','')notglob'*[^0-9a-f]*'")
        || !mediaSql.contains("statein('pending','ready')")
        || !mediaSql.contains("typeof(expected_size_bytes)='integer'")
        || !mediaSql.contains("expected_size_bytesbetween1and10485760")
        || !mediaSql.contains("typeof(next_offset)='integer'")
        || !mediaSql.contains("next_offsetbetween0andexpected_size_bytes")
        || !mediaSql.contains("state='pending'")
        || !mediaSql.contains("size_bytesisnull")
        || !mediaSql.contains("content_typeisnull")
        || !mediaSql.contains("sha256isnull")
        || !mediaSql.contains("completed_at_utcisnull")
        || !mediaSql.contains("state='ready'")
        || !mediaSql.contains("next_offset=expected_size_bytes")
        || !mediaSql.contains("typeof(size_bytes)='integer'")
        || !mediaSql.contains("size_bytes=expected_size_bytes")
        || !mediaSql.contains("content_typeisnotnull")
        || !mediaSql.contains("content_typein('image/jpeg','image/png')")
        || !mediaSql.contains("sha256isnotnull")
        || !mediaSql.contains("length(sha256)=64")
        || !mediaSql.contains("sha256notglob'*[^0-9a-f]*'")
        || !mediaSql.contains("completed_at_utcisnotnull")) {
      throw incompatibleDatabase("MEDIA is missing required state or size constraints");
    }

    validateColumns(
        connection,
        "MEDIA_UPLOAD_CHUNKS",
        Set.of("media_id", "byte_offset", "byte_length", "sha256", "created_at_utc"));
    validateCompositePrimaryKey(
        connection, "MEDIA_UPLOAD_CHUNKS", Set.of("media_id", "byte_offset"));
    validateNotNullColumns(
        connection,
        "MEDIA_UPLOAD_CHUNKS",
        Set.of("media_id", "byte_offset", "byte_length", "sha256", "created_at_utc"));
    validateForeignKeyAction(
        connection, "MEDIA_UPLOAD_CHUNKS", "media_id", "MEDIA", "media_id", "CASCADE");
    String chunkSql = normalizeSql(findCreateTableSql(connection, "MEDIA_UPLOAD_CHUNKS"));
    if (!chunkSql.contains("typeof(byte_offset)='integer'")
        || !chunkSql.contains("byte_offset>=0")
        || !chunkSql.contains("typeof(byte_length)='integer'")
        || !chunkSql.contains("byte_lengthbetween1and24576")
        || !chunkSql.contains("sha256textnotnullcheck")
        || !chunkSql.contains("length(sha256)=64")
        || !chunkSql.contains("sha256notglob'*[^0-9a-f]*'")) {
      throw incompatibleDatabase("MEDIA_UPLOAD_CHUNKS is missing required constraints");
    }

    validateColumns(
        connection,
        "ITEM_MEDIA",
        Set.of("item_id", "media_id", "position", "is_cover"));
    validateNotNullColumns(
        connection, "ITEM_MEDIA", Set.of("item_id", "media_id", "position", "is_cover"));
    validateForeignKeyAction(
        connection, "ITEM_MEDIA", "item_id", "ITEMS", "item_id", "RESTRICT");
    validateForeignKeyAction(
        connection, "ITEM_MEDIA", "media_id", "MEDIA", "media_id", "RESTRICT");
    String itemMediaSql = normalizeSql(findCreateTableSql(connection, "ITEM_MEDIA"));
    if (!itemMediaSql.contains("unique(item_id,media_id)")
        || !itemMediaSql.contains("typeof(position)='integer'")
        || !itemMediaSql.contains("positionbetween0and5")
        || !itemMediaSql.contains("typeof(is_cover)='integer'")
        || !itemMediaSql.contains("is_coverin(0,1)")) {
      throw incompatibleDatabase("ITEM_MEDIA is missing required gallery constraints");
    }
    validateUniqueIndexColumns(
        connection, "ITEM_MEDIA", Set.of("item_id", "media_id"));
    validateIndex(
        connection,
        "ITEM_MEDIA",
        "ux_item_media_position",
        true,
        false,
        Set.of("item_id", "position"),
        ITEM_MEDIA_POSITION_INDEX_SQL);
    validateIndex(
        connection,
        "ITEM_MEDIA",
        "ux_item_media_cover",
        true,
        true,
        Set.of("item_id"),
        ITEM_MEDIA_COVER_INDEX_SQL);
    validateIndex(
        connection,
        "ITEM_MEDIA",
        "idx_item_media_media_id",
        false,
        false,
        Set.of("media_id"),
        ITEM_MEDIA_MEDIA_INDEX_SQL);
    validateIndex(
        connection,
        "MEDIA",
        "idx_media_owner_state_expiry",
        false,
        false,
        Set.of("uploaded_by_user_id", "state", "expires_at_utc"),
        MEDIA_OWNER_STATE_INDEX_SQL);
    validateNoForeignKey(connection, "USERS", "avatar_media_id");
  }

  private static void validateVersionEightSchema(Connection connection)
      throws SQLException {
    if (!findAllTables(connection).contains("USER_FAVORITES")) {
      throw incompatibleDatabase("USER_FAVORITES table is missing");
    }

    validateColumns(
        connection,
        "USER_FAVORITES",
        Set.of("user_id", "item_id", "created_at_utc"));
    validateCompositePrimaryKey(
        connection, "USER_FAVORITES", Set.of("user_id", "item_id"));
    validateNotNullColumns(
        connection, "USER_FAVORITES", Set.of("user_id", "item_id", "created_at_utc"));
    validateForeignKeyAction(
        connection, "USER_FAVORITES", "user_id", "USERS", "user_id", "RESTRICT");
    validateForeignKeyAction(
        connection, "USER_FAVORITES", "item_id", "ITEMS", "item_id", "RESTRICT");
    String favoritesSql = normalizeSql(findCreateTableSql(connection, "USER_FAVORITES"));
    if (!favoritesSql.contains("check(julianday(created_at_utc)isnotnull)")) {
      throw incompatibleDatabase(
          "USER_FAVORITES.created_at_utc must contain a valid UTC timestamp");
    }
    validateIndex(
        connection,
        "USER_FAVORITES",
        "idx_user_favorites_user_created_item",
        false,
        false,
        Set.of("user_id", "created_at_utc", "item_id"),
        USER_FAVORITES_ORDER_INDEX_SQL);
  }

  private static void validateVersionNineSchema(Connection connection)
      throws SQLException {
    if (!findAllTables(connection).contains("LISTING_SUBMISSIONS")) {
      throw incompatibleDatabase("LISTING_SUBMISSIONS table is missing");
    }

    validateColumns(
        connection,
        "LISTING_SUBMISSIONS",
        Set.of(
            "user_id",
            "submission_id",
            "payload_sha256",
            "item_id",
            "auction_id",
            "created_at_utc"));
    validateCompositePrimaryKey(
        connection, "LISTING_SUBMISSIONS", Set.of("user_id", "submission_id"));
    validateNotNullColumns(
        connection,
        "LISTING_SUBMISSIONS",
        Set.of("user_id", "submission_id", "payload_sha256", "created_at_utc"));
    validateForeignKeyAction(
        connection, "LISTING_SUBMISSIONS", "user_id", "USERS", "user_id", "RESTRICT");
    validateForeignKeyAction(
        connection, "LISTING_SUBMISSIONS", "item_id", "ITEMS", "item_id", "RESTRICT");
    validateForeignKeyAction(
        connection,
        "LISTING_SUBMISSIONS",
        "auction_id",
        "AUCTIONS",
        "auction_id",
        "RESTRICT");

    String submissionsSql =
        normalizeSql(findCreateTableSql(connection, "LISTING_SUBMISSIONS"));
    if (!submissionsSql.contains("check(length(submission_id)=36")
        || !submissionsSql.contains("length(payload_sha256)=64")
        || !submissionsSql.contains("julianday(created_at_utc)isnotnull")
        || !submissionsSql.contains("item_idisnullandauction_idisnull")
        || !submissionsSql.contains("unique(item_id)")
        || !submissionsSql.contains("unique(auction_id)")) {
      throw incompatibleDatabase(
          "LISTING_SUBMISSIONS is missing required idempotency constraints");
    }
    validateUniqueIndexColumns(connection, "LISTING_SUBMISSIONS", Set.of("item_id"));
    validateUniqueIndexColumns(connection, "LISTING_SUBMISSIONS", Set.of("auction_id"));
  }

  private static void validateVersionTenSchema(Connection connection)
      throws SQLException {
    Set<String> tables = findAllTables(connection);
    if (!tables.containsAll(Set.of("ITEM_DETAILS", "LISTING_CONTACTS"))) {
      throw incompatibleDatabase(
          "one or more version 10 listing detail tables are missing");
    }

    validateColumns(
        connection,
        "ITEM_DETAILS",
        Set.of(
            "item_id",
            "category_detail",
            "signature",
            "provenance",
            "item_condition"));
    validatePrimaryKey(connection, "ITEM_DETAILS", Set.of("item_id"));
    validateNullableColumns(
        connection,
        "ITEM_DETAILS",
        Set.of(
            "category_detail",
            "signature",
            "provenance",
            "item_condition"));
    validateForeignKeyAction(
        connection, "ITEM_DETAILS", "item_id", "ITEMS", "item_id", "RESTRICT");
    String itemDetailsSql =
        normalizeSql(findCreateTableSql(connection, "ITEM_DETAILS"));
    if (!itemDetailsSql.contains(
        "category_detailtextcheck(category_detailisnullor"
            + "length(trim(category_detail))between1and250)")
        || !itemDetailsSql.contains(
        "signaturetextcheck(signatureisnullorsignaturein("
            + "'signed','unsigned','not_sure'))")
        || !itemDetailsSql.contains(
        "provenancetextcheck(provenanceisnullor"
            + "length(trim(provenance))between1and2000)")
        || !itemDetailsSql.contains(
        "item_conditiontextcheck(item_conditionisnullor"
            + "length(trim(item_condition))between1and500)")) {
      throw incompatibleDatabase(
          "ITEM_DETAILS is missing required detail constraints");
    }

    validateColumns(
        connection,
        "LISTING_CONTACTS",
        Set.of("auction_id", "full_name", "email", "country_code", "phone"));
    validatePrimaryKey(connection, "LISTING_CONTACTS", Set.of("auction_id"));
    validateNotNullColumns(
        connection,
        "LISTING_CONTACTS",
        Set.of("full_name", "email", "country_code", "phone"));
    validateForeignKeyAction(
        connection,
        "LISTING_CONTACTS",
        "auction_id",
        "AUCTIONS",
        "auction_id",
        "RESTRICT");
    String contactsSql =
        normalizeSql(findCreateTableSql(connection, "LISTING_CONTACTS"));
    if (!contactsSql.contains(
        "full_nametextnotnullcheck(length(trim(full_name))between1and160)")
        || !contactsSql.contains(
        "emailtextnotnullcheck(length(email)between3and254)")
        || !contactsSql.contains(
        "country_codetextnotnullcheck(length(country_code)between2and5"
            + "andsubstr(country_code,1,1)='+')")
        || !contactsSql.contains(
        "phonetextnotnullcheck(length(phone)between7and15)")) {
      throw incompatibleDatabase(
          "LISTING_CONTACTS is missing required contact constraints");
    }
  }

  private static void validateVersionElevenSchema(Connection connection)
      throws SQLException {
    Set<String> validatedColumns = new LinkedHashSet<>();
    try (Statement statement = connection.createStatement();
         var resultSet = statement.executeQuery("PRAGMA table_info(ITEMS)")) {
      while (resultSet.next()) {
        String name = resultSet.getString("name");
        if ("owner_name".equals(name)
            || "owner_email".equals(name)
            || "owner_phone".equals(name)) {
          String type = resultSet.getString("type");
          if (!"TEXT".equalsIgnoreCase(type)
              || resultSet.getInt("notnull") != 0
              || resultSet.getString("dflt_value") != null) {
            throw incompatibleDatabase(
                "ITEMS."
                    + name
                    + " must be nullable TEXT without a default value");
          }
          validatedColumns.add(name);
        }
      }
    }

    Set<String> missingColumns =
        new LinkedHashSet<>(Set.of("owner_name", "owner_email", "owner_phone"));
    missingColumns.removeAll(validatedColumns);
    if (!missingColumns.isEmpty()) {
      throw incompatibleDatabase(
          "ITEMS is missing required version 11 columns: " + missingColumns);
    }
  }

  private static void validateVersionTwelveSchema(Connection connection)
      throws SQLException {
    Set<String> validatedColumns = new LinkedHashSet<>();
    try (Statement statement = connection.createStatement();
         var resultSet = statement.executeQuery("PRAGMA table_info(AUCTION_SESSIONS)")) {
      while (resultSet.next()) {
        String name = resultSet.getString("name");
        if ("location".equals(name) || "viewing_time".equals(name)) {
          String type = resultSet.getString("type");
          if (!"TEXT".equalsIgnoreCase(type)
              || resultSet.getInt("notnull") != 0
              || resultSet.getString("dflt_value") != null) {
            throw incompatibleDatabase(
                "AUCTION_SESSIONS."
                    + name
                    + " must be nullable TEXT without a default value");
          }
          validatedColumns.add(name);
        }
      }
    }

    Set<String> missingColumns =
        new LinkedHashSet<>(Set.of("location", "viewing_time"));
    missingColumns.removeAll(validatedColumns);
    if (!missingColumns.isEmpty()) {
      throw incompatibleDatabase(
          "AUCTION_SESSIONS is missing required version 12 columns: " + missingColumns);
    }
  }

  private static void validateVersionThirteenSchema(Connection connection)
      throws SQLException {
    if (!findAllTables(connection).contains("USER_SESSION_FAVORITES")) {
      throw incompatibleDatabase("USER_SESSION_FAVORITES table is missing");
    }

    validateColumns(
        connection,
        "USER_SESSION_FAVORITES",
        Set.of("user_id", "session_id", "created_at_utc"));
    validateCompositePrimaryKey(
        connection, "USER_SESSION_FAVORITES", Set.of("user_id", "session_id"));
    validateNotNullColumns(
        connection,
        "USER_SESSION_FAVORITES",
        Set.of("user_id", "session_id", "created_at_utc"));
    validateForeignKeyAction(
        connection, "USER_SESSION_FAVORITES", "user_id", "USERS", "user_id", "RESTRICT");
    validateForeignKeyAction(
        connection,
        "USER_SESSION_FAVORITES",
        "session_id",
        "AUCTION_SESSIONS",
        "session_id",
        "RESTRICT");
    String favoritesSql =
        normalizeSql(findCreateTableSql(connection, "USER_SESSION_FAVORITES"));
    if (!favoritesSql.contains("check(julianday(created_at_utc)isnotnull)")) {
      throw incompatibleDatabase(
          "USER_SESSION_FAVORITES.created_at_utc must contain a valid UTC timestamp");
    }
    validateIndex(
        connection,
        "USER_SESSION_FAVORITES",
        "idx_user_session_favorites_user_created_session",
        false,
        false,
        Set.of("user_id", "created_at_utc", "session_id"),
        USER_SESSION_FAVORITES_ORDER_INDEX_SQL);
  }

  private static void validateColumns(
      Connection connection, String tableName, Set<String> requiredColumns)
      throws SQLException {
    Set<String> actualColumns = findColumns(connection, tableName);
    if (!actualColumns.containsAll(requiredColumns)) {
      Set<String> missing = new LinkedHashSet<>(requiredColumns);
      missing.removeAll(actualColumns);
      throw incompatibleDatabase(
          "table " + tableName + " is missing required columns: " + missing);
    }
  }

  /**
   * Validates the version 14 Auction Session cover image column.
   */
  private static void validateVersionFourteenSchema(
      Connection connection
  ) throws SQLException {

    Set<String> columns = findColumns(
        connection,
        "AUCTION_SESSIONS"
    );

    if (!columns.contains("cover_media_id")) {
      throw incompatibleDatabase(
          "AUCTION_SESSIONS.cover_media_id is missing"
      );
    }

    boolean validColumn = false;

    try (Statement statement = connection.createStatement();
         var resultSet = statement.executeQuery(
             "PRAGMA table_info(AUCTION_SESSIONS)"
         )) {

      while (resultSet.next()) {
        if (!"cover_media_id".equals(
            resultSet.getString("name"))) {
          continue;
        }

        String type = resultSet.getString("type");

        if (!"INTEGER".equalsIgnoreCase(type)
            || resultSet.getInt("notnull") != 0
            || resultSet.getString("dflt_value") != null) {

          throw incompatibleDatabase(
              "AUCTION_SESSIONS.cover_media_id "
                  + "must be nullable INTEGER without default"
          );
        }

        validColumn = true;
        break;
      }
    }

    if (!validColumn) {
      throw incompatibleDatabase(
          "AUCTION_SESSIONS.cover_media_id is invalid"
      );
    }

    validateForeignKeyAction(
        connection,
        "AUCTION_SESSIONS",
        "cover_media_id",
        "MEDIA",
        "media_id",
        "RESTRICT"
    );
  }

  private static void validateUniqueIndexColumns(
      Connection connection, String tableName, Set<String> requiredColumns)
      throws SQLException {
    try (Statement statement = connection.createStatement();
         var indexes = statement.executeQuery("PRAGMA index_list(" + tableName + ")")) {
      while (indexes.next()) {
        if (indexes.getInt("unique") != 1) {
          continue;
        }
        Set<String> columns = readIndexColumns(connection, indexes.getString("name"));
        if (columns.equals(requiredColumns)) {
          return;
        }
      }
    }
    throw incompatibleDatabase(
        tableName + " is missing a unique index on " + requiredColumns);
  }

  private static void validateIndex(
      Connection connection,
      String tableName,
      String indexName,
      boolean unique,
      boolean partial,
      Set<String> expectedColumns,
      String expectedSql) throws SQLException {
    try (Statement statement = connection.createStatement();
         var indexes = statement.executeQuery("PRAGMA index_list(" + tableName + ")")) {
      while (indexes.next()) {
        if (!indexName.equals(indexes.getString("name"))) {
          continue;
        }
        if ((indexes.getInt("unique") != 0) != unique
            || (indexes.getInt("partial") != 0) != partial
            || !readIndexColumns(connection, indexName).equals(expectedColumns)) {
          throw incompatibleDatabase(indexName + " has incompatible index properties");
        }
        String actual = normalizeSql(findIndexSql(connection, indexName))
            .replace("createuniqueindexifnotexists", "createuniqueindex")
            .replace("createindexifnotexists", "createindex");
        String expected = normalizeSql(expectedSql)
            .replace("createuniqueindexifnotexists", "createuniqueindex")
            .replace("createindexifnotexists", "createindex");
        if (!actual.equals(expected)) {
          throw incompatibleDatabase(indexName + " has an incompatible definition");
        }
        return;
      }
    }
    throw incompatibleDatabase("required index " + indexName + " is missing");
  }

  private static Set<String> readIndexColumns(Connection connection, String indexName)
      throws SQLException {
    Set<String> columns = new LinkedHashSet<>();
    String escapedName = indexName.replace("\"", "\"\"");
    try (Statement statement = connection.createStatement();
         var resultSet =
             statement.executeQuery("PRAGMA index_info(\"" + escapedName + "\")")) {
      while (resultSet.next()) {
        columns.add(resultSet.getString("name"));
      }
    }
    return columns;
  }

  private static void validateNoForeignKey(
      Connection connection, String tableName, String columnName) throws SQLException {
    try (Statement statement = connection.createStatement();
         var foreignKeys =
             statement.executeQuery("PRAGMA foreign_key_list(" + tableName + ")")) {
      while (foreignKeys.next()) {
        if (columnName.equalsIgnoreCase(foreignKeys.getString("from"))) {
          throw incompatibleDatabase(
              tableName + "." + columnName + " must not have a foreign key in version 7");
        }
      }
    }
  }

  private static void validateSessionLookupIndex(Connection connection)
      throws SQLException {
    try (Statement statement = connection.createStatement();
         var indexes = statement.executeQuery("PRAGMA index_list(AUCTIONS)")) {
      while (indexes.next()) {
        if (!"idx_auctions_session_id".equals(indexes.getString("name"))) {
          continue;
        }
        if (indexes.getInt("unique") != 0 || indexes.getInt("partial") != 0) {
          throw incompatibleDatabase(
              "idx_auctions_session_id must be a non-unique full index");
        }
        try (Statement indexStatement = connection.createStatement();
             var columns =
                 indexStatement.executeQuery(
                     "PRAGMA index_info(\"idx_auctions_session_id\")")) {
          if (!columns.next()
              || !"session_id".equals(columns.getString("name"))
              || columns.next()) {
            throw incompatibleDatabase(
                "idx_auctions_session_id must index only session_id");
          }
        }
        if (!normalizeSql(findIndexSql(connection, "idx_auctions_session_id"))
            .equals(normalizeSql(SESSION_LOOKUP_INDEX_SQL))) {
          throw incompatibleDatabase(
              "idx_auctions_session_id has an incompatible definition");
        }
        return;
      }
    }
    throw incompatibleDatabase("idx_auctions_session_id is missing");
  }

  private static void validateSessionTriggers(Connection connection)
      throws SQLException {
    Set<String> found = new LinkedHashSet<>();
    try (Statement statement = connection.createStatement();
         var triggers =
             statement.executeQuery(
                 "SELECT name, sql FROM sqlite_master WHERE type = 'trigger'")) {
      while (triggers.next()) {
        String name = triggers.getString("name");
        if (!SESSION_TRIGGERS.contains(name)) {
          continue;
        }
        String expected = SESSION_TRIGGER_SQL.get(name);
        String actual = triggers.getString("sql");
        if (actual == null
            || !normalizeSql(actual)
            .replace("createtriggerifnotexists", "createtrigger")
            .equals(normalizeSql(expected))) {
          throw incompatibleDatabase(
              "trigger " + name + " has an incompatible definition");
        }
        found.add(name);
      }
    }
    if (!found.equals(SESSION_TRIGGERS)) {
      Set<String> missing = new LinkedHashSet<>(SESSION_TRIGGERS);
      missing.removeAll(found);
      throw incompatibleDatabase("missing required session triggers: " + missing);
    }
  }

  private static void validatePrimaryKey(
      Connection connection,
      String tableName,
      Set<String> requiredColumns) throws SQLException {
    validateCompositePrimaryKey(connection, tableName, requiredColumns);
  }

  private static void validateCompositePrimaryKey(
      Connection connection,
      String tableName,
      Set<String> requiredColumns) throws SQLException {
    Set<String> primaryKeyColumns = new LinkedHashSet<>();
    try (Statement statement = connection.createStatement();
         var columns =
             statement.executeQuery("PRAGMA table_info(" + tableName + ")")) {
      while (columns.next()) {
        if (columns.getInt("pk") > 0) {
          primaryKeyColumns.add(columns.getString("name"));
        }
      }
    }
    if (!primaryKeyColumns.equals(requiredColumns)) {
      throw incompatibleDatabase(
          "table "
              + tableName
              + " does not have the required primary key "
              + requiredColumns);
    }
  }

  private static void validateUsersChecks(Connection connection) throws SQLException {
    String sql = findCreateTableSql(connection, "USERS");
    String normalized = normalizeSql(sql);
    if (!normalized.contains(
        "is_activeintegernotnulldefault1check(is_activein(0,1))")) {
      throw incompatibleDatabase(
          "USERS.is_active does not have the required CHECK constraint");
    }
  }

  private static void validateUserRolesConstraints(Connection connection)
      throws SQLException {
    String sql = findCreateTableSql(connection, "USER_ROLES");
    String normalized = normalizeSql(sql);
    if (!normalized.contains(
        "roletextnotnullcheck(rolein('bidder','seller','admin'))")) {
      throw incompatibleDatabase(
          "USER_ROLES.role does not have the required CHECK constraint");
    }

    validateForeignKey(
        connection,
        "USER_ROLES",
        "user_id",
        "USERS",
        "user_id");
    validateUserRolesForeignKeyAction(connection);
  }

  private static void validateUserRolesForeignKeyAction(Connection connection)
      throws SQLException {
    try (Statement statement = connection.createStatement();
         var foreignKeys =
             statement.executeQuery("PRAGMA foreign_key_list(USER_ROLES)")) {
      while (foreignKeys.next()) {
        if (foreignKeys.getString("table").equalsIgnoreCase("USERS")
            && foreignKeys.getString("from").equalsIgnoreCase("user_id")
            && foreignKeys.getString("to").equalsIgnoreCase("user_id")) {
          if (!"RESTRICT".equalsIgnoreCase(
              foreignKeys.getString("on_delete"))) {
            throw incompatibleDatabase(
                "USER_ROLES.user_id foreign key must use ON DELETE RESTRICT");
          }
          return;
        }
      }
    }
    throw incompatibleDatabase(
        "USER_ROLES.user_id foreign key to USERS is missing");
  }

  private static void validateItemsChecks(
      Connection connection,
      boolean allowLegacyCategories) throws SQLException {
    String normalized = normalizeSql(findCreateTableSql(connection, "ITEMS"));
    boolean currentCheck =
        normalized.contains(
            "categorytextnotnullcheck(categoryin('jewelry','art','vehicle'))");
    boolean legacyCheck =
        allowLegacyCategories
            && hasLegacyItemsCategoryConstraint(normalized);
    if (!currentCheck && !legacyCheck) {
      throw incompatibleDatabase(
          "ITEMS.category does not have the required CHECK constraint");
    }
  }

  private static boolean hasLegacyItemsCategoryConstraint(
      Connection connection) throws SQLException {
    return hasLegacyItemsCategoryConstraint(
        normalizeSql(findCreateTableSql(connection, "ITEMS")));
  }

  private static boolean hasLegacyItemsCategoryConstraint(String normalizedSql) {
    return normalizedSql.contains(
        "categorytextnotnullcheck(categoryin('electronics','art','vehicle'))");
  }

  private static void ensureItemCategoriesCanBeMigrated(Connection connection)
      throws SQLException {
    try (Statement statement = connection.createStatement();
         var resultSet =
             statement.executeQuery(
                 "SELECT 1 FROM ITEMS "
                     + "WHERE category NOT IN ('JEWELRY', 'ART', 'VEHICLE') "
                     + "LIMIT 1")) {
      if (resultSet.next()) {
        throw incompatibleDatabase(
            "ITEMS contains categories requiring manual reclassification "
                + "before migration");
      }
    }
  }

  private static void validateAuctionsChecks(
      Connection connection,
      boolean allowPaidStatus) throws SQLException {
    String normalized = normalizeSql(findCreateTableSql(connection, "AUCTIONS"));
    String expectedStatuses =
        allowPaidStatus
            ? "'open','running','finished','paid','canceled'"
            : "'open','running','finished','canceled'";
    if (!normalized.contains(
        "statustextnotnullcheck(statusin(" + expectedStatuses + "))")) {
      throw incompatibleDatabase(
          "AUCTIONS.status does not have the required CHECK constraint");
    }
    if (!normalized.contains("check(end_time_utc>start_time_utc)")) {
      throw incompatibleDatabase(
          "AUCTIONS.end_time_utc > start_time_utc "
              + "CHECK constraint is missing");
    }
  }

  private static boolean hasLegacyPaidStatusConstraint(Connection connection)
      throws SQLException {
    return normalizeSql(findCreateTableSql(connection, "AUCTIONS"))
        .contains("'paid'");
  }

  private static void migrateVersionOneToTwo(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    boolean foreignKeysEnabled = areForeignKeysEnabled(connection);
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    setForeignKeys(connection, false);
    try {
      connection.setAutoCommit(false);
      try {
        try (Statement statement = connection.createStatement()) {
          statement.execute(
              """
              CREATE TABLE AUCTIONS_v2 (
                  auction_id INTEGER PRIMARY KEY,
                  item_id INTEGER NOT NULL,
                  seller_id INTEGER NOT NULL,
                  starting_price_vnd INTEGER NOT NULL
                      CHECK (starting_price_vnd >= 0),
                  start_time_utc TEXT NOT NULL,
                  end_time_utc TEXT NOT NULL,
                  status TEXT NOT NULL
                      CHECK (status IN ('OPEN', 'RUNNING', 'FINISHED', 'CANCELED')),
                  CHECK (end_time_utc > start_time_utc),
                  FOREIGN KEY (item_id) REFERENCES ITEMS (item_id)
                      ON DELETE RESTRICT,
                  FOREIGN KEY (seller_id) REFERENCES USERS (user_id)
                      ON DELETE RESTRICT
              )
              """);
          statement.execute(
              """
              INSERT INTO AUCTIONS_v2 (
                  auction_id, item_id, seller_id, starting_price_vnd,
                  start_time_utc, end_time_utc, status
              )
              SELECT auction_id, item_id, seller_id, starting_price_vnd,
                     start_time_utc, end_time_utc,
                     CASE status WHEN 'PAID' THEN 'FINISHED' ELSE status END
              FROM AUCTIONS
              """);
          statement.execute("DROP TABLE AUCTIONS");
          statement.execute("ALTER TABLE AUCTIONS_v2 RENAME TO AUCTIONS");
          statement.execute(
              """
              CREATE UNIQUE INDEX ux_auctions_active_item
                  ON AUCTIONS (item_id)
                  WHERE status IN ('OPEN', 'RUNNING')
              """);
          statement.execute(
              "CREATE INDEX idx_auctions_item_id ON AUCTIONS (item_id)");
          statement.execute(
              """
              CREATE INDEX idx_auctions_status_start_time
                  ON AUCTIONS (status, start_time_utc)
              """);
        }

        validateCurrentSchema(connection, false, true);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, 2);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      try {
        connection.setAutoCommit(originalAutoCommit);
      } finally {
        setForeignKeys(connection, foreignKeysEnabled);
      }
    }
  }

  private static void migrateVersionTwoToThree(Connection connection)
      throws SQLException {
    if (!hasLegacyItemsCategoryConstraint(connection)) {
      validateCurrentSchema(connection, false, false);
      updateUserVersion(connection, 3);
      return;
    }

    boolean originalAutoCommit = connection.getAutoCommit();
    boolean foreignKeysEnabled = areForeignKeysEnabled(connection);
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    setForeignKeys(connection, false);
    try {
      connection.setAutoCommit(false);
      try {
        ensureItemCategoriesCanBeMigrated(connection);
        try (Statement statement = connection.createStatement()) {
          statement.execute(
              """
              CREATE TABLE ITEMS_v3 (
                  item_id INTEGER PRIMARY KEY,
                  owner_id INTEGER NOT NULL,
                  name TEXT NOT NULL,
                  description TEXT,
                  category TEXT NOT NULL
                      CHECK (category IN ('JEWELRY', 'ART', 'VEHICLE')),
                  created_at_utc TEXT NOT NULL,
                  is_active INTEGER NOT NULL DEFAULT 1
                      CHECK (is_active IN (0, 1)),
                  FOREIGN KEY (owner_id) REFERENCES USERS (user_id)
                      ON DELETE RESTRICT
              )
              """);
          statement.execute(
              """
              INSERT INTO ITEMS_v3 (
                  item_id, owner_id, name, description, category,
                  created_at_utc, is_active
              )
              SELECT item_id, owner_id, name, description, category,
                     created_at_utc, is_active
              FROM ITEMS
              """);
          statement.execute("DROP TABLE ITEMS");
          statement.execute("ALTER TABLE ITEMS_v3 RENAME TO ITEMS");
          statement.execute(
              "CREATE INDEX idx_items_owner_id ON ITEMS (owner_id)");
        }

        validateCurrentSchema(connection, false, false);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, 3);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      try {
        connection.setAutoCommit(originalAutoCommit);
      } finally {
        setForeignKeys(connection, foreignKeysEnabled);
      }
    }
  }

  private static void migrateVersionThreeToFour(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        Set<String> itemColumns = findColumns(connection, "ITEMS");
        try (Statement statement = connection.createStatement()) {
          if (!itemColumns.contains("location")) {
            statement.execute("ALTER TABLE ITEMS ADD COLUMN location TEXT");
          }
          if (!itemColumns.contains("image_path")) {
            statement.execute("ALTER TABLE ITEMS ADD COLUMN image_path TEXT");
          }
        }

        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_FOUR);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void migrateVersionFourToFive(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        try (Statement statement = connection.createStatement()) {
          statement.execute(SESSION_TABLE_SQL);
          statement.execute(
              """
              ALTER TABLE AUCTIONS
                  ADD COLUMN session_id INTEGER
                  REFERENCES AUCTION_SESSIONS(session_id) ON DELETE RESTRICT
              """);
          statement.execute(SESSION_LOOKUP_INDEX_SQL);
          for (String triggerSql : SESSION_TRIGGER_SQL.values()) {
            statement.execute(triggerSql);
          }
        }

        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_FIVE);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void migrateVersionFiveToSix(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        if (!findColumns(connection, "USERS").contains("avatar_media_id")) {
          try (Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE USERS ADD COLUMN avatar_media_id INTEGER");
          }
        }

        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_SIX);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void migrateVersionSixToSeven(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);

        try (Statement statement = connection.createStatement()) {
          statement.execute(MEDIA_TABLE_SQL);
          statement.execute(MEDIA_UPLOAD_CHUNKS_TABLE_SQL);
          statement.execute(ITEM_MEDIA_TABLE_SQL);
          statement.execute(ITEM_MEDIA_POSITION_INDEX_SQL);
          statement.execute(ITEM_MEDIA_COVER_INDEX_SQL);
          statement.execute(ITEM_MEDIA_MEDIA_INDEX_SQL);
          statement.execute(MEDIA_OWNER_STATE_INDEX_SQL);
        }

        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);
        validateVersionSevenSchema(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_SEVEN);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void migrateVersionSevenToEight(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);
        validateVersionSevenSchema(connection);

        try (Statement statement = connection.createStatement()) {
          statement.execute(USER_FAVORITES_TABLE_SQL);
          statement.execute(USER_FAVORITES_ORDER_INDEX_SQL);
        }

        validateVersionEightSchema(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_EIGHT);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void migrateVersionEightToNine(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);
        validateVersionSevenSchema(connection);
        validateVersionEightSchema(connection);

        try (Statement statement = connection.createStatement()) {
          statement.execute(LISTING_SUBMISSIONS_TABLE_SQL);
        }

        validateVersionNineSchema(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_NINE);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void migrateVersionNineToTen(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);
        validateVersionSevenSchema(connection);
        validateVersionEightSchema(connection);
        validateVersionNineSchema(connection);

        try (Statement statement = connection.createStatement()) {
          statement.execute(ITEM_DETAILS_TABLE_SQL);
          statement.execute(LISTING_CONTACTS_TABLE_SQL);
        }

        validateVersionTenSchema(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_TEN);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void migrateVersionTenToEleven(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);
        validateVersionSevenSchema(connection);
        validateVersionEightSchema(connection);
        validateVersionNineSchema(connection);
        validateVersionTenSchema(connection);

        Set<String> existingColumns = findColumns(connection, "ITEMS");
        try (Statement statement = connection.createStatement()) {
          if (!existingColumns.contains("owner_name")) {
            statement.execute("ALTER TABLE ITEMS ADD COLUMN owner_name TEXT");
          }
          if (!existingColumns.contains("owner_email")) {
            statement.execute("ALTER TABLE ITEMS ADD COLUMN owner_email TEXT");
          }
          if (!existingColumns.contains("owner_phone")) {
            statement.execute("ALTER TABLE ITEMS ADD COLUMN owner_phone TEXT");
          }
          statement.executeUpdate(
              """
              UPDATE ITEMS
              SET owner_name = (
                      SELECT display_name FROM USERS WHERE USERS.user_id = ITEMS.owner_id
                  ),
                  owner_email = (
                      SELECT email FROM USERS WHERE USERS.user_id = ITEMS.owner_id
                  ),
                  owner_phone = (
                      SELECT phone FROM USERS WHERE USERS.user_id = ITEMS.owner_id
                  )
              WHERE EXISTS (
                  SELECT 1 FROM USERS WHERE USERS.user_id = ITEMS.owner_id
              )
              """);
        }

        validateVersionElevenSchema(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_ELEVEN);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void migrateVersionElevenToTwelve(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);
        validateVersionSevenSchema(connection);
        validateVersionEightSchema(connection);
        validateVersionNineSchema(connection);
        validateVersionTenSchema(connection);
        validateVersionElevenSchema(connection);

        Set<String> existingColumns = findColumns(connection, "AUCTION_SESSIONS");
        try (Statement statement = connection.createStatement()) {
          if (!existingColumns.contains("location")) {
            statement.execute("ALTER TABLE AUCTION_SESSIONS ADD COLUMN location TEXT");
          }
          if (!existingColumns.contains("viewing_time")) {
            statement.execute("ALTER TABLE AUCTION_SESSIONS ADD COLUMN viewing_time TEXT");
          }
        }

        validateVersionTwelveSchema(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_TWELVE);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void migrateVersionTwelveToThirteen(Connection connection)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    if (!originalAutoCommit) {
      throw new SQLException("Schema migration requires an auto-commit connection");
    }

    try {
      connection.setAutoCommit(false);
      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);
        validateVersionSevenSchema(connection);
        validateVersionEightSchema(connection);
        validateVersionNineSchema(connection);
        validateVersionTenSchema(connection);
        validateVersionElevenSchema(connection);
        validateVersionTwelveSchema(connection);

        try (Statement statement = connection.createStatement()) {
          statement.execute(USER_SESSION_FAVORITES_TABLE_SQL);
          statement.execute(USER_SESSION_FAVORITES_ORDER_INDEX_SQL);
        }

        validateVersionThirteenSchema(connection);
        validateForeignKeyIntegrity(connection);
        setUserVersion(connection, VERSION_THIRTEEN);
        connection.commit();
      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  /**
   * Migrates schema version 13 to version 14.
   *
   * Adds an optional cover media reference to auction sessions.
   */
  private static void migrateVersionThirteenToFourteen(
      Connection connection
  ) throws SQLException {

    boolean originalAutoCommit = connection.getAutoCommit();

    if (!originalAutoCommit) {
      throw new SQLException(
          "Schema migration requires an auto-commit connection"
      );
    }

    try {
      connection.setAutoCommit(false);

      try {
        validateCurrentSchema(connection, false, false);
        validateVersionFourColumns(connection);
        validateVersionFiveSchema(connection);
        validateVersionSixSchema(connection);
        validateVersionSevenSchema(connection);
        validateVersionEightSchema(connection);
        validateVersionNineSchema(connection);
        validateVersionTenSchema(connection);
        validateVersionElevenSchema(connection);
        validateVersionTwelveSchema(connection);
        validateVersionThirteenSchema(connection);

        Set<String> existingColumns = findColumns(
            connection,
            "AUCTION_SESSIONS"
        );

        try (Statement statement = connection.createStatement()) {
          if (!existingColumns.contains("cover_media_id")) {
            statement.execute(
                """
                ALTER TABLE AUCTION_SESSIONS
                ADD COLUMN cover_media_id INTEGER
                REFERENCES MEDIA(media_id)
                ON DELETE RESTRICT
                """
            );
          }
        }

        validateVersionFourteenSchema(connection);
        validateForeignKeyIntegrity(connection);

        setUserVersion(connection, VERSION_FOURTEEN);

        connection.commit();

      } catch (SQLException failure) {
        rollback(connection, failure);
        throw failure;
      }

    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static boolean areForeignKeysEnabled(Connection connection)
      throws SQLException {
    try (Statement statement = connection.createStatement();
         var resultSet = statement.executeQuery("PRAGMA foreign_keys")) {
      if (!resultSet.next()) {
        throw new SQLException("Unable to read SQLite foreign-key setting");
      }
      return resultSet.getInt(1) != 0;
    }
  }

  private static void setForeignKeys(Connection connection, boolean enabled)
      throws SQLException {
    try (Statement statement = connection.createStatement()) {
      statement.execute("PRAGMA foreign_keys = " + (enabled ? "ON" : "OFF"));
    }
  }

  private static void validateForeignKeyIntegrity(Connection connection)
      throws SQLException {
    try (Statement statement = connection.createStatement();
         var violations = statement.executeQuery("PRAGMA foreign_key_check")) {
      if (violations.next()) {
        throw incompatibleDatabase(
            "foreign-key violation found during schema migration");
      }
    }
  }

  private static void validateActiveAuctionIndex(Connection connection)
      throws SQLException {
    try (Statement statement = connection.createStatement();
         var indexes =
             statement.executeQuery("PRAGMA index_list(AUCTIONS)")) {
      while (indexes.next()) {
        if (!"ux_auctions_active_item".equals(
            indexes.getString("name"))) {
          continue;
        }
        if (indexes.getInt("unique") != 1
            || indexes.getInt("partial") != 1) {
          throw incompatibleDatabase(
              "ux_auctions_active_item must be unique and partial");
        }

        Set<String> columns = new LinkedHashSet<>();
        String indexName = indexes.getString("name");
        try (Statement indexStatement = connection.createStatement();
             var indexColumns =
                 indexStatement.executeQuery(
                     "PRAGMA index_info(\""
                         + indexName.replace("\"", "\"\"")
                         + "\")")) {
          while (indexColumns.next()) {
            columns.add(indexColumns.getString("name"));
          }
        }
        if (!columns.equals(Set.of("item_id"))) {
          throw incompatibleDatabase(
              "ux_auctions_active_item must index only item_id");
        }

        String sql = findIndexSql(connection, indexName);
        String normalized = normalizeSql(sql);
        String predicate = extractActiveAuctionPredicate(normalized);
        if (!"statusin('open','running')".equals(predicate)) {
          throw incompatibleDatabase(
              "ux_auctions_active_item has an incompatible predicate");
        }
        return;
      }
    }
    throw incompatibleDatabase(
        "missing required partial unique index "
            + "ux_auctions_active_item");
  }

  private static void validateForeignKey(
      Connection connection,
      String fromTable,
      String fromColumn,
      String toTable,
      String toColumn) throws SQLException {
    boolean found = false;
    try (Statement statement = connection.createStatement();
         var foreignKeys =
             statement.executeQuery("PRAGMA foreign_key_list(" + fromTable + ")")) {
      while (foreignKeys.next()) {
        if (foreignKeys.getString("table").equalsIgnoreCase(toTable)
            && foreignKeys.getString("from").equalsIgnoreCase(fromColumn)
            && foreignKeys.getString("to").equalsIgnoreCase(toColumn)) {
          found = true;
          break;
        }
      }
    }
    if (!found) {
      throw incompatibleDatabase(
          "table "
              + fromTable
              + " is missing foreign key "
              + fromColumn
              + " -> "
              + toTable
              + "."
              + toColumn);
    }
  }

  private static void validateForeignKeyAction(
      Connection connection,
      String fromTable,
      String fromColumn,
      String toTable,
      String toColumn,
      String onDelete) throws SQLException {
    try (Statement statement = connection.createStatement();
         var foreignKeys =
             statement.executeQuery("PRAGMA foreign_key_list(" + fromTable + ")")) {
      while (foreignKeys.next()) {
        if (foreignKeys.getString("table").equalsIgnoreCase(toTable)
            && foreignKeys.getString("from").equalsIgnoreCase(fromColumn)
            && foreignKeys.getString("to").equalsIgnoreCase(toColumn)) {
          if (onDelete.equalsIgnoreCase(foreignKeys.getString("on_delete"))) {
            return;
          }
          throw incompatibleDatabase(
              "foreign key "
                  + fromTable
                  + "."
                  + fromColumn
                  + " -> "
                  + toTable
                  + "."
                  + toColumn
                  + " must use ON DELETE "
                  + onDelete);
        }
      }
    }
    throw incompatibleDatabase(
        "table "
            + fromTable
            + " is missing foreign key "
            + fromColumn
            + " -> "
            + toTable
            + "."
            + toColumn
            + " ON DELETE "
            + onDelete);
  }

  private static String findCreateTableSql(
      Connection connection,
      String tableName) throws SQLException {
    try (Statement statement = connection.createStatement();
         var resultSet =
             statement.executeQuery(
                 "SELECT sql FROM sqlite_master "
                     + "WHERE type = 'table' "
                     + "AND name = '" + tableName.replace("'", "''") + "'")) {
      if (!resultSet.next()) {
        throw incompatibleDatabase("required table " + tableName + " is missing");
      }
      String sql = resultSet.getString("sql");
      if (sql == null) {
        throw incompatibleDatabase(
            "unable to inspect required table " + tableName);
      }
      return sql;
    }
  }

  private static String findIndexSql(
      Connection connection,
      String indexName) throws SQLException {
    try (Statement statement = connection.createStatement();
         var resultSet =
             statement.executeQuery(
                 "SELECT sql FROM sqlite_master "
                     + "WHERE type = 'index' "
                     + "AND name = '" + indexName.replace("'", "''") + "'")) {
      if (!resultSet.next()) {
        throw incompatibleDatabase(
            "unable to inspect required index " + indexName);
      }
      String sql = resultSet.getString("sql");
      if (sql == null) {
        throw incompatibleDatabase(
            "unable to inspect required index " + indexName);
      }
      return sql;
    }
  }

  private static String normalizeSql(String sql) {
    return sql.replaceAll("\\s+", " ")
        .replace(" ", "")
        .toLowerCase()
        .replaceAll(";+$", "");
  }

  private static String extractActiveAuctionPredicate(String normalizedSql) {
    int whereIndex = normalizedSql.indexOf("where");
    if (whereIndex < 0) {
      return null;
    }
    String predicate = normalizedSql.substring(whereIndex + "where".length());
    if (predicate.endsWith(";")) {
      predicate = predicate.substring(0, predicate.length() - 1);
    }
    return predicate;
  }

  private static void validateRequiredNonNullUsersColumns(Connection connection)
      throws SQLException {
    Set<String> required =
        Set.of(
            "username",
            "email",
            "phone",
            "password_hash",
            "display_name",
            "created_at_utc",
            "is_active");
    try (Statement statement = connection.createStatement();
         var columns =
             statement.executeQuery("PRAGMA table_info(USERS)")) {
      while (columns.next()) {
        String name = columns.getString(2);
        if (required.contains(name) && columns.getInt(4) != 1) {
          throw incompatibleDatabase(
              "USERS." + name + " is not declared NOT NULL");
        }
      }
    }
  }

  private static void validateNotNullColumns(
      Connection connection,
      String tableName,
      Set<String> requiredColumns) throws SQLException {
    try (Statement statement = connection.createStatement();
         var columns =
             statement.executeQuery("PRAGMA table_info(" + tableName + ")")) {
      while (columns.next()) {
        String name = columns.getString("name");
        if (requiredColumns.contains(name) && columns.getInt("notnull") != 1) {
          throw incompatibleDatabase(
              tableName + "." + name + " is not declared NOT NULL");
        }
      }
    }
  }

  private static void validateNullableColumns(
      Connection connection,
      String tableName,
      Set<String> nullableColumns) throws SQLException {
    try (Statement statement = connection.createStatement();
         var columns =
             statement.executeQuery("PRAGMA table_info(" + tableName + ")")) {
      while (columns.next()) {
        String name = columns.getString("name");
        if (nullableColumns.contains(name)
            && (columns.getInt("notnull") != 0
            || columns.getString("dflt_value") != null)) {
          throw incompatibleDatabase(
              tableName + "." + name
                  + " must be nullable without a default value");
        }
      }
    }
  }

  private static void validateUniqueColumn(Connection connection, String columnName)
      throws SQLException {
    try (Statement statement = connection.createStatement();
         var indexes = statement.executeQuery("PRAGMA index_list(USERS)")) {
      while (indexes.next()) {
        if (indexes.getInt("unique") != 1) {
          continue;
        }
        if (indexes.getInt("partial") != 0) {
          continue;
        }

        String indexName = indexes.getString("name");
        Set<String> indexedColumns = new LinkedHashSet<>();
        try (Statement indexStatement = connection.createStatement();
             var columns =
                 indexStatement.executeQuery(
                     "PRAGMA index_info(\""
                         + indexName.replace("\"", "\"\"")
                         + "\")")) {
          while (columns.next()) {
            indexedColumns.add(columns.getString("name"));
          }
        }
        if (indexedColumns.equals(Set.of(columnName))) {
          return;
        }
      }
    }
    throw incompatibleDatabase(
        "USERS." + columnName + " is missing a full-column UNIQUE constraint");
  }

  private static void validatePhoneConstraint(Connection connection) throws SQLException {
    validateNotNullColumns(connection, "USERS", Set.of("phone"));
    validateUniqueColumn(connection, "phone");
  }

  private static void updateUserVersion(Connection connection, int version)
      throws SQLException {
    boolean originalAutoCommit = connection.getAutoCommit();
    try {
      connection.setAutoCommit(false);
      setUserVersion(connection, version);
      connection.commit();
    } catch (SQLException exception) {
      rollback(connection, exception);
      throw exception;
    } finally {
      connection.setAutoCommit(originalAutoCommit);
    }
  }

  private static void setUserVersion(Connection connection, int version)
      throws SQLException {
    try (Statement statement = connection.createStatement()) {
      statement.execute("PRAGMA user_version = " + version);
    }
  }

  private static void rollback(Connection connection, SQLException failure) {
    try {
      connection.rollback();
    } catch (SQLException rollbackFailure) {
      failure.addSuppressed(rollbackFailure);
    }
  }

  private static SQLException incompatibleDatabase(String reason) {
    return new SQLException("Incompatible database schema: " + reason);
  }

  private static String loadSchema() throws SQLException {
    try (InputStream input =
             DatabaseInitializer.class.getResourceAsStream(SCHEMA_RESOURCE)) {
      if (input == null) {
        throw new SQLException("Schema resource not found: " + SCHEMA_RESOURCE);
      }
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException exception) {
      throw new SQLException("Failed to read schema resource: " + SCHEMA_RESOURCE, exception);
    }
  }
}