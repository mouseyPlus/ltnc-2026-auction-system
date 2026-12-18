package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionDAOTest {

  private static final Instant START =
      Instant.parse("2030-01-02T00:00:00Z");
  private static final Instant END =
      Instant.parse("2030-01-03T00:00:00Z");
  private static final Instant DEADLINE =
      Instant.parse("2030-01-01T00:00:00Z");
  private static final Instant CREATED =
      Instant.parse("2026-01-01T00:00:00Z");

  @Test
  void createDefaultsCapacityAndCrudRoundTrips(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    SessionDAO dao = new SessionDAO(support::openConnection);
    SessionDAO.AuctionSession session =
        new SessionDAO.AuctionSession(
            null,
            "January session",
            "Description",
            "ART",
            START,
            END,
            DEADLINE,
            "DRAFT",
            CREATED);

    Long id = dao.createSession(session);

    assertNotNull(id);
    SessionDAO.AuctionSession stored = dao.findById(id).orElseThrow();
    assertEquals(15, stored.maxLots());
    assertEquals("ART", stored.category());
    assertEquals(START, stored.startTimeUtc());
    assertEquals(1, dao.findAll().size());

    SessionDAO.AuctionSession updated =
        new SessionDAO.AuctionSession(
            id,
            "Updated",
            null,
            "VEHICLE",
            START,
            END,
            DEADLINE,
            12,
            "OPEN",
            CREATED);
    assertTrue(dao.updateSession(updated));
    assertEquals(updated, dao.findById(id).orElseThrow());
    assertFalse(dao.updateSession(new SessionDAO.AuctionSession(
        999L, "Missing", null, "ART", START, END, DEADLINE, 15, "DRAFT", CREATED)));

    assertTrue(dao.deleteSession(id));
    assertFalse(dao.deleteSession(id));
    assertEquals(Optional.empty(), dao.findById(id));
  }

  @Test
  void locationAndViewingTimeRoundTripAndRemainOptional(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    SessionDAO dao = new SessionDAO(support::openConnection);

    SessionDAO.AuctionSession withoutDetails =
        new SessionDAO.AuctionSession(
            null,
            "Session without details",
            "Description",
            "ART",
            START,
            END,
            DEADLINE,
            15,
            "OPEN",
            CREATED);
    Long plainId = dao.createSession(withoutDetails);
    SessionDAO.AuctionSession plain = dao.findById(plainId).orElseThrow();
    assertNull(plain.location());
    assertNull(plain.viewingTime());

    SessionDAO.AuctionSession withDetails =
        new SessionDAO.AuctionSession(
            null,
            "Session with details",
            "Description",
            "Hanoi",
            "9:00 AM - 5:00 PM",
            "JEWELRY",
            START,
            END,
            DEADLINE,
            10,
            "OPEN",
            CREATED);
    Long detailedId = dao.createSession(withDetails);
    SessionDAO.AuctionSession stored = dao.findById(detailedId).orElseThrow();
    assertEquals("Hanoi", stored.location());
    assertEquals("9:00 AM - 5:00 PM", stored.viewingTime());

    SessionDAO.AuctionSession updated =
        new SessionDAO.AuctionSession(
            detailedId,
            "Session with details",
            "Description",
            "Da Nang",
            "10:00 AM - 4:00 PM",
            "JEWELRY",
            START,
            END,
            DEADLINE,
            10,
            "CLOSED",
            CREATED);
    assertTrue(dao.updateSession(updated));
    assertEquals(updated, dao.findById(detailedId).orElseThrow());
  }

  @Test
  void maximumCapacityIsFifteenAndInvalidCapacityIsRejected(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    SessionDAO dao = new SessionDAO(support::openConnection);
    Long id =
        dao.createSession(
            new SessionDAO.AuctionSession(
                null,
                "Max capacity",
                null,
                "ART",
                START,
                END,
                DEADLINE,
                15,
                "DRAFT",
                CREATED));

    assertEquals(15, dao.findById(id).orElseThrow().maxLots());
    assertThrows(
        SQLException.class,
        () -> insertSessionWithCapacity(support, 0));
    assertThrows(
        SQLException.class,
        () -> insertSessionWithCapacity(support, 16));
  }

  @Test
  void deletingSessionWithLotsIsRejectedByForeignKey(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    SessionDAO dao = new SessionDAO(support::openConnection);
    Long id = dao.createSession(
        new SessionDAO.AuctionSession(
            null, "Has lots", null, "ART", START, END, DEADLINE, 15, "OPEN", CREATED));
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES "
              + "(1, 'user1', 'user1@example.com', '0900000001', 'hash', "
              + "'User 1', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          "INSERT INTO ITEMS (item_id, owner_id, name, category, created_at_utc) "
              + "VALUES (10, 1, 'Item 10', 'ART', '2026-01-01T00:00:00Z')");
      statement.executeUpdate(
          """
          INSERT INTO AUCTIONS (
              item_id, seller_id, starting_price_vnd,
              start_time_utc, end_time_utc, status, session_id
          ) VALUES (
              10, 1, 100, '2030-01-02T00:00:00Z',
              '2030-01-03T00:00:00Z', 'OPEN', %d
          )
          """.formatted(id));
    }

    assertThrows(SQLException.class, () -> dao.deleteSession(id));
  }

  private void insertSessionWithCapacity(
      DatabaseTestSupport support, int maxLots) throws SQLException {
    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          """
          INSERT INTO AUCTION_SESSIONS (
              name, category, start_time_utc, end_time_utc,
              submission_deadline_utc, max_lots, status, created_at_utc
          ) VALUES (
              'Invalid capacity', 'ART', '2030-01-02T00:00:00Z',
              '2030-01-03T00:00:00Z', '2030-01-01T00:00:00Z',
              %d, 'DRAFT', '2026-01-01T00:00:00Z'
          )
          """.formatted(maxLots));
    }
  }
}