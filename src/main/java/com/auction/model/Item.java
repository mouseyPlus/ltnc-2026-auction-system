package com.auction.model;
import com.auction.enums.ItemType;

import java.time.Instant;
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
    protected ItemType category;
    protected Instant createdAtUtc;
    protected boolean isActive;
    public Item(Long id, String name, Long ownerId, String description, ItemType category,Instant createdAtUtc, boolean isActive) {
        this.itemId = id;
        this.name = name;
        this.ownerId = ownerId;
        this.description = description;
        this.category = category;
        this.createdAtUtc = createdAtUtc;
        this.isActive = isActive;
    }
    /**
     * Gán ID được sinh tự động từ cơ sở dữ liệu sau khi lưu thành công.
     *
     * @param itemId ID dương vừa được sinh ra
     */
    public void assignGeneratedId(Long itemId) {
        if (itemId == null || itemId <= 0) {
            throw new IllegalArgumentException("Generated item id must be positive");
        }
        if (this.itemId != null) {
            throw new IllegalStateException("Item id has already been assigned");
        }
        this.itemId = itemId;
    }

    public Long getId() {
        return itemId;
    }
    public String getName() {
        return name;
    }
    public Long getOwnerId() {
        return ownerId;
    }

    public void setName(String name) {
        this.name = name;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public ItemType getCategory() {
        return category;
    }

    public void setCategory(ItemType category) {
        this.category = category;
    }

    public Long getItemId() {
        return itemId;
    }

    public Instant getCreatedAtUtc() {
        return createdAtUtc;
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
