package com.auction.ui.service;

import com.auction.ui.model.AuctionSession;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * Provides mock auction sessions for UI development.
 */
public class MockAuctionSessionService implements AuctionSessionService {

  private static final ZoneId ZONE = ZoneId.systemDefault();

  @Override
  public List<AuctionSession> listSessions() {
    LocalDate today = LocalDate.now();

    return List.of(
        createSession(
            1, "Modern & Contemporary Art", "ART",
            today.plusDays(4), 10, 15, 15),
        createSession(
            2, "Fine Art & Collectibles", "ART",
            today.plusDays(4), 14, 15, 11),
        createSession(
            3, "Exceptional Works of Art", "ART",
            today.plusDays(5), 15, 15, 8),
        createSession(
            4, "Magnificent Jewels", "JEWELRY",
            today.plusDays(5), 10, 15, 15),
        createSession(
            5, "Luxury Watches & Jewelry", "JEWELRY",
            today.plusDays(5), 14, 15, 9),
        createSession(
            6, "Fine Jewelry Collection", "JEWELRY",
            today.plusDays(7), 15, 10, 0),
        createSession(
            7, "Classic & Collector Cars", "VEHICLE",
            today.plusDays(6), 10, 15, 15),
        createSession(
            8, "Luxury Motor Cars", "VEHICLE",
            today.plusDays(6), 14, 15, 12),
        createSession(
            9, "Exceptional Motorcycles", "VEHICLE",
            today.plusDays(8), 15, 10, 4));
  }

  private AuctionSession createSession(
      long id,
      String name,
      String category,
      LocalDate date,
      int startHour,
      int maxLots,
      int currentLots) {

    return new AuctionSession(
        id,
        name,
        "Mock auction session for UI testing.",
        category,
        date.atTime(startHour, 0).atZone(ZONE).toInstant(),
        date.atTime(startHour + 2, 0).atZone(ZONE).toInstant(),
        date.minusDays(1).atTime(18, 0).atZone(ZONE).toInstant(),
        maxLots,
        currentLots,
        "OPEN");
  }
}

