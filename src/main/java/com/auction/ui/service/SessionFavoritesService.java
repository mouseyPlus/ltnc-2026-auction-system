package com.auction.ui.service;

import com.auction.ui.model.AuctionSession;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Stores favorite auction sessions for each user. */
public final class SessionFavoritesService {

  private static final Map<Long, Map<Long, AuctionSession>> FAVORITES =
      new HashMap<>();

  private SessionFavoritesService() {}

  /** Returns the saved sessions of a user. */
  public static List<AuctionSession> getItems(long userId) {
    return List.copyOf(
        FAVORITES.getOrDefault(userId, Map.of()).values());
  }

  /** Checks whether a session is saved. */
  public static boolean isFavorite(long userId, long sessionId) {
    return FAVORITES.getOrDefault(userId, Map.of())
        .containsKey(sessionId);
  }

  /** Adds or removes a favorite session. */
  public static boolean toggle(
      long userId, AuctionSession session) {

    Map<Long, AuctionSession> items =
        FAVORITES.computeIfAbsent(
            userId, key -> new LinkedHashMap<>());

    if (items.containsKey(session.id())) {
      items.remove(session.id());
      return false;
    }

    items.put(session.id(), session);
    return true;
  }

  /** Refreshes saved sessions using current server data. */
  public static void refreshSessions(
      List<AuctionSession> sessions) {

    for (Map<Long, AuctionSession> items : FAVORITES.values()) {
      for (AuctionSession session : sessions) {
        if (items.containsKey(session.id())) {
          items.put(session.id(), session);
        }
      }
    }
  }
}