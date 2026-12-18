package com.auction.ui.service;

import com.auction.ui.model.Auction;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Stores favorite auctions for each user during the demo. */
public final class MockFavoritesService {

  private static final Map<Long, Map<Integer, Auction>> FAVORITES =
      new HashMap<>();

  private MockFavoritesService() {
  }

  /** Returns the saved auctions of the supplied user. */
  public static List<Auction> getItems(long userId) {
    return List.copyOf(
        FAVORITES.getOrDefault(userId, Map.of()).values());
  }

  /** Checks whether an auction is saved by the user. */
  public static boolean isFavorite(long userId, int auctionId) {
    return FAVORITES.getOrDefault(userId, Map.of())
        .containsKey(auctionId);
  }

  /** Adds or removes an auction and returns its new saved state. */
  public static boolean toggle(long userId, Auction auction) {
    Map<Integer, Auction> items = FAVORITES.computeIfAbsent(
        userId, key -> new LinkedHashMap<>());

    if (items.containsKey(auction.id())) {
      items.remove(auction.id());
      return false;
    }

    items.put(auction.id(), auction);
    return true;
  }

  /** Refreshes saved auction data from the latest auction list. */
  public static void refreshAuctions(List<Auction> auctions) {
    for (Map<Integer, Auction> items : FAVORITES.values()) {
      for (Auction auction : auctions) {
        if (items.containsKey(auction.id())) {
          items.put(auction.id(), auction);
        }
      }
    }
  }
}
