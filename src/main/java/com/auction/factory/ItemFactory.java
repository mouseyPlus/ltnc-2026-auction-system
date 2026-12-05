package com.auction.factory;
import com.auction.enums.ItemType;
import com.auction.model.Art;
import com.auction.model.Jewelry;
import com.auction.model.Item;
import com.auction.model.Vehicle;

import java.time.Instant;

public class ItemFactory {
    public static Item createItem(Long id, String name, Long ownerId, String description, ItemType category, Instant createdAtUtc, boolean isActive) {
        switch (category) {
            case JEWELRY:
                return new Jewelry(id, name, ownerId,description, category, createdAtUtc, isActive);
            case ART:
                return new Art(id, name, ownerId,description, category, createdAtUtc, isActive);
            case VEHICLE:
                return new Vehicle(id, name, ownerId,description, category, createdAtUtc, isActive);
            default:
                throw new IllegalArgumentException(
                        "Invalid item type");
        }
    }
    public static Item createItem(String name, Long ownerId, String description, ItemType category) {
        return ItemFactory.createItem(null, name, ownerId, description, category, null, false);

    }
}
