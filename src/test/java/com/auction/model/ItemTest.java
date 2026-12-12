package com.auction.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import com.auction.enums.ItemType;
import org.junit.jupiter.api.Test;
import com.auction.factory.ItemFactory;
class ItemTest {

  private static final Instant CREATED_AT =
      Instant.parse("2026-01-01T00:00:00Z");

  @Test
  void newItemHasNoIdAndAllowsNullDescription() {
    Item item = ItemFactory.createItem(null,"Painting", 7L, null, ItemType.ART,null,false);

    assertNull(item.getId());
    assertEquals(7L, item.getOwnerId());
    assertEquals("Painting", item.getName());
    assertNull(item.getDescription());
    assertEquals("ART", item.getCategory());
    assertTrue(item.isActive());
    assertNotNull(item.getCreatedAtUtc());
  }

  @Test
  void compatibleConstructorAcceptsNullIdAndNormalizesCategory() {
    Item item = ItemFactory.createItem(null, "Painting", 7L, "Oil on canvas", ItemType.ART,null,false);

    assertNull(item.getId());
    assertEquals("ART", item.getCategory());
  }

  @Test
  void persistedConstructorRestoresAllImmutableAndMutableState() {
    Item item =
        ItemFactory.createItem(
            12L,
            "Painting",
            7L,
            "Oil on canvas",
            ItemType.ART,
            CREATED_AT,
            false);

    assertEquals(12L, item.getId());
    assertEquals(7L, item.getOwnerId());
    assertEquals("Painting", item.getName());
    assertEquals("Oil on canvas", item.getDescription());
    assertEquals("ART", item.getCategory());
    assertEquals(CREATED_AT, item.getCreatedAtUtc());
    assertFalse(item.isActive());
  }

  @Test
  void constructorsRejectInvalidIdOwnerNameCategoryAndTimestamp() {
    assertThrows(
        IllegalArgumentException.class,
        () -> ItemFactory.createItem(0L, "Painting", 7L, null, ItemType.ART,null,true));
    assertThrows(
        IllegalArgumentException.class,
        () ->  ItemFactory.createItem(-1L, "Painting", 7L, null, ItemType.ART,null,true));
    assertThrows(
        IllegalArgumentException.class,
        () ->  ItemFactory.createItem(null,"Painting", null, null, ItemType.ART,null,true));
    assertThrows(
        IllegalArgumentException.class,
        () ->  ItemFactory.createItem(null,"Painting", 0L, null, ItemType.ART,null,true));
    assertThrows(
        IllegalArgumentException.class,
        () ->  ItemFactory.createItem(null,"Painting", -1L, null, ItemType.ART,null,true));
    assertThrows(
        IllegalArgumentException.class,
        () ->  ItemFactory.createItem(null,"  ", 7L, null, ItemType.ART,null,true));
    assertThrows(
        IllegalArgumentException.class,
        () ->  ItemFactory.createItem(null,"Painting", 7L, null, ItemType.VEHICLE,null,true));
    assertThrows(
        NullPointerException.class,
        () ->
                ItemFactory.createItem(
                12L,
                "Painting",
                7L,
                null,
                ItemType.ART,
                null,
                true));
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
    assertEquals("JEWELRY", item.getCategory());
    assertThrows(NullPointerException.class, () -> item.setName(null));
    assertThrows(IllegalArgumentException.class, () -> item.setName(" "));
    assertThrows(IllegalArgumentException.class, () -> item.setOwnerId(0L));
    assertThrows(IllegalArgumentException.class, () -> ItemType.valueOf("FOOD"));
  }

  @Test
  void generatedIdCanOnlyBeAssignedOnceAndMustBePositive() {
    Item item = createNewItem();

    assertThrows(
        IllegalArgumentException.class,
        () -> item.assignGeneratedId(null));
    assertThrows(
        IllegalArgumentException.class,
        () -> item.assignGeneratedId(0L));
    assertThrows(
        IllegalArgumentException.class,
        () -> item.assignGeneratedId(-1L));

    item.assignGeneratedId(42L);

    assertEquals(42L, item.getId());
    assertThrows(
        IllegalStateException.class,
        () -> item.assignGeneratedId(43L));
  }

  @Test
  void activateAndDeactivateChangeActiveState() {
    Item item =
            ItemFactory.createItem(12L, "Painting", 7L, null, ItemType.ART, CREATED_AT, false);

    item.activate();
    assertTrue(item.isActive());

    item.deactivate();
    assertFalse(item.isActive());
  }

  @Test
  void factoryCreatesMatchingItemSubclasses() {
    assertInstanceOf(
        Art.class,
        com.auction.factory.ItemFactory.createItem(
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

  private Item createNewItem() {
    return ItemFactory.createItem(null,"Painting", 7L, "Oil on canvas", ItemType.ART,null,true);
  }
}
