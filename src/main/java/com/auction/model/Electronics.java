package com.auction.model;

import java.time.Instant;

/** Item subtype for electronics. */
public class Electronics extends Item {

  /**
   * Reconstructs an electronics item from its persisted fields.
   *
   * @param id item ID, or null for a new item
   * @param name item name
   * @param ownerId item owner's ID
   * @param description optional item description
   * @param category item category
   * @param createdAtUtc item creation time
   * @param isActive whether the item is active
   */
  public Electronics(
      Long id,
      String name,
      Long ownerId,
      String description,
      String category,
      Instant createdAtUtc,
      boolean isActive) {
    super(id, name, ownerId, description, category, createdAtUtc, isActive);
  }
}
