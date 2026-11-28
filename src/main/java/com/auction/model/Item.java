package com.auction.model;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/** Represents an item listed in the auction system. */
public class Item {

  private Long id;
  private Long ownerId;
  private String name;
  private String description;
  private String category;
  private final Instant createdAtUtc;
  private boolean isActive;

  /**
   * Creates a new item that has not yet received a generated database ID.
   *
   * @param name item name
   * @param ownerId positive ID of the item's owner
   * @param description optional item description
   * @param category item category
   */
  public Item(String name, Long ownerId, String description, String category) {
    this(null, name, ownerId, description, category, Instant.now(), true);
  }

  /**
   * Creates an item using the constructor signature shared by item subclasses.
   *
   * @param id positive persisted ID, or {@code null} for a new item
   * @param name item name
   * @param ownerId positive ID of the item's owner
   * @param description optional item description
   * @param category item category
   */
  public Item(
      Long id,
      String name,
      Long ownerId,
      String description,
      String category) {
    this(id, name, ownerId, description, category, Instant.now(), true);
  }

  /**
   * Reconstructs an item, including its persisted state.
   *
   * @param id positive persisted ID, or {@code null} for a new item
   * @param name item name
   * @param ownerId positive ID of the item's owner
   * @param description optional item description
   * @param category item category
   * @param createdAtUtc UTC creation timestamp
   * @param isActive whether the item is active
   */
  public Item(
      Long id,
      String name,
      Long ownerId,
      String description,
      String category,
      Instant createdAtUtc,
      boolean isActive) {
    if (id != null && id <= 0) {
      throw new IllegalArgumentException("Item id must be positive");
    }
    this.id = id;
    this.ownerId = validateOwnerId(ownerId);
    this.name = validateName(name);
    this.description = description;
    this.category = normalizeCategory(category);
    this.createdAtUtc =
        Objects.requireNonNull(createdAtUtc, "createdAtUtc");
    this.isActive = isActive;
  }

  public Long getId() {
    return id;
  }

  public Long getOwnerId() {
    return ownerId;
  }

  public String getName() {
    return name;
  }

  public String getDescription() {
    return description;
  }

  public String getCategory() {
    return category;
  }

  public Instant getCreatedAtUtc() {
    return createdAtUtc;
  }

  public boolean isActive() {
    return isActive;
  }

  public void setOwnerId(Long ownerId) {
    this.ownerId = validateOwnerId(ownerId);
  }

  public void setName(String name) {
    this.name = validateName(name);
  }

  public void setDescription(String description) {
    this.description = description;
  }

  public void setCategory(String category) {
    this.category = normalizeCategory(category);
  }

  /**
   * Assigns a database-generated ID after successful creation.
   *
   * @param id positive generated ID
   * @throws IllegalArgumentException if the ID is null or not positive
   * @throws IllegalStateException if the ID has already been assigned
   */
  public void assignGeneratedId(Long id) {
    if (id == null || id <= 0) {
      throw new IllegalArgumentException("Generated item id must be positive");
    }
    if (this.id != null) {
      throw new IllegalStateException("Item id has already been assigned");
    }
    this.id = id;
  }

  /** Marks this item active. */
  public void activate() {
    isActive = true;
  }

  /** Marks this item inactive. */
  public void deactivate() {
    isActive = false;
  }

  private static Long validateOwnerId(Long ownerId) {
    if (ownerId == null || ownerId <= 0) {
      throw new IllegalArgumentException("Owner id must be positive");
    }
    return ownerId;
  }

  private static String validateName(String name) {
    Objects.requireNonNull(name, "name");
    if (name.isBlank()) {
      throw new IllegalArgumentException("Item name must not be blank");
    }
    return name;
  }

  private static String normalizeCategory(String category) {
    String normalized =
        Objects.requireNonNull(category, "category")
            .trim()
            .toUpperCase(Locale.ROOT);
    if (!normalized.equals("ART")
        && !normalized.equals("ELECTRONICS")
        && !normalized.equals("VEHICLE")) {
      throw new IllegalArgumentException("Unsupported item category: " + category);
    }
    return normalized;
  }
}
