package com.auction.ui.service;

import com.auction.ui.model.SellingItem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Stores temporary selling submissions for UI testing.
 */
public final class MockSellingService {

  private static final Map<Long, List<SellingItem>> ITEMS =
      new HashMap<>();

  private static long nextId = 1;

  private MockSellingService() {
  }

  /**
   * Returns the submitted lots of a user.
   *
   * @param userId the user identifier
   * @return the submitted lots
   */
  public static List<SellingItem> getItems(long userId) {
    return List.copyOf(
        ITEMS.getOrDefault(userId, List.of())
    );
  }

  /**
   * Checks whether a user has submitted any lots.
   *
   * @param userId the user identifier
   * @return whether the user has submitted lots
   */
  public static boolean hasItems(long userId) {
    return !getItems(userId).isEmpty();
  }

  /**
   * Creates a temporary selling submission.
   *
   * @param userId the seller identifier
   * @param name the item name
   * @param category the item category
   * @param sessionName the auction session name
   * @param imagePath the cover image path
   * @param startingPrice the starting price
   * @return the submitted item
   */
  public static SellingItem submitItem(
      long userId,
      String name,
      String category,
      String sessionName,
      String imagePath,
      long startingPrice
  ) {
    SellingItem item = new SellingItem(
        nextId++,
        name,
        category,
        sessionName,
        imagePath,
        startingPrice,
        0,
        SellingItem.Status.PENDING
    );

    ITEMS.computeIfAbsent(
        userId,
        key -> new ArrayList<>()
    ).add(item);

    return item;
  }
}