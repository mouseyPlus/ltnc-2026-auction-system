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

/** Base domain model representing an auctionable item owned by a user. */
public abstract class Item {
  protected Long itemId;
  protected String name;
  protected Long ownerId;
  protected String description;
  protected ItemType category;
  protected Instant createdAtUtc;
  protected boolean isActive;

  /**
   * Creates an item with validated required attributes.
   *
   * @param id positive item identifier, or {@code null} if not yet persisted
   * @param name non-blank display name of the item
   * @param ownerId positive identifier of the item's owner
   * @param description optional detailed description of the item
   * @param category non-null item category
   * @param createdAtUtc non-null creation timestamp in UTC
   * @param isActive whether the item is currently active
   */
  public Item(
      Long id,
      String name,
      Long ownerId,
      String description,
      ItemType category,
      Instant createdAtUtc,
      boolean isActive) {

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
  /**
   * Updates the display name of the item.
   *
   * @param name non-blank display name
   */
  public void setName(String name) {
    // Chặn tên null hoặc rỗng
    Objects.requireNonNull(name, "itemName must be non-null");
    if (name.isBlank()) {
      throw new IllegalArgumentException("itemName must not be blank");
    }
    this.name = name;
  }

  /**
   * Updates the owner identifier of the item.
   *
   * @param ownerId positive user identifier of the new owner
   */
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

  public void setCategory(ItemType category) {
    // Chặn category null
    this.category = Objects.requireNonNull(category, "Item category must be non-null");
  }

  /**
   * Assigns the database-generated identifier once after persistence.
   *
   * @param itemId positive generated item identifier
   */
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

  /** Marks this item as inactive. */
  public void deactivate() {
    this.isActive = false;
  }

  /** Marks this item as active. */
  public void activate() {
    this.isActive = true;
  }
}