package com.auction.model;

import com.auction.enums.ItemType;

import java.time.Instant;

/** Item subtype for vehicles. */
public class Vehicle extends Item {

  /**
   * Reconstructs a vehicle item from its persisted fields.
   *
   * @param id item ID, or null for a new item
   * @param name item name
   * @param ownerId item owner's ID
   * @param description optional item description
   * @param category item category
   * @param createdAtUtc item creation time
   * @param isActive whether the item is active
   */
  public Vehicle(
      Long id,
      String name,
      Long ownerId,
      String description,
      ItemType category,
      Instant createdAtUtc,
      boolean isActive) {
    super(id, name, ownerId, description, category, createdAtUtc, isActive);
  }
}
