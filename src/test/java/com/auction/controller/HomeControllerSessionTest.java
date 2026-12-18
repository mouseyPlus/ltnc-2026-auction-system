package com.auction.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseInitializer;
import com.auction.database.FavoriteDAO;
import com.auction.database.ItemDAO;
import com.auction.database.SessionDAO;
import com.auction.enums.AuctionStatus;
import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Auction;
import com.auction.model.Item;
import com.auction.network.AuctionClient;
import com.auction.network.AuctionServer;
import com.auction.network.AuctionServiceGateway;
import com.auction.network.AuctionServiceGatewayImpl;
import com.auction.service.AuctionServiceImplement;
import com.auction.ui.model.AuctionSession;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end test proving Home loads sessions through {@code LIST_AUCTION_SESSIONS},
 * renders one entry per session regardless of lot count, and maps session-level fields.
 */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class HomeControllerSessionTest {

  private static final Instant CREATED = Instant.parse("2026-01-01T00:00:00Z");
  private static final Instant ART_START = Instant.parse("2030-11-01T00:00:00Z");
  private static final Instant ART_END = Instant.parse("2030-11-10T00:00:00Z");
  private static final Instant ART_DEADLINE = Instant.parse("2030-10-01T00:00:00Z");
  private static final Instant JEWELRY_START = Instant.parse("2030-12-01T00:00:00Z");
  private static final Instant JEWELRY_END = Instant.parse("2030-12-05T00:00:00Z");
  private static final Instant JEWELRY_DEADLINE = Instant.parse("2030-11-15T00:00:00Z");
  private static final Instant PAST_DEADLINE = Instant.parse("2020-01-01T00:00:00Z");

  @Test
  void homeLoadsOneSessionEntryPerSessionThroughListAuctionSessions(
      @TempDir Path temporaryDirectory) throws Exception {
    Path databaseFile = temporaryDirectory.resolve("home-sessions.db").toAbsolutePath();
    String jdbcUrl = "jdbc:sqlite:" + databaseFile.toString().replace('\\', '/');
    ConnectionProvider provider = () -> openConnection(jdbcUrl);

    try (Connection connection = provider.getConnection()) {
      DatabaseInitializer.initialize(connection);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA journal_mode = WAL");
      }
    }

    seedSeller(provider);

    SessionDAO sessionDao = new SessionDAO(provider);
    ItemDAO itemDao = new ItemDAO(provider);
    AuctionDAO auctionDao = new AuctionDAO(provider);
    BidDAO bidDao = new BidDAO(provider);
    FavoriteDAO favoriteDao = new FavoriteDAO(provider);
    AuctionServiceImplement auctionService = new AuctionServiceImplement(
        auctionDao, bidDao, itemDao, sessionDao, favoriteDao);

    long artSessionId = sessionDao.createSession(new SessionDAO.AuctionSession(
        null,
        "Winter Fine Art Sale",
        "Curated paintings and sculptures",
        "Hanoi",
        "9:00 AM - 5:00 PM",
        "ART",
        ART_START,
        ART_END,
        ART_DEADLINE,
        15,
        "OPEN",
        CREATED));
    long jewelrySessionId = sessionDao.createSession(new SessionDAO.AuctionSession(
        null,
        "Heritage Jewelry Evening",
        "Certified fine jewelry",
        null,
        null,
        "JEWELRY",
        JEWELRY_START,
        JEWELRY_END,
        PAST_DEADLINE,
        10,
        "OPEN",
        CREATED));
    long draftSessionId = sessionDao.createSession(new SessionDAO.AuctionSession(
        null,
        "Draft Vehicle Preview",
        "Private preview",
        "Da Nang",
        null,
        "VEHICLE",
        Instant.parse("2030-12-10T00:00:00Z"),
        Instant.parse("2030-12-15T00:00:00Z"),
        Instant.parse("2030-12-01T00:00:00Z"),
        15,
        "DRAFT",
        CREATED));

    Item firstItem = ItemFactory.createItem(
        null, "Lotus Painting", 1L, "First art lot", ItemType.ART,
        CREATED, true, "Hue", null);
    itemDao.createItem(firstItem);
    Item secondItem = ItemFactory.createItem(
        null, "Bronze Statue", 1L, "Second art lot", ItemType.ART,
        CREATED, true, "Hue", null);
    itemDao.createItem(secondItem);

    auctionService.createAuction(new Auction(
        null, firstItem.getId(), 1L, 5_000_000L,
        ART_START, ART_END, AuctionStatus.OPEN, artSessionId));
    auctionService.createAuction(new Auction(
        null, secondItem.getId(), 1L, 7_500_000L,
        ART_START, ART_END, AuctionStatus.OPEN, artSessionId));

    AuctionServiceGateway delegate = new AuctionServiceGatewayImpl(
        auctionService, null, null);
    List<String> invokedMethods = new CopyOnWriteArrayList<>();
    AuctionServiceGateway spyingGateway = (AuctionServiceGateway) Proxy.newProxyInstance(
        AuctionServiceGateway.class.getClassLoader(),
        new Class<?>[] {AuctionServiceGateway.class},
        (proxy, method, arguments) -> {
          if (method.getDeclaringClass() == Object.class) {
            return switch (method.getName()) {
              case "toString" -> "SpyAuctionServiceGateway";
              case "hashCode" -> System.identityHashCode(proxy);
              case "equals" -> proxy == arguments[0];
              default -> null;
            };
          }
          invokedMethods.add(method.getName());
          try {
            return method.invoke(delegate, arguments);
          } catch (InvocationTargetException failure) {
            throw failure.getCause();
          }
        });

    AuctionServer server = new AuctionServer(0, spyingGateway);
    AuctionClient client = new AuctionClient();
    try {
      server.start();
      client.connect("127.0.0.1", server.getLocalPort(), message -> {});

      List<AuctionSession> sessions = HomeController.fetchSessions(client);

      assertTrue(invokedMethods.contains("listAuctionSessions"));
      assertFalse(invokedMethods.contains("listAuctions"));
      assertEquals(3, sessions.size(),
          "Two auctions in one session plus two other sessions yield three session rows");

      List<AuctionSession> visible = HomeSessionCatalog.visibleSessions(sessions);
      assertEquals(List.of(artSessionId, jewelrySessionId),
          visible.stream().map(AuctionSession::id).toList());
      assertFalse(visible.stream().anyMatch(session -> session.id() == draftSessionId));
      assertEquals(List.of("Hanoi"), HomeSessionCatalog.locationOptions(visible));

      AuctionSession artSession = sessions.stream()
          .filter(session -> session.id() == artSessionId)
          .findFirst()
          .orElseThrow();
      assertEquals("Winter Fine Art Sale", artSession.name());
      assertFalse("Lotus Painting".equals(artSession.name()));
      assertFalse("Bronze Statue".equals(artSession.name()));
      assertEquals("Curated paintings and sculptures", artSession.description());
      assertEquals("Hanoi", artSession.location());
      assertFalse("Hue".equals(artSession.location()));
      assertEquals("9:00 AM - 5:00 PM", artSession.viewingTime());
      assertEquals("ART", artSession.category());
      assertEquals(ART_START, artSession.startTimeUtc());
      assertEquals(ART_END, artSession.endTimeUtc());
      assertEquals(15, artSession.maxLots());
      assertEquals(2, artSession.currentLots());
      assertEquals("OPEN", artSession.status());

      AuctionSession jewelrySession = sessions.stream()
          .filter(session -> session.id() == jewelrySessionId)
          .findFirst()
          .orElseThrow();
      assertEquals("Heritage Jewelry Evening", jewelrySession.name());
      assertEquals(10, jewelrySession.maxLots());
      assertEquals(0, jewelrySession.currentLots());
      assertNull(jewelrySession.location());
      assertNull(jewelrySession.viewingTime());
      assertTrue(jewelrySession.isPubliclyVisible());
      assertFalse(jewelrySession.isSubmissionOpen());

      AuctionSession draftSession = sessions.stream()
          .filter(session -> session.id() == draftSessionId)
          .findFirst()
          .orElseThrow();
      assertFalse(draftSession.isPubliclyVisible());

      assertEquals(List.of(artSessionId),
          HomeSessionCatalog.filterSessions(
              visible,
              YearMonth.of(2030, 11),
              Set.of("OPEN"),
              Set.of("Hanoi"),
              Set.of("Art"),
              ZoneOffset.UTC)
              .stream()
              .map(AuctionSession::id)
              .toList());
    } finally {
      client.close();
      server.stop();
    }
  }

  private static void seedSeller(ConnectionProvider provider) throws SQLException {
    try (Connection connection = provider.getConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          "INSERT INTO USERS (user_id, username, email, phone, password_hash, "
              + "display_name, created_at_utc) VALUES (1, 'seller1', "
              + "'seller1@example.com', '0900000001', 'hash', 'Seller One', "
              + "'2026-01-01T00:00:00Z')");
    }
  }

  private static Connection openConnection(String jdbcUrl) throws SQLException {
    Connection connection = DriverManager.getConnection(jdbcUrl);
    try (Statement statement = connection.createStatement()) {
      statement.execute("PRAGMA foreign_keys = ON");
    }
    return connection;
  }
}
