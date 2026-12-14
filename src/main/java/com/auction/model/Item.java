package com.auction.model;
import com.auction.enums.ItemType;

import java.time.Instant;
import java.util.Objects;
/*
 * ITEMS
 * -----------------------------
 * id              -> item_id
 * ownerId         -> owner_id
 * name            -> name
 * description     -> description
 * category        -> category
 * createdAtUtc    -> created_at_utc
 * active          -> is_active
 */

public abstract class Item {
  protected Long itemId;
  protected String name;
  protected Long ownerId;
  protected String description;
  protected String location;
  protected String imagePath;
  protected ItemType category;
  protected Instant createdAtUtc;
  protected boolean isActive;
  public Item(Long id, String name, Long ownerId, String description, ItemType category,Instant createdAtUtc, boolean isActive) {
    this(id, name, ownerId, description, category, createdAtUtc, isActive, null, null);
  }

  public Item(
      Long id,
      String name,
      Long ownerId,
      String description,
      ItemType category,
      Instant createdAtUtc,
      boolean isActive,
      String location,
      String imagePath) {
    // Khôi phục kiểm tra hợp lệ cho các trường bắt buộc
    if (id != null && id <= 0) {
      throw new IllegalArgumentException("itemId must be positive");
    }
    Objects.requireNonNull(name, "itemName must be non-null");
    if (name.isBlank()) {
      throw new IllegalArgumentException("itemName must not be blank");
    }
    if (ownerId == null || ownerId <= 0) {
      throw new IllegalArgumentException("ownerId must be positive");
    }
    Objects.requireNonNull(category, "itemCategory must be non-null");
    Objects.requireNonNull(createdAtUtc, "createdAtUtc must be non-null");

    this.itemId = id;
    this.name = name;
    this.ownerId = ownerId;
    this.description = description;
    this.location = location;
    this.imagePath = imagePath;
    this.category = category;
    this.createdAtUtc = createdAtUtc;
    this.isActive = isActive;
  }

  // Getters
  public Long getId() {
    return itemId;
  }

  public String getName() {
    return name;
  }

  public Long getOwnerId() {
    return ownerId;
  }

  public String getDescription() {
    return description;
  }

  public String getLocation() {
    return location;
  }

  public String getImagePath() {
    return imagePath;
  }

  public ItemType getCategory() {
    return category;
  }

  public Long getItemId() {
    return itemId;
  }

  public Instant getCreatedAtUtc() {
    return createdAtUtc;
  }

  // Setters
  public void setName(String name) {
    // Chặn tên null hoặc rỗng
    Objects.requireNonNull(name, "itemName must be non-null");
    if (name.isBlank()) {
      throw new IllegalArgumentException("itemName must not be blank");
    }
    this.name = name;
  }

  public void setOwnerId(Long ownerId) {
    // Chặn ownerId null hoặc <= 0
    if (ownerId == null || ownerId <= 0) {
      throw new IllegalArgumentException("Owner id must be positive");
    }
    this.ownerId = ownerId;
  }

  public void setDescription(String description) {
    this.description = description;
  }

  public void setLocation(String location) {
    this.location = location;
  }

  public void setImagePath(String imagePath) {
    this.imagePath = imagePath;
  }

  public void setCategory(ItemType category) {
    // Chặn category null
    this.category = Objects.requireNonNull(category, "Item category must be non-null");
  }

  public void setItemId(Long itemId) {
    if (itemId == null || itemId <= 0) {
      throw new IllegalArgumentException("Generated itemId must be positive");
    }
    if (this.itemId != null) {
      throw new IllegalStateException("itemId has already been assigned");
    }
    this.itemId = itemId;
  }

  public boolean isActive() {
    return isActive;
  }

  public void deactivate() {
    this.isActive = false;
  }

  public void activate() {
    this.isActive = true;
  }
}