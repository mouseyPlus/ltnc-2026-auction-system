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

/**
 * Represents an abstract item listed in the auction system.
 *
 * <p>Stores common item information, including its ID, name, owner,
 * description, location, image path, category, creation timestamp,
 * and active status.</p>
 *
 * <p>Specific item types, such as Art, Jewelry, and Vehicle,
 * extend this class.</p>
 */
public abstract class Item {
  protected Long itemId;
  protected String name;
  protected Long ownerId;
  protected String description;
  protected String location;
  protected String imagePath;
  protected String ownerName;
  protected String ownerEmail;
  protected String ownerPhone;
  protected ItemType category;
  protected Instant createdAtUtc;
  protected boolean isActive;

  /**
   * Constructs an item with the specified basic information.
   *
   * @param id the item ID, or null if the item has not been persisted
   * @param name the item name
   * @param ownerId the ID of the item owner
   * @param description the item description
   * @param category the item category
   * @param createdAtUtc the creation timestamp in UTC
   * @param isActive whether the item is active
   */
  public Item(
      Long id,
      String name,
      Long ownerId,
      String description,
      ItemType category,
      Instant createdAtUtc,
      boolean isActive) {
    this(id, name, ownerId, description, category, createdAtUtc, isActive, null, null);
  }

  /**
   * Constructs an item with the specified information, including its location
   * and image path.
   *
   * @param id the item ID, or null if the item has not been persisted
   * @param name the item name
   * @param ownerId the ID of the item owner
   * @param description the item description
   * @param category the item category
   * @param createdAtUtc the creation timestamp in UTC
   * @param isActive whether the item is active
   * @param location the item's location
   * @param imagePath the path to the item's image
   * @throws IllegalArgumentException if the ID or owner ID is not positive,
   *                                  or if the name is blank
   * @throws NullPointerException if the name, category, or creation timestamp is null
   */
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

  public String getOwnerName() {
    return ownerName;
  }

  public String getOwnerEmail() {
    return ownerEmail;
  }

  public String getOwnerPhone() {
    return ownerPhone;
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

  public String getOwnerName() {
    return ownerName;
  }

  public String getOwnerEmail() {
    return ownerEmail;
  }

  public String getOwnerPhone() {
    return ownerPhone;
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
   * Updates the item name.
   *
   * @param name the new item name
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if the name is blank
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
   * Updates the ID of the item's owner.
   *
   * @param ownerId the new owner ID; must be positive
   * @throws IllegalArgumentException if the owner ID is null or not positive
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

  public void setLocation(String location) {
    this.location = location;
  }

  public void setImagePath(String imagePath) {
    this.imagePath = imagePath;
  }

  public void setOwnerName(String ownerName) {
    this.ownerName = ownerName;
  }

  public void setOwnerEmail(String ownerEmail) {
    this.ownerEmail = ownerEmail;
  }

  public void setOwnerPhone(String ownerPhone) {
    this.ownerPhone = ownerPhone;
  }

  public void setCategory(ItemType category) {
    // Chặn category null
    this.category = Objects.requireNonNull(category, "Item category must be non-null");
  }

  /**
   * Assigns the database-generated ID to this item.
   *
   * @param itemId the generated item ID; must be positive
   * @throws IllegalArgumentException if the ID is null or not positive
   * @throws IllegalStateException if an ID has already been assigned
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

  /**
   * Marks this item as inactive.
   */
  public void deactivate() {
    this.isActive = false;
  }

  /**
   * Marks this item as active.
   */
  public void activate() {
    this.isActive = true;
  }
}