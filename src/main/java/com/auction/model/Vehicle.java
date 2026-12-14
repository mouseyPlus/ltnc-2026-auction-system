package com.auction.model;

import com.auction.enums.ItemType;
import java.time.Instant;

/** Represents a vehicle item listed for auction. */
public class Vehicle extends Item {
  /**
   * Creates a vehicle item with the specified attributes.
   *
   * @param id item identifier, or {@code null} if not yet persisted
   * @param name display name of the vehicle
   * @param ownerId identifier of the user who owns the vehicle
   * @param description detailed description of the vehicle
   * @param category item category
   * @param createdAtUtc creation timestamp in UTC
   * @param isActive whether the vehicle is currently active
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