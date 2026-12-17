package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.enums.ItemType;
import com.auction.factory.ItemFactory;
import com.auction.model.Item;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ItemMediaDAOTest {

  private static final Instant CREATED_AT = Instant.parse("2026-01-02T03:04:05Z");

  @Test
  void insertsAndRetrievesOrderedGalleryAndCover(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    List<Long> mediaIds = fixture.createMedia(3);
    long itemId = fixture.createItem();

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      fixture.dao.insertOrderedGallery(connection, itemId, mediaIds, mediaIds.get(1));
      connection.commit();
    }

    List<ItemMediaDAO.GalleryReference> gallery = fixture.dao.findGallery(itemId);
    assertEquals(3, gallery.size());
    for (int position = 0; position < gallery.size(); position++) {
      assertEquals(position, gallery.get(position).position());
      assertEquals(mediaIds.get(position), gallery.get(position).mediaId());
      assertEquals(position == 1, gallery.get(position).cover());
    }
    assertEquals(mediaIds.get(1), fixture.dao.findCoverReference(itemId).orElseThrow().mediaId());
    assertTrue(fixture.dao.isReferenced(mediaIds.get(1)));
    assertFalse(fixture.dao.isReferenced(999999));
  }

  @Test
  void rejectsDuplicateMediaIdsAndInvalidGalleryStructure(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    List<Long> mediaIds = fixture.createMedia(3);
    long itemId = fixture.createItem();

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      assertThrows(
          IllegalArgumentException.class,
          () -> fixture.dao.insertOrderedGallery(
              connection,
              itemId,
              List.of(mediaIds.get(0), mediaIds.get(0), mediaIds.get(2)),
              mediaIds.get(0)));
      connection.rollback();
    }
  }

  @Test
  void databaseConstraintsRejectDuplicateReferencesPositionsAndCovers(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    List<Long> mediaIds = fixture.createMedia(4);
    long itemId = fixture.createItem();

    try (Connection connection = fixture.support.openConnection()) {
      connection.setAutoCommit(false);
      fixture.dao.insertOrderedGallery(connection, itemId, mediaIds.subList(0, 3), mediaIds.get(0));
      connection.commit();
    }

    try (Connection connection = fixture.support.openConnection();
         Statement statement = connection.createStatement()) {
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              "INSERT INTO ITEM_MEDIA (item_id, media_id, position, is_cover) VALUES ("
                  + itemId + ", " + mediaIds.get(0) + ", 3, 0)"));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              "INSERT INTO ITEM_MEDIA (item_id, media_id, position, is_cover) VALUES ("
                  + itemId + ", " + mediaIds.get(3) + ", 0, 0)"));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              "UPDATE ITEM_MEDIA SET is_cover = 1 WHERE item_id = "
                  + itemId + " AND media_id = " + mediaIds.get(1)));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              "INSERT INTO ITEM_MEDIA (item_id, media_id, position, is_cover) VALUES ("
                  + itemId + ", " + mediaIds.get(3) + ", 6, 0)"));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              "INSERT INTO ITEM_MEDIA (item_id, media_id, position, is_cover) VALUES ("
                  + itemId + ", " + mediaIds.get(3) + ", 1.5, 0)"));
    }
  }

  @Test
  void galleryInsertRequiresCallerOwnedTransaction(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    List<Long> mediaIds = fixture.createMedia(3);
    long itemId = fixture.createItem();

    try (Connection connection = fixture.support.openConnection()) {
      assertThrows(
          SQLException.class,
          () -> fixture.dao.insertOrderedGallery(
              connection, itemId, mediaIds, mediaIds.get(0)));
    }
  }

  private static final class Fixture {
    private final DatabaseTestSupport support;
    private final ItemMediaDAO dao;
    private final MediaDAO mediaDao;
    private int mediaCounter;

    private Fixture(Path temporaryDirectory) throws Exception {
      support = new DatabaseTestSupport(temporaryDirectory);
      try (Connection connection = support.openConnection();
           Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            """
            INSERT INTO USERS (
                user_id, username, email, phone, password_hash,
                display_name, created_at_utc
            ) VALUES (1, 'seller', 'seller@example.com', '0900000001',
                      'hash', 'Seller', '2026-01-01T00:00:00Z')
            """);
      }
      dao = new ItemMediaDAO(support::openConnection);
      mediaDao = new MediaDAO(support::openConnection);
    }

    private List<Long> createMedia(int count) throws SQLException {
      List<Long> mediaIds = new ArrayList<>();
      for (int index = 0; index < count; index++) {
        mediaCounter++;
        String uploadId = UUID.nameUUIDFromBytes(
            ("upload-" + mediaCounter).getBytes(StandardCharsets.UTF_8)).toString();
        String storageKey = UUID.nameUUIDFromBytes(
            ("storage-" + mediaCounter).getBytes(StandardCharsets.UTF_8)).toString();
        mediaIds.add(
            mediaDao.createPending(
                uploadId,
                1,
                storageKey,
                100,
                CREATED_AT,
                CREATED_AT.plusSeconds(3600)));
      }
      return mediaIds;
    }

    private long createItem() throws Exception {
      ItemDAO itemDao = new ItemDAO(support::openConnection);
      Item item = ItemFactory.createItem(
          null, "Gallery item", 1L, null, ItemType.ART, CREATED_AT, true);
      return itemDao.createItem(item);
    }
  }
}
