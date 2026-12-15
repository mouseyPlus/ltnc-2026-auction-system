package com.auction.model;

import com.auction.enums.ItemType;
import java.time.Instant;

/** Represents an artwork item listed for auction. */
public class Art extends Item {
  /**
   * Creates an artwork item with the specified attributes.
   *
   * @param id item identifier, or {@code null} if not yet persisted
   * @param name display name of the artwork
   * @param ownerId identifier of the user who owns the artwork
   * @param description detailed description of the artwork
   * @param category item category
   * @param createdAtUtc creation timestamp in UTC
   * @param isActive whether the artwork is currently active
   */
  public Art(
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
   * Constructs an artwork with its basic information, location, and image path.
   *
   * @param id the item ID, or null if the item has not been persisted
   * @param name the artwork name
   * @param ownerId the ID of the item's owner
   * @param description the artwork description
   * @param category the item category
   * @param createdAtUtc the creation timestamp in UTC
   * @param isActive whether the item is active
   * @param location the artwork's location
   * @param imagePath the path to the artwork's image
   */
  public Art(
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