
package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for AuctionMessage factory methods.
 */
class AuctionMessageTest {

  private static final String REQUEST_ID = "test-request-1";
  private static final String ITEM_NAME = "Test Item";
  private static final String CATEGORY = "ART";
  private static final String OWNER_NAME = "Test Owner";
  private static final String OWNER_EMAIL = "owner@example.com";
  private static final String OWNER_PHONE = "0901234567";

  @Test
  void createItemRejectsMissingOwnerContactFields() {
    // Each contact field must reject both null and blank values.
    for (int field = 0; field < 3; field++) {
      for (String invalidValue : new String[] {null, "", "   "}) {
        String[] contacts = {
            OWNER_NAME,
            OWNER_EMAIL,
            OWNER_PHONE
        };
        contacts[field] = invalidValue;

        assertThrows(
            IllegalArgumentException.class,
            () -> createItem(contacts[0], contacts[1], contacts[2]));
      }
    }
  }

  @Test
  void updateItemRejectsMissingOwnerContactFields() {
    // Each contact field must reject both null and blank values.
    for (int field = 0; field < 3; field++) {
      for (String invalidValue : new String[] {null, "", "   "}) {
        String[] contacts = {
            OWNER_NAME,
            OWNER_EMAIL,
            OWNER_PHONE
        };
        contacts[field] = invalidValue;

        assertThrows(
            IllegalArgumentException.class,
            () -> updateItem(contacts[0], contacts[1], contacts[2]));
      }
    }
  }

  @Test
  void createItemAcceptsValidOwnerContactFields() {
    AuctionMessage message = createItem(
        OWNER_NAME,
        OWNER_EMAIL,
        OWNER_PHONE);

    assertNotNull(message);
    assertEquals(MessageType.CREATE_ITEM, message.getType());
    assertEquals(OWNER_NAME, message.getPayload().get("ownerName").getAsString());
    assertEquals(OWNER_EMAIL, message.getPayload().get("ownerEmail").getAsString());
    assertEquals(OWNER_PHONE, message.getPayload().get("ownerPhone").getAsString());
  }

  @Test
  void updateItemAcceptsValidOwnerContactFields() {
    AuctionMessage message = updateItem(
        OWNER_NAME,
        OWNER_EMAIL,
        OWNER_PHONE);

    assertNotNull(message);
    assertEquals(MessageType.UPDATE_ITEM, message.getType());
    assertEquals(OWNER_NAME, message.getPayload().get("ownerName").getAsString());
    assertEquals(OWNER_EMAIL, message.getPayload().get("ownerEmail").getAsString());
    assertEquals(OWNER_PHONE, message.getPayload().get("ownerPhone").getAsString());
  }

  private AuctionMessage createItem(
      String ownerName,
      String ownerEmail,
      String ownerPhone) {
    return AuctionMessage.createItem(
        REQUEST_ID,
        ITEM_NAME,
        "Test description",
        CATEGORY,
        "Hanoi",
        null,
        ownerName,
        ownerEmail,
        ownerPhone);
  }

  private AuctionMessage updateItem(
      String ownerName,
      String ownerEmail,
      String ownerPhone) {
    return AuctionMessage.updateItem(
        REQUEST_ID,
        1L,
        ITEM_NAME,
        "Updated description",
        CATEGORY,
        "Hanoi",
        null,
        ownerName,
        ownerEmail,
        ownerPhone);
  }
}