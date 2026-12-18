package com.auction.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Creates a small, repeatable set of demo sessions and auction lots. */
public final class DemoDataSeeder {
  private static final String DEMO_PREFIX = "DEMO - ";
  private static final List<String> DEFAULT_SESSION_NAMES = List.of(
      "Fine Art Showcase",
      "Luxury Jewelry & Watches",
      "Collector Vehicles Auction");

  private DemoDataSeeder() {}

  /**
   * Replaces only the untouched default sessions with five demo sessions and five lots.
   *
   * <p>The operation is idempotent. It refuses to replace sessions if auctions, session
   * favorites, or non-default sessions already exist.</p>
   *
   * @param provider provider used to open the application database
   * @return number of demo lots inserted, or zero if demo data already exists
   * @throws SQLException if the database is not safe to seed or insertion fails
   */
  public static int seed(ConnectionProvider provider) throws SQLException {
    try (Connection connection = provider.getConnection()) {
      connection.setAutoCommit(false);
      try {
        int existingDemoSessions = count(
            connection,
            "SELECT COUNT(*) FROM AUCTION_SESSIONS WHERE name LIKE 'DEMO - %'");
        if (existingDemoSessions == 5) {
          connection.commit();
          System.out.println("Demo data already exists; skipping seed.");
          return 0;
        }
        if (existingDemoSessions != 0) {
          throw new SQLException("Partial demo data detected; refusing to seed again.");
        }

        ensureSafeToReplaceDefaults(connection);
        Seller seller = findSeller(connection);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        try (PreparedStatement deleteDefaults = connection.prepareStatement(
            "DELETE FROM AUCTION_SESSIONS")) {
          deleteDefaults.executeUpdate();
        }

        List<SessionSpec> sessions = createSessions(now);
        long[] sessionIds = new long[sessions.size()];
        for (int i = 0; i < sessions.size(); i++) {
          sessionIds[i] = insertSession(connection, sessions.get(i), now);
        }

        List<LotSpec> lots = List.of(
            new LotSpec(
                "Tranh sơn dầu - Hoàng hôn bên hồ",
                "Tranh phong cảnh sơn dầu, gam màu ấm, phù hợp bộ sưu tập nghệ thuật.",
                "ART", 18_000_000L, 1),
            new LotSpec(
                "Bình gốm men lam Bát Tràng",
                "Bình gốm thủ công họa tiết lam cổ điển, tình trạng trưng bày tốt.",
                "ART", 9_500_000L, 1),
            new LotSpec(
                "Vòng cổ bạc chạm hoa sen",
                "Vòng cổ bạc thủ công với mặt dây chuyền hoa sen.",
                "JEWELRY", 2_500_000L, 2),
            new LotSpec(
                "Honda Cub 81 - xe sưu tầm",
                "Xe máy cổ dành cho người chơi và sưu tầm xe đời cũ.",
                "VEHICLE", 28_000_000L, 3),
            new LotSpec(
                "Bộ tranh in giới hạn Đông Dương",
                "Bộ tranh in trang trí lấy cảm hứng từ mỹ thuật Đông Dương.",
                "ART", 4_000_000L, 4));

        for (LotSpec lot : lots) {
          SessionSpec session = sessions.get(lot.sessionIndex());
          long itemId = insertItem(connection, lot, seller, now);
          insertAuction(connection, itemId, seller.id(), sessionIds[lot.sessionIndex()],
              lot.startingPrice(), session.start(), session.end());
        }

        connection.commit();
        System.out.println("Seeded 5 demo sessions and 5 auction lots.");
        return lots.size();
      } catch (SQLException | RuntimeException failure) {
        try {
          connection.rollback();
        } catch (SQLException rollbackFailure) {
          failure.addSuppressed(rollbackFailure);
        }
        throw failure;
      }
    }
  }

  private static void ensureSafeToReplaceDefaults(Connection connection) throws SQLException {
    if (count(connection, "SELECT COUNT(*) FROM AUCTIONS") != 0) {
      throw new SQLException(
          "Demo seeding stopped: existing auctions were found. "
              + "Use a clean demo database to avoid changing existing data.");
    }
    if (count(connection, "SELECT COUNT(*) FROM USER_SESSION_FAVORITES") != 0) {
      throw new SQLException(
          "Demo seeding stopped: session favorites exist. "
              + "Existing user data was left untouched.");
    }

    String placeholders = String.join(",", DEFAULT_SESSION_NAMES.stream()
        .map(name -> "?")
        .toList());
    String sql = "SELECT COUNT(*) FROM AUCTION_SESSIONS WHERE name NOT IN ("
        + placeholders + ")";
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < DEFAULT_SESSION_NAMES.size(); i++) {
        statement.setString(i + 1, DEFAULT_SESSION_NAMES.get(i));
      }
      try (ResultSet resultSet = statement.executeQuery()) {
        if (resultSet.next() && resultSet.getInt(1) != 0) {
          throw new SQLException(
              "Demo seeding stopped: custom sessions already exist. "
                  + "No existing session was deleted.");
        }
      }
    }
  }

  private static Seller findSeller(Connection connection) throws SQLException {
    String sql = """
        SELECT u.user_id, u.display_name, u.email, u.phone
        FROM USERS u
        JOIN USER_ROLES r ON r.user_id = u.user_id
        WHERE r.role IN ('SELLER', 'ADMIN') AND u.is_active = 1
        ORDER BY CASE WHEN r.role = 'SELLER' THEN 0 ELSE 1 END, u.user_id
        LIMIT 1
        """;
    try (Statement statement = connection.createStatement();
         ResultSet resultSet = statement.executeQuery(sql)) {
      if (!resultSet.next()) {
        throw new SQLException(
            "Demo seeding requires an active SELLER or ADMIN account. "
                + "Create or promote a seller account first.");
      }
      return new Seller(
          resultSet.getLong("user_id"),
          resultSet.getString("display_name"),
          resultSet.getString("email"),
          resultSet.getString("phone"));
    }
  }

  private static List<SessionSpec> createSessions(Instant now) {
    Instant deadline = now.plus(2, ChronoUnit.DAYS);
    Instant start = now.plus(3, ChronoUnit.DAYS);
    Instant end = now.plus(5, ChronoUnit.DAYS);
    return List.of(
        new SessionSpec(
            DEMO_PREFIX + "Phiên nghệ thuật đã đóng",
            "Phiên đấu giá mẫu đã kết thúc.",
            "ART", start.minus(12, ChronoUnit.DAYS),
            start.minus(10, ChronoUnit.DAYS),
            start.minus(13, ChronoUnit.DAYS), 10, "CLOSED"),
        new SessionSpec(
            DEMO_PREFIX + "Bộ sưu tập nghệ thuật - FULL",
            "Phiên nghệ thuật đã đủ số lượng đăng ký.",
            "ART", start, end, deadline, 2, "OPEN"),
        new SessionSpec(
            DEMO_PREFIX + "Trang sức thủ công",
            "Phiên đấu giá trang sức, hiện vẫn còn chỗ.",
            "JEWELRY", start, end, deadline, 5, "OPEN"),
        new SessionSpec(
            DEMO_PREFIX + "Xe cổ sưu tầm",
            "Phiên đấu giá xe cổ, hiện vẫn còn chỗ.",
            "VEHICLE", start, end, deadline, 5, "OPEN"),
        new SessionSpec(
            DEMO_PREFIX + "Đồ sưu tầm nghệ thuật",
            "Phiên đấu giá đồ sưu tầm, hiện vẫn còn chỗ.",
            "ART", start, end, deadline, 5, "OPEN"));
  }

  private static long insertSession(
      Connection connection, SessionSpec session, Instant createdAt) throws SQLException {
    String sql = """
        INSERT INTO AUCTION_SESSIONS (
            name, description, location, viewing_time, category,
            start_time_utc, end_time_utc, submission_deadline_utc,
            max_lots, status, created_at_utc
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
    try (PreparedStatement statement =
        connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
      statement.setString(1, session.name());
      statement.setString(2, session.description());
      statement.setString(3, "Hà Nội");
      statement.setString(4, "09:00 - 17:00 (ICT)");
      statement.setString(5, session.category());
      statement.setString(6, session.start().toString());
      statement.setString(7, session.end().toString());
      statement.setString(8, session.deadline().toString());
      statement.setInt(9, session.maxLots());
      statement.setString(10, session.status());
      statement.setString(11, createdAt.toString());
      statement.executeUpdate();
      return generatedId(connection, statement);
    }
  }

  private static long insertItem(
      Connection connection, LotSpec lot, Seller seller, Instant createdAt)
      throws SQLException {
    String sql = """
        INSERT INTO ITEMS (
            owner_id, name, description, location, image_path, category,
            created_at_utc, is_active, owner_name, owner_email, owner_phone
        ) VALUES (?, ?, ?, ?, NULL, ?, ?, 1, ?, ?, ?)
        """;
    try (PreparedStatement statement =
        connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
      statement.setLong(1, seller.id());
      statement.setString(2, lot.name());
      statement.setString(3, lot.description());
      statement.setString(4, "Hà Nội");
      statement.setString(5, lot.category());
      statement.setString(6, createdAt.toString());
      statement.setString(7, seller.name());
      statement.setString(8, seller.email());
      statement.setString(9, seller.phone());
      statement.executeUpdate();
      return generatedId(connection, statement);
    }
  }

  private static void insertAuction(
      Connection connection,
      long itemId,
      long sellerId,
      long sessionId,
      long startingPrice,
      Instant start,
      Instant end) throws SQLException {
    String sql = """
        INSERT INTO AUCTIONS (
            item_id, seller_id, starting_price_vnd,
            start_time_utc, end_time_utc, status, session_id
        ) VALUES (?, ?, ?, ?, ?, 'OPEN', ?)
        """;
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setLong(1, itemId);
      statement.setLong(2, sellerId);
      statement.setLong(3, startingPrice);
      statement.setString(4, start.toString());
      statement.setString(5, end.toString());
      statement.setLong(6, sessionId);
      statement.executeUpdate();
    }
  }

  private static long generatedId(Connection connection, PreparedStatement statement)
      throws SQLException {
    try (ResultSet keys = statement.getGeneratedKeys()) {
      if (keys.next() && keys.getLong(1) > 0) {
        return keys.getLong(1);
      }
    }
    try (Statement fallback = connection.createStatement();
         ResultSet resultSet = fallback.executeQuery("SELECT last_insert_rowid()")) {
      if (resultSet.next() && resultSet.getLong(1) > 0) {
        return resultSet.getLong(1);
      }
    }
    throw new SQLException("SQLite did not return a generated ID.");
  }

  private static int count(Connection connection, String sql) throws SQLException {
    try (Statement statement = connection.createStatement();
         ResultSet resultSet = statement.executeQuery(sql)) {
      return resultSet.next() ? resultSet.getInt(1) : 0;
    }
  }

  private record Seller(long id, String name, String email, String phone) {}

  private record SessionSpec(
      String name,
      String description,
      String category,
      Instant start,
      Instant end,
      Instant deadline,
      int maxLots,
      String status) {}

  private record LotSpec(
      String name,
      String description,
      String category,
      long startingPrice,
      int sessionIndex) {}
}
