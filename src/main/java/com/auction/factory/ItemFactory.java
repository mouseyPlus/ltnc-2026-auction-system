package com.auction.factory;
import com.auction.enums.ItemType;
import com.auction.model.Art;
import com.auction.model.Jewelry;
import com.auction.model.Item;
import com.auction.model.Vehicle;

import java.time.Instant;
import java.util.Objects;

public class ItemFactory {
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