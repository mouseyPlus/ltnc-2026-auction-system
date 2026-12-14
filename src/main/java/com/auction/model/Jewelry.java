package com.auction.model;

import com.auction.enums.ItemType;
import java.time.Instant;

/** Represents a jewelry item listed for auction. */
public class Jewelry extends Item {
  /**
   * Creates a jewelry item with the specified attributes.
   *
   * @param id item identifier, or {@code null} if not yet persisted
   * @param name display name of the jewelry item
   * @param ownerId identifier of the user who owns the item
   * @param description detailed description of the jewelry item
   * @param category item category
   * @param createdAtUtc creation timestamp in UTC
   * @param isActive whether the item is currently active
   */
  public Jewelry(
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