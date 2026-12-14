package com.auction.model;

import com.auction.enums.ItemType;

import java.time.Instant;

public class Jewelry extends Item {
    public Jewelry(Long id, String name, Long ownerId, String description, ItemType category, Instant createdAtUtc, boolean isActive) {
        super(id, name, ownerId,description, category, createdAtUtc, isActive);
    }

    public Jewelry(
            Long id,
            String name,
            Long ownerId,
            String description,
            ItemType category,
            Instant createdAtUtc,
            boolean isActive,
            String location,
            String imagePath) {
        super(
                id, name, ownerId, description, category, createdAtUtc, isActive,
                location, imagePath);
    }
}