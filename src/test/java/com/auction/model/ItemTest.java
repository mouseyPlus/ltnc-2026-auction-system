package com.auction.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ItemTest {
  private static final Instant CREATED_AT =
      Instant.parse("2026-01-01T00:00:00Z");

  @Test
  void newItemHasNoIdAndAllowsNullDescription() {
    Item item = ItemFactory.createItem("Painting", 7L, null, ItemType.ART);

    assertNull(item.getId());
    assertEquals(7L, item.getOwnerId());
    assertEquals("Painting", item.getName());
    assertNull(item.getDescription());
    assertEquals(ItemType.ART, item.getCategory());
    assertNull(item.getLocation());
    assertNull(item.getImagePath());
    assertTrue(item.isActive());
    assertNotNull(item.getCreatedAtUtc());
  }

  @Test
  void compatibleConstructorAcceptsNullIdAndNormalizesCategory() {
    Item item = ItemFactory.createItem("Painting", 7L, null, ItemType.ART);

    assertNull(item.getId());
    assertEquals(ItemType.ART, item.getCategory());
  }

  @Test
  void persistedConstructorRestoresAllImmutableAndMutableState() {
    Item item = ItemFactory.createItem(
        12L, "Painting", 7L, "Oil on canvas", ItemType.ART, CREATED_AT, false);

    assertEquals(12L, item.getId());
    assertEquals(7L, item.getOwnerId());
    assertEquals("Painting", item.getName());
    assertEquals("Oil on canvas", item.getDescription());
    assertEquals(ItemType.ART, item.getCategory());
    assertEquals(CREATED_AT, item.getCreatedAtUtc());
    assertFalse(item.isActive());
  }

  @Test
  void extendedFactoryConstructorStoresNullableMetadata() {
    Item item = ItemFactory.createItem(
        12L,
        "Painting",
        7L,
        "Oil on canvas",
        ItemType.ART,
        CREATED_AT,
        false,
        "Hanoi",
        "images/painting.jpg");

    assertEquals("Hanoi", item.getLocation());
    assertEquals("images/painting.jpg", item.getImagePath());
    item.setLocation("Da Nang");
    item.setImagePath("images/updated.jpg");
    assertEquals("Da Nang", item.getLocation());
    assertEquals("images/updated.jpg", item.getImagePath());

    item.setLocation(null);
    item.setImagePath(null);
    assertNull(item.getLocation());
    assertNull(item.getImagePath());
  }

  @Test
  void constructorsRejectInvalidIdOwnerNameCategoryAndTimestamp() {
    assertThrows(
        IllegalArgumentException.class,
        () -> ItemFactory.createItem(
            0L, "Painting", 7L, null, ItemType.ART, CREATED_AT, true));
    assertThrows(
        IllegalArgumentException.class,
        () -> ItemFactory.createItem(
            -1L, "Painting", 7L, null, ItemType.ART, CREATED_AT, true));
    assertThrows(
        IllegalArgumentException.class,
        () -> ItemFactory.createItem(
            "Painting", null, null, ItemType.ART));
    assertThrows(
        IllegalArgumentException.class,
        () -> ItemFactory.createItem(
            "Painting", 0L, null, ItemType.ART));
    assertThrows(
        IllegalArgumentException.class,
        () -> ItemFactory.createItem(
            "Painting", -1L, null, ItemType.ART));
    assertThrows(
        NullPointerException.class,
        () -> ItemFactory.createItem(
            null, 7L, null, ItemType.ART));
    assertThrows(
        IllegalArgumentException.class,
        () -> ItemFactory.createItem(
            "  ", 7L, null, ItemType.VEHICLE));
    assertThrows(
        NullPointerException.class,
        () -> ItemFactory.createItem(
            "Painting", 7L, null, null));
    assertThrows(
        NullPointerException.class,
        () -> ItemFactory.createItem(
            12L, "Painting", 7L, null, ItemType.ART, null, true));
  }

  @Test
  void mutationMethodsValidateValuesAndNormalizeCategory() {
    Item item = createNewItem();

    item.setName("Sculpture");
    item.setOwnerId(8L);
    item.setDescription(null);
    item.setCategory(ItemType.JEWELRY);

    assertEquals("Sculpture", item.getName());
    assertEquals(8L, item.getOwnerId());
    assertNull(item.getDescription());
    assertEquals(ItemType.JEWELRY, item.getCategory());
    assertThrows(NullPointerException.class, () -> item.setName(null));
    assertThrows(IllegalArgumentException.class, () -> item.setName(" "));
    assertThrows(IllegalArgumentException.class, () -> item.setOwnerId(0L));
    assertThrows(NullPointerException.class, () -> item.setCategory(null));
  }

  @Test
  void generatedIdCanOnlyBeAssignedOnceAndMustBePositive() {
    Item item = createNewItem();

    assertThrows(
        IllegalArgumentException.class,
        () -> item.setItemId(null));
    assertThrows(
        IllegalArgumentException.class,
        () -> item.setItemId(0L));
    assertThrows(
        IllegalArgumentException.class,
        () -> item.setItemId(-1L));

    item.setItemId(42L);

    assertEquals(42L, item.getId());
    assertThrows(
        IllegalStateException.class,
        () -> item.setItemId(43L));
  }

  @Test
  void activateAndDeactivateChangeActiveState() {
    Item item =
        ItemFactory.createItem(
            12L, "Painting", 7L, null, ItemType.ART, CREATED_AT, false);

    item.activate();
    assertTrue(item.isActive());

    item.deactivate();
    assertFalse(item.isActive());
  }

  @Test
  void factoryCreatesMatchingItemSubclasses() {
    assertInstanceOf(
        Art.class,
        ItemFactory.createItem(
            null, "Painting", 7L, null, ItemType.ART, CREATED_AT, true));
    assertInstanceOf(
        Jewelry.class,
        com.auction.factory.ItemFactory.createItem(
            null, "Phone", 7L, null, ItemType.JEWELRY, CREATED_AT, true));
    assertInstanceOf(
        Vehicle.class,
        com.auction.factory.ItemFactory.createItem(
            null, "Car", 7L, null, ItemType.VEHICLE, CREATED_AT, true));
  }

  @Test
  void extendedFactoryCreatesEveryTypeWithMetadata() {
    for (ItemType type : ItemType.values()) {
      Item item = ItemFactory.createItem(
          null,
          "Item",
          7L,
          null,
          type,
          CREATED_AT,
          true,
          "Hanoi",
          "images/item.jpg");

      assertEquals(type, item.getCategory());
      assertEquals("Hanoi", item.getLocation());
      assertEquals("images/item.jpg", item.getImagePath());
    }

    Item newItem = ItemFactory.createItem(
        "New item", 7L, null, ItemType.VEHICLE, "Hue", "images/car.jpg");
    assertEquals("Hue", newItem.getLocation());
    assertEquals("images/car.jpg", newItem.getImagePath());
  }

  private Item createNewItem() {
    return ItemFactory.createItem("Painting", 7L, "Oil on canvas", ItemType.ART);
  }
}