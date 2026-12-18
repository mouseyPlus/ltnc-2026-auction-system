package com.auction.ui.service;

import com.auction.ui.model.CartItem;
import java.util.List;

/**
 * Provides sample winning lots for UI testing.
 */
public final class MockCartService {

  private MockCartService() {
  }

  /**
   * Returns temporary cart items for the current user.
   *
   * @param userId the user identifier
   * @return sample winning lots
   */
  public static List<CartItem> getItems(long userId) {
    if (userId <= 0) {
      return List.of();
    }

    return List.of(
        new CartItem(
            1,
            "Landscape painting",
            "Art",
            "Fine Art & Collectibles",
            "/com/auction/image/auctions/art1.jpg",
            15_000_000L
        ),
        new CartItem(
            8,
            "Classic wristwatch",
            "Jewelry",
            "Luxury Watches",
            "/com/auction/image/auctions/watch1.jpg",
            35_000_000L
        )
    );
  }
}
