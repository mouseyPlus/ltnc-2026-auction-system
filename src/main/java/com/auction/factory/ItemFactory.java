package com.auction.factory;

import com.auction.enums.ItemType;
import com.auction.model.Art;
import com.auction.model.Item;
import com.auction.model.Jewelry;
import com.auction.model.Vehicle;
import java.time.Instant;
import java.util.Objects;

/** Factory for creating concrete {@link Item} instances by category. */
public class ItemFactory {
  /**
   * Creates a concrete {@link Item} instance with full attribute values.
   *
   * @param id item identifier, or {@code null} if not yet persisted
   * @param name display name of the item
   * @param ownerId identifier of the user who owns the item
   * @param description detailed description of the item
   * @param category non-null category determining the concrete item subclass
   * @param createdAtUtc creation timestamp in UTC
   * @param isActive whether the item is currently active
   * @return concrete {@link Item} instance matching the given category
   */
  public static Item createItem(
      Long id,
      String name,
      Long ownerId,
      String description,
      ItemType category,
      Instant createdAtUtc,
      boolean isActive) {
    return createItem(
        id, name, ownerId, description, category, createdAtUtc, isActive, null, null);
  }

  public static Item createItem(
      Long id,
      String name,
      Long ownerId,
      String description,
      ItemType category,
      Instant createdAtUtc,
      boolean isActive,
      String location,
      String imagePath) {
    // Kiểm tra category null tường minh trước khi switch
    Objects.requireNonNull(category, "Item category must be non-null");
    switch (category) {
      case JEWELRY:
        return new Jewelry(
            id, name, ownerId, description, category, createdAtUtc, isActive,
            location, imagePath);
      case ART:
        return new Art(
            id, name, ownerId, description, category, createdAtUtc, isActive,
            location, imagePath);
      case VEHICLE:
        return new Vehicle(
            id, name, ownerId, description, category, createdAtUtc, isActive,
            location, imagePath);
      default:
        throw new IllegalArgumentException("Invalid item type");
    }
  }

  /**
   * Creates a new active {@link Item} with the current UTC timestamp and no persisted ID.
   *
   * @param name display name of the item
   * @param ownerId identifier of the user who owns the item
   * @param description detailed description of the item
   * @param category non-null category determining the concrete item subclass
   * @return newly created active {@link Item} instance
   */
  public static Item createItem(
      String name, Long ownerId, String description, ItemType category) {
    // Sản phẩm mới phải có thời điểm tạo hiện tại và mặc định active = true
    return ItemFactory.createItem(
        name, ownerId, description, category, null, null);
  }

  public static Item createItem(
      String name,
      Long ownerId,
      String description,
      ItemType category,
      String location,
      String imagePath) {
    return ItemFactory.createItem(
        null, name, ownerId, description, category, Instant.now(), true,
        location, imagePath);
  }
}