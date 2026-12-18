package com.auction.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.ui.model.AuctionSession;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HomeSessionCatalogTest {

  private static final Instant NOV_START = Instant.parse("2026-11-17T00:00:00Z");
  private static final Instant NOV_END = Instant.parse("2026-12-01T00:00:00Z");
  private static final Instant DEC_DEADLINE = Instant.parse("2026-11-01T00:00:00Z");
  private static final Instant JAN_START = Instant.parse("2027-01-10T00:00:00Z");
  private static final Instant JAN_END = Instant.parse("2027-01-20T00:00:00Z");

  @Test
  void oneSessionProducesExactlyOneVisibleEntryRegardlessOfLotCount() {
    AuctionSession twoLots = session(
        1L, "AF-001 Art Session", "ART", "Hanoi", "9:00 AM - 5:00 PM",
        NOV_START, NOV_END, DEC_DEADLINE, 15, 2, "OPEN");
    AuctionSession fiveLots = session(
        2L, "AF-002 Jewelry Session", "JEWELRY", null, null,
        NOV_START, NOV_END, DEC_DEADLINE, 15, 5, "OPEN");
    AuctionSession zeroLots = session(
        3L, "AF-003 Vehicle Session", "VEHICLE", "Da Nang", null,
        NOV_START, NOV_END, DEC_DEADLINE, 15, 0, "CLOSED");

    List<AuctionSession> visible = HomeSessionCatalog.visibleSessions(
        List.of(twoLots, fiveLots, zeroLots));

    assertEquals(3, visible.size());
    assertEquals(List.of(1L, 2L, 3L), visible.stream().map(AuctionSession::id).toList());
  }

  @Test
  void duplicateSessionRowsCollapseToSingleEntry() {
    AuctionSession session = session(
        7L, "Single Session", "ART", "Hanoi", null,
        NOV_START, NOV_END, DEC_DEADLINE, 15, 2, "OPEN");

    List<AuctionSession> visible = HomeSessionCatalog.visibleSessions(
        List.of(session, session));

    assertEquals(1, visible.size());
    assertEquals(7L, visible.getFirst().id());
  }

  @Test
  void draftSessionsArePrivateButExpiredSubmissionDeadlinesStayVisible() {
    Instant pastDeadline = Instant.parse("2020-01-01T00:00:00Z");
    AuctionSession expiredSubmission = session(
        1L, "Expired Submission Window", "ART", "Hanoi", null,
        NOV_START, NOV_END, pastDeadline, 15, 0, "OPEN");
    AuctionSession draft = session(
        2L, "Draft Preview", "VEHICLE", "Da Nang", null,
        NOV_START, NOV_END, pastDeadline, 15, 0, "DRAFT");
    AuctionSession closed = session(
        3L, "Closed Session", "JEWELRY", null, null,
        NOV_START, NOV_END, pastDeadline, 15, 4, "CLOSED");

    List<AuctionSession> visible = HomeSessionCatalog.visibleSessions(
        List.of(expiredSubmission, draft, closed));

    assertEquals(List.of(1L, 3L), visible.stream().map(AuctionSession::id).toList());
    assertTrue(expiredSubmission.isPubliclyVisible());
    assertFalse(draft.isPubliclyVisible());
    assertFalse(HomeSessionCatalog.filterSessions(
        visible,
        YearMonth.of(2026, 11),
        Set.of("OPEN"),
        Set.of(),
        Set.of(),
        ZoneOffset.UTC).isEmpty());
  }

  @Test
  void filtersUseSessionScheduleCategoryLocationAndLifecycleStatus() {
    AuctionSession art = session(
        1L, "November Art", "ART", "Hanoi", "9:00 AM - 5:00 PM",
        NOV_START, NOV_END, DEC_DEADLINE, 15, 2, "OPEN");
    AuctionSession jewelryNoLocation = session(
        2L, "January Jewelry", "JEWELRY", null, null,
        JAN_START, JAN_END, DEC_DEADLINE, 15, 3, "COMPLETED");
    AuctionSession vehicle = session(
        3L, "Late November Vehicles", "VEHICLE", "Da Nang", null,
        Instant.parse("2026-11-25T00:00:00Z"),
        Instant.parse("2026-11-30T00:00:00Z"),
        DEC_DEADLINE, 15, 1, "OPEN");
    List<AuctionSession> sessions = List.of(art, jewelryNoLocation, vehicle);

    List<Long> novemberIds = HomeSessionCatalog.filterSessions(
        sessions,
        YearMonth.of(2026, 11),
        Set.of(),
        Set.of(),
        Set.of(),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();
    assertEquals(List.of(1L, 3L), novemberIds);

    List<Long> januaryIds = HomeSessionCatalog.filterSessions(
        sessions,
        YearMonth.of(2027, 1),
        Set.of(),
        Set.of(),
        Set.of(),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();
    assertEquals(List.of(2L), januaryIds);

    List<Long> openIds = HomeSessionCatalog.filterSessions(
        sessions,
        null,
        Set.of("OPEN"),
        Set.of(),
        Set.of(),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();
    assertEquals(List.of(1L, 3L), openIds);

    List<Long> completedIds = HomeSessionCatalog.filterSessions(
        sessions,
        null,
        Set.of("COMPLETED"),
        Set.of(),
        Set.of(),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();
    assertEquals(List.of(2L), completedIds);

    List<Long> hanoiIds = HomeSessionCatalog.filterSessions(
        sessions,
        null,
        Set.of(),
        Set.of("Hanoi"),
        Set.of(),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();
    assertEquals(List.of(1L), hanoiIds);

    List<Long> daNangIds = HomeSessionCatalog.filterSessions(
        sessions,
        null,
        Set.of(),
        Set.of("da nang"),
        Set.of(),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();
    assertEquals(List.of(3L), daNangIds);

    List<Long> artIds = HomeSessionCatalog.filterSessions(
        sessions,
        null,
        Set.of(),
        Set.of(),
        Set.of("Art"),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();
    assertEquals(List.of(1L), artIds);

    List<Long> vehicleIds = HomeSessionCatalog.filterSessions(
        sessions,
        null,
        Set.of(),
        Set.of(),
        Set.of("Vehicles"),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();
    assertEquals(List.of(3L), vehicleIds);
  }

  @Test
  void sessionsWithoutLocationNeverMatchLocationFilter() {
    AuctionSession missingLocation = session(
        1L, "No Location Session", "ART", null, null,
        NOV_START, NOV_END, DEC_DEADLINE, 15, 2, "OPEN");

    List<AuctionSession> filtered = HomeSessionCatalog.filterSessions(
        List.of(missingLocation),
        YearMonth.of(2026, 11),
        Set.of(),
        Set.of("Hanoi", "Ho Chi Minh City"),
        Set.of(),
        ZoneOffset.UTC);

    assertTrue(filtered.isEmpty());
  }

  @Test
  void sessionsWithoutLocationRemainVisibleWhenNoLocationFilterIsSelected() {
    AuctionSession missingLocation = session(
        1L, "No Location Session", "ART", null, null,
        NOV_START, NOV_END, DEC_DEADLINE, 15, 2, "OPEN");
    AuctionSession blankLocation = session(
        2L, "Blank Location Session", "ART", "   ", null,
        NOV_START, NOV_END, DEC_DEADLINE, 15, 1, "OPEN");

    List<Long> filteredIds = HomeSessionCatalog.filterSessions(
        List.of(missingLocation, blankLocation),
        YearMonth.of(2026, 11),
        Set.of(),
        Set.of(),
        Set.of(),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();

    assertEquals(List.of(1L, 2L), filteredIds);
  }

  @Test
  void locationFilterMatchesNormalizedWhitespaceAndCase() {
    AuctionSession session = session(
        1L, "Whitespace Location", "ART", "Ho   Chi\tMinh City", null,
        NOV_START, NOV_END, DEC_DEADLINE, 15, 2, "OPEN");

    List<Long> filteredIds = HomeSessionCatalog.filterSessions(
        List.of(session),
        null,
        Set.of(),
        Set.of("  ho chi minh city "),
        Set.of(),
        ZoneOffset.UTC).stream().map(AuctionSession::id).toList();

    assertEquals(List.of(1L), filteredIds);
  }

  @Test
  void locationOptionsDeriveFromSessionLocationsWithNormalizedDeduplication() {
    List<AuctionSession> sessions = List.of(
        session(1L, "Hanoi Upper", "ART", "  Hanoi ", null,
            NOV_START, NOV_END, DEC_DEADLINE, 15, 1, "OPEN"),
        session(2L, "Hanoi Duplicate", "ART", "hanoi", null,
            NOV_START, NOV_END, DEC_DEADLINE, 15, 1, "OPEN"),
        session(3L, "Saigon Spaced", "ART", "Ho   Chi\tMinh City", null,
            NOV_START, NOV_END, DEC_DEADLINE, 15, 1, "OPEN"),
        session(4L, "Saigon Duplicate", "ART", "  ho chi minh city ", null,
            NOV_START, NOV_END, DEC_DEADLINE, 15, 1, "OPEN"),
        session(5L, "Da Nang", "ART", "Da Nang", null,
            NOV_START, NOV_END, DEC_DEADLINE, 15, 1, "OPEN"),
        session(6L, "Missing Location", "ART", null, null,
            NOV_START, NOV_END, DEC_DEADLINE, 15, 1, "OPEN"),
        session(7L, "Blank Location", "ART", "   ", null,
            NOV_START, NOV_END, DEC_DEADLINE, 15, 1, "OPEN")
    );

    assertEquals(
        List.of("Da Nang", "Hanoi", "Ho Chi Minh City"),
        HomeSessionCatalog.locationOptions(sessions));
  }

  @Test
  void publicVisibilityPolicyIsExplicitForEverySessionStatus() {
    Instant futureStart = Instant.parse("2030-01-01T00:00:00Z");
    Instant futureEnd = Instant.parse("2030-01-10T00:00:00Z");
    Instant futureDeadline = Instant.parse("2029-12-01T00:00:00Z");

    AuctionSession draft = session(
        1L, "Draft", "ART", "Hanoi", null,
        futureStart, futureEnd, futureDeadline, 15, 0, "DRAFT");
    AuctionSession open = session(
        2L, "Open", "ART", "Hanoi", null,
        futureStart, futureEnd, futureDeadline, 15, 0, "OPEN");
    AuctionSession closed = session(
        3L, "Closed", "ART", "Hanoi", null,
        futureStart, futureEnd, futureDeadline, 15, 0, "CLOSED");
    AuctionSession completed = session(
        4L, "Completed", "ART", "Hanoi", null,
        futureStart, futureEnd, futureDeadline, 15, 0, "COMPLETED");
    AuctionSession canceled = session(
        5L, "Canceled", "ART", "Hanoi", null,
        futureStart, futureEnd, futureDeadline, 15, 0, "CANCELED");
    AuctionSession lowercaseCanceled = session(
        6L, "Canceled Lowercase", "ART", "Hanoi", null,
        futureStart, futureEnd, futureDeadline, 15, 0, " canceled ");
    AuctionSession missingStatus = session(
        7L, "Missing Status", "ART", "Hanoi", null,
        futureStart, futureEnd, futureDeadline, 15, 0, null);
    AuctionSession blankStatus = session(
        8L, "Blank Status", "ART", "Hanoi", null,
        futureStart, futureEnd, futureDeadline, 15, 0, "   ");
    AuctionSession unknownStatus = session(
        9L, "Unknown Status", "ART", "Hanoi", null,
        futureStart, futureEnd, futureDeadline, 15, 0, "ARCHIVED");

    assertFalse(draft.isPubliclyVisible());
    assertTrue(open.isPubliclyVisible());
    assertTrue(closed.isPubliclyVisible());
    assertTrue(completed.isPubliclyVisible());
    assertTrue(canceled.isPubliclyVisible());
    assertTrue(lowercaseCanceled.isPubliclyVisible());
    assertFalse(missingStatus.isPubliclyVisible());
    assertFalse(blankStatus.isPubliclyVisible());
    assertFalse(unknownStatus.isPubliclyVisible());

    assertTrue(open.isSubmissionOpen());
    assertFalse(canceled.isSubmissionOpen());
    assertFalse(closed.isSubmissionOpen());

    List<Long> visibleIds = HomeSessionCatalog.visibleSessions(List.of(
        draft, open, closed, completed, canceled, missingStatus,
        blankStatus, unknownStatus)).stream().map(AuctionSession::id).toList();
    assertEquals(List.of(2L, 3L, 4L, 5L), visibleIds);
  }

  @Test
  void monthBoundariesFollowSessionStartAndEndInstants() {
    AuctionSession startsFirstOfDecember = session(
        1L, "December Start", "ART", "Hanoi", null,
        Instant.parse("2026-12-01T00:00:00Z"),
        Instant.parse("2026-12-05T00:00:00Z"),
        DEC_DEADLINE, 15, 1, "OPEN");
    AuctionSession endsFirstOfDecember = session(
        2L, "November End", "ART", "Hanoi", null,
        Instant.parse("2026-11-20T00:00:00Z"),
        Instant.parse("2026-12-01T00:00:00Z"),
        DEC_DEADLINE, 15, 1, "OPEN");

    List<AuctionSession> november = HomeSessionCatalog.filterSessions(
        List.of(startsFirstOfDecember, endsFirstOfDecember),
        YearMonth.of(2026, 11),
        Set.of(),
        Set.of(),
        Set.of(),
        ZoneOffset.UTC);

    assertEquals(List.of(2L), november.stream().map(AuctionSession::id).toList());
  }

  private static AuctionSession session(
      long id,
      String name,
      String category,
      String location,
      String viewingTime,
      Instant start,
      Instant end,
      Instant deadline,
      int maxLots,
      int currentLots,
      String status) {
    return new AuctionSession(
        id,
        name,
        "Description",
        location,
        viewingTime,
        category,
        start,
        end,
        deadline,
        maxLots,
        currentLots,
        status);
  }
}
