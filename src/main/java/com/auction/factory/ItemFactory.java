package com.auction.factory;

import com.auction.model.Art;
import com.auction.model.Electronics;
import com.auction.model.Item;
import com.auction.model.Vehicle;
import java.time.Instant;

/** Creates the concrete item subtype for a category. */
public class ItemFactory {

  /**
   * Creates an item subtype using its persisted fields.
   *
   * @param id item ID, or null for a new item
   * @param name item name
   * @param ownerId item owner's ID
   * @param description optional item description
   * @param category item category
   * @param createdAtUtc item creation time
   * @param isActive whether the item is active
   * @return the subtype corresponding to the category
   */
  public static Item createItem(
      Long id,
      String name,
      Long ownerId,
      String description,
      String category,
      Instant createdAtUtc,
      boolean isActive) {
    switch (category.toLowerCase()) {
      case "electronics":
        return new Electronics(id, name, ownerId, description, category, createdAtUtc, isActive);
      case "art":
        return new Art(id, name, ownerId, description, category, createdAtUtc, isActive);
      case "vehicle":
        return new Vehicle(id, name, ownerId, description, category, createdAtUtc, isActive);
      default:
        throw new IllegalArgumentException(
            "Invalid item type");
    }
  }
}
