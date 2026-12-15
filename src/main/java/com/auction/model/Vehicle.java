package com.auction.model;

import com.auction.enums.ItemType;
import java.time.Instant;

/**
 * Represents a vehicle listed in the auction system.
 *
 * <p>Inherits common item properties and behavior from the Item class.</p>
 */
public class Vehicle extends Item {

  /**
   * Constructs a vehicle with the specified basic information.
   *
   * @param id the item ID, or null if the item has not been persisted
   * @param name the vehicle name
   * @param ownerId the ID of the item's owner
   * @param description the vehicle description
   * @param category the item category
   * @param createdAtUtc the creation timestamp in UTC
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

  /**
   * Constructs a vehicle with its basic information, location,
   * and image path.
   *
   * @param id the item ID, or null if the item has not been persisted
   * @param name the vehicle name
   * @param ownerId the ID of the item's owner
   * @param description the vehicle description
   * @param category the item category
   * @param createdAtUtc the creation timestamp in UTC
   * @param isActive whether the item is active
   * @param location the vehicle's location
   * @param imagePath the path to the vehicle's image
   */
  public Vehicle(
      Long id,
      String name,
      Long ownerId,
      String description,
      ItemType category,
      Instant createdAtUtc,
      boolean isActive,
      String location,
      String imagePath) {
    super(id, name, ownerId, description, category, createdAtUtc, isActive, location, imagePath);
  }
}
