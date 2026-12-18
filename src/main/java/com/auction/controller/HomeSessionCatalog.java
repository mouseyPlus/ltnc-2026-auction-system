package com.auction.controller;

import com.auction.ui.model.AuctionSession;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure session selection and filtering helpers for the Home screen.
 */
final class HomeSessionCatalog {

  private HomeSessionCatalog() {
  }

  /**
   * Filters out private sessions and keeps exactly one entry per session ID.
   *
   * @param sessions sessions returned by the server
   * @return publicly visible sessions with duplicate IDs removed
   */
  static List<AuctionSession> visibleSessions(List<AuctionSession> sessions) {
    if (sessions == null || sessions.isEmpty()) {
      return List.of();
    }

    Map<Long, AuctionSession> sessionsById = new LinkedHashMap<>();

    for (AuctionSession session : sessions) {
      if (session == null || !session.isPubliclyVisible()) {
        continue;
      }
      sessionsById.putIfAbsent(session.id(), session);
    }

    return List.copyOf(sessionsById.values());
  }

  /**
   * Derives the location filter options from session-level locations.
   *
   * <p>Null and blank values are ignored. Surrounding and repeated internal
   * whitespace is collapsed, and options differing only by capitalization or
   * whitespace are merged using the first-seen spelling. Options are sorted
   * case-insensitively.</p>
   *
   * @param sessions sessions whose locations provide the filter options
   * @return distinct, normalized location options
   */
  static List<String> locationOptions(List<AuctionSession> sessions) {
    if (sessions == null || sessions.isEmpty()) {
      return List.of();
    }

    Map<String, String> optionsByKey = new LinkedHashMap<>();

    for (AuctionSession session : sessions) {
      if (session == null) {
        continue;
      }
      String display = collapseWhitespace(session.location());
      if (display.isEmpty()) {
        continue;
      }
      optionsByKey.putIfAbsent(normalizeLocation(display), display);
    }

    List<String> options = new ArrayList<>(optionsByKey.values());
    options.sort(Comparator.comparing(option -> option.toLowerCase(Locale.ENGLISH)));
    return List.copyOf(options);
  }

  static String normalizeLocation(String location) {
    return collapseWhitespace(location).toLowerCase(Locale.ENGLISH);
  }

  private static String collapseWhitespace(String value) {
    if (value == null) {
      return "";
    }
    return value.trim().replaceAll("\\s+", " ");
  }

  /**
   * Filters sessions by month, lifecycle status, location, and category.
   *
   * @param sessions sessions to filter
   * @param month selected month used to match the session schedule
   * @param statuses selected session lifecycle statuses
   * @param locations selected session-level locations
   * @param categories selected session categories
   * @param zone time zone used to translate the selected month to instants
   * @return sessions matching every active filter
   */
  static List<AuctionSession> filterSessions(
      List<AuctionSession> sessions,
      YearMonth month,
      Set<String> statuses,
      Set<String> locations,
      Set<String> categories,
      ZoneId zone) {
    if (sessions == null || sessions.isEmpty()) {
      return List.of();
    }

    ZoneId effectiveZone = (zone == null) ? ZoneId.systemDefault() : zone;
    Instant monthStart = null;
    Instant monthEnd = null;
    if (month != null) {
      monthStart = month.atDay(1).atStartOfDay(effectiveZone).toInstant();
      monthEnd = month.plusMonths(1).atDay(1).atStartOfDay(effectiveZone).toInstant();
    }

    List<AuctionSession> result = new ArrayList<>();

    for (AuctionSession session : sessions) {
      if (session == null) {
        continue;
      }
      if (month != null && !overlapsMonth(session, monthStart, monthEnd)) {
        continue;
      }
      if (!matchesStatus(session, statuses)) {
        continue;
      }
      if (!matchesLocation(session, locations)) {
        continue;
      }
      if (!matchesCategory(session, categories)) {
        continue;
      }
      result.add(session);
    }

    return List.copyOf(result);
  }

  private static boolean overlapsMonth(
      AuctionSession session, Instant monthStart, Instant monthEnd) {
    Instant start = session.startTimeUtc();
    Instant end = session.endTimeUtc();
    if (start == null || end == null) {
      return false;
    }
    return start.isBefore(monthEnd) && end.isAfter(monthStart);
  }

  private static boolean matchesStatus(
      AuctionSession session, Set<String> statuses) {
    if (statuses == null || statuses.isEmpty()) {
      return true;
    }
    String status = session.status();
    if (status == null || status.isBlank()) {
      return false;
    }
    String normalized = status.trim().toUpperCase(Locale.ENGLISH);
    for (String selected : statuses) {
      if (selected != null
          && normalized.equals(selected.trim().toUpperCase(Locale.ENGLISH))) {
        return true;
      }
    }
    return false;
  }

  private static boolean matchesLocation(
      AuctionSession session, Set<String> locations) {
    if (locations == null || locations.isEmpty()) {
      return true;
    }
    String location = session.location();
    if (location == null || location.isBlank()) {
      return false;
    }
    String normalized = normalizeLocation(location);
    for (String selected : locations) {
      if (selected != null
          && normalized.equals(normalizeLocation(selected))) {
        return true;
      }
    }
    return false;
  }

  private static boolean matchesCategory(
      AuctionSession session, Set<String> categories) {
    if (categories == null || categories.isEmpty()) {
      return true;
    }
    String category = session.category();
    if (category == null || category.isBlank()) {
      return false;
    }
    String normalizedCategory = normalizeCategory(category);
    for (String selected : categories) {
      if (selected != null
          && normalizedCategory.equals(normalizeCategory(selected))) {
        return true;
      }
    }
    return false;
  }

  private static String normalizeCategory(String category) {
    return switch (category.trim().toUpperCase(Locale.ENGLISH)) {
      case "ART" -> "art";
      case "JEWELRY" -> "jewelry";
      case "VEHICLE" -> "vehicles";
      default -> category.trim().toLowerCase(Locale.ENGLISH);
    };
  }
}
