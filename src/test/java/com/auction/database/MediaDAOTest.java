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
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MediaDAOTest {

  private static final Instant CREATED_AT = Instant.parse("2026-01-02T03:04:05Z");
  private static final String CHUNK_SHA256 =
      "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
  private static final String FILE_SHA256 =
      "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

  @Test
  void createsAndReadsPendingMediaByIdAndUploadId(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);
    MediaDAO dao = new MediaDAO(support::openConnection);

    long mediaId = createPending(dao, "upload-1", "opaque-key-1", 4);

    MediaDAO.MediaRecord byId = dao.findById(mediaId).orElseThrow();
    MediaDAO.MediaRecord byUploadId =
        dao.findByUploadId(opaqueId("upload-1")).orElseThrow();
    assertEquals(mediaId, byId.mediaId());
    assertEquals(1L, byId.uploadedByUserId());
    assertEquals("PENDING", byId.state());
    assertEquals(4, byId.expectedSizeBytes());
    assertEquals(0, byId.nextOffset());
    assertEquals(opaqueId("opaque-key-1"), byUploadId.storageKey());
    assertTrue(dao.findById(Long.MAX_VALUE).isEmpty());
    assertTrue(dao.findByUploadId(opaqueId("missing")).isEmpty());
  }

  @Test
  void rejectsInvalidSizesAndDuplicateUploadOrStorageKeys(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);
    MediaDAO dao = new MediaDAO(support::openConnection);

    assertThrows(
        IllegalArgumentException.class,
        () -> createPending(dao, "zero", "key-zero", 0));
    assertThrows(
        IllegalArgumentException.class,
        () -> createPending(dao, "too-large", "key-large", MediaDAO.MAX_SIZE_BYTES + 1));
    assertThrows(
        IllegalArgumentException.class,
        () -> dao.createPending(
            "C:\\client\\photo.jpg",
            1,
            "C:\\client\\photo.jpg",
            4,
            CREATED_AT,
            CREATED_AT.plusSeconds(3600)));

    createPending(dao, "upload-unique", "key-unique", 4);
    assertThrows(
        SQLException.class,
        () -> createPending(dao, "upload-unique", "different-key", 4));
    assertThrows(
        SQLException.class,
        () -> createPending(dao, "different-upload", "key-unique", 4));
  }

  @Test
  void databaseConstraintsRejectInvalidMediaStateMetadata(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              """
              INSERT INTO MEDIA (
                  upload_id, uploaded_by_user_id, storage_key, state,
                  expected_size_bytes, created_at_utc, expires_at_utc
              ) VALUES (
                  '00000000-0000-0000-0000-000000000001',
                  1, '00000000-0000-0000-0000-000000000002', 'PENDING', 0,
                  '2026-01-02T03:04:05Z', '2026-01-02T04:04:05Z'
              )
              """));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              """
              INSERT INTO MEDIA (
                  upload_id, uploaded_by_user_id, storage_key, state,
                  expected_size_bytes, size_bytes, content_type, sha256,
                  created_at_utc, expires_at_utc, completed_at_utc
              ) VALUES (
                  '00000000-0000-0000-0000-000000000003',
                  1, '00000000-0000-0000-0000-000000000004',
                  'READY', 4, NULL, NULL, NULL,
                  '2026-01-02T03:04:05Z', '2026-01-02T04:04:05Z', NULL
              )
              """));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              """
              INSERT INTO MEDIA (
                  upload_id, uploaded_by_user_id, storage_key, state,
                  expected_size_bytes, size_bytes, content_type, sha256,
                  created_at_utc, expires_at_utc, completed_at_utc
              ) VALUES (
                  '00000000-0000-0000-0000-000000000005',
                  1, '00000000-0000-0000-0000-000000000006',
                  'PENDING', 4, 4,
                  'image/jpeg',
                  'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
                  '2026-01-02T03:04:05Z', '2026-01-02T04:04:05Z',
                  '2026-01-02T03:05:05Z'
              )
              """));
    }
  }

  @Test
  void databaseConstraintsRejectNullableReadyMetadataAndIncompleteOffsets(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              readyInsert(
                  "00000000-0000-0000-0000-000000000011",
                  "00000000-0000-0000-0000-000000000012",
                  "NULL")));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              readyInsert(
                  "00000000-0000-0000-0000-000000000013",
                  "00000000-0000-0000-0000-000000000014",
                  "'image/jpeg', NULL, 4")));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              readyInsert(
                  "00000000-0000-0000-0000-000000000015",
                  "00000000-0000-0000-0000-000000000016",
                  "'image/jpeg', '" + FILE_SHA256 + "', 3")));
      statement.executeUpdate(
          readyInsert(
              "00000000-0000-0000-0000-000000000017",
              "00000000-0000-0000-0000-000000000018",
              "'image/jpeg', '" + FILE_SHA256 + "', 4"));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              "UPDATE MEDIA SET content_type = NULL "
                  + "WHERE upload_id = '00000000-0000-0000-0000-000000000017'"));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              "UPDATE MEDIA SET sha256 = NULL "
                  + "WHERE upload_id = '00000000-0000-0000-0000-000000000017'"));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(
              "UPDATE MEDIA SET next_offset = 3 "
                  + "WHERE upload_id = '00000000-0000-0000-0000-000000000017'"));
    }
  }

  @Test
  void chunkOffsetMustBeNonNegativeInteger(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);
    MediaDAO dao = new MediaDAO(support::openConnection);
    long mediaId = createPending(dao, "invalid-chunk-offset", "invalid-chunk-key", 8);

    try (Connection connection = support.openConnection();
         Statement statement = connection.createStatement()) {
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(chunkInsert(mediaId, "-1")));
      assertThrows(
          SQLException.class,
          () -> statement.executeUpdate(chunkInsert(mediaId, "1.5")));
    }
  }

  @Test
  void recordsChunkReceiptAndHandlesExactAndConflictingRetries(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);
    MediaDAO dao = new MediaDAO(support::openConnection);
    long mediaId = createPending(dao, "upload-chunks", "key-chunks", 8);

    try (Connection connection = support.openConnection()) {
      connection.setAutoCommit(false);
      assertEquals(
          MediaDAO.ChunkReceiptResult.RECORDED,
          dao.recordChunkAndAdvance(
              connection, mediaId, 0, 4, CHUNK_SHA256, CREATED_AT));
      MediaDAO.ChunkReceipt receipt =
          dao.findChunkReceipt(connection, mediaId, 0).orElseThrow();
      assertEquals(4, receipt.byteLength());
      assertEquals(CHUNK_SHA256, receipt.sha256());
      assertEquals(
          MediaDAO.ChunkReceiptResult.MATCHING_DUPLICATE,
          dao.recordChunkAndAdvance(
              connection, mediaId, 0, 4, CHUNK_SHA256, CREATED_AT));
      assertThrows(
          SQLException.class,
          () -> dao.recordChunkAndAdvance(
              connection, mediaId, 0, 4, FILE_SHA256, CREATED_AT));
      connection.commit();
    }

    MediaDAO.MediaRecord media = dao.findById(mediaId).orElseThrow();
    assertEquals(4, media.nextOffset());
  }

  @Test
  void chunkReceiptAndProgressRollBackTogether(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);
    MediaDAO dao = new MediaDAO(support::openConnection);
    long mediaId = createPending(dao, "upload-rollback", "key-rollback", 4);

    try (Connection connection = support.openConnection()) {
      connection.setAutoCommit(false);
      dao.recordChunkAndAdvance(
          connection, mediaId, 0, 4, CHUNK_SHA256, CREATED_AT);
      assertEquals(4, dao.findById(connection, mediaId).orElseThrow().nextOffset());
      assertTrue(dao.findChunkReceipt(connection, mediaId, 0).isPresent());
      connection.rollback();
    }

    assertEquals(0, dao.findById(mediaId).orElseThrow().nextOffset());
    try (Connection connection = support.openConnection()) {
      assertTrue(dao.findChunkReceipt(connection, mediaId, 0).isEmpty());
    }
  }

  @Test
  void transitionsFullyUploadedMediaToReadyOnlyOnce(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);
    MediaDAO dao = new MediaDAO(support::openConnection);
    long mediaId = createPending(dao, "upload-ready", "key-ready", 4);

    try (Connection connection = support.openConnection()) {
      connection.setAutoCommit(false);
      assertFalse(dao.markReady(
          connection, mediaId, 4, "image/jpeg", FILE_SHA256, CREATED_AT));
      dao.recordChunkAndAdvance(connection, mediaId, 0, 4, CHUNK_SHA256, CREATED_AT);
      assertTrue(dao.markReady(
          connection, mediaId, 4, "image/jpeg", FILE_SHA256, CREATED_AT));
      assertFalse(dao.markReady(
          connection, mediaId, 4, "image/jpeg", FILE_SHA256, CREATED_AT));
      connection.commit();
    }

    MediaDAO.MediaRecord ready = dao.findById(mediaId).orElseThrow();
    assertEquals("READY", ready.state());
    assertEquals(4, ready.sizeBytes());
    assertEquals("image/jpeg", ready.contentType());
    assertEquals(FILE_SHA256, ready.sha256());
    assertEquals(CREATED_AT.toString(), ready.completedAtUtc());
  }

  @Test
  void rejectsInvalidReadyMetadataAndRequiresCallerTransaction(
      @TempDir Path temporaryDirectory) throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);
    MediaDAO dao = new MediaDAO(support::openConnection);
    long mediaId = createPending(dao, "upload-invalid-ready", "key-invalid-ready", 4);

    try (Connection connection = support.openConnection()) {
      assertThrows(
          SQLException.class,
          () -> dao.markReady(
              connection, mediaId, 4, "image/gif", FILE_SHA256, CREATED_AT));
      assertThrows(
          SQLException.class,
          () -> dao.recordChunkAndAdvance(
              connection, mediaId, 0, 4, CHUNK_SHA256, CREATED_AT));
    }
    try (Connection connection = support.openConnection()) {
      connection.setAutoCommit(false);
      assertThrows(
          IllegalArgumentException.class,
          () -> dao.markReady(
              connection, mediaId, 4, "image/gif", FILE_SHA256, CREATED_AT));
      assertThrows(
          IllegalArgumentException.class,
          () -> dao.markReady(
              connection, mediaId, 4, "image/png", "not-a-hash", CREATED_AT));
      connection.rollback();
    }
  }

  @Test
  void expiredCleanupPreservesItemAndAvatarReferences(@TempDir Path temporaryDirectory)
      throws Exception {
    DatabaseTestSupport support = new DatabaseTestSupport(temporaryDirectory);
    insertUser(support, 1, null);
    MediaDAO mediaDao = new MediaDAO(support::openConnection);
    ItemMediaDAO itemMediaDao = new ItemMediaDAO(support::openConnection);
    ItemDAO itemDao = new ItemDAO(support::openConnection);
    long firstId = createPending(mediaDao, "ref-1", "ref-key-1", 4);
    long secondId = createPending(mediaDao, "ref-2", "ref-key-2", 4);
    long thirdId = createPending(mediaDao, "ref-3", "ref-key-3", 4);
    long avatarId = createPending(mediaDao, "avatar", "avatar-key", 4);
    long unreferencedId = createPending(mediaDao, "unreferenced", "unreferenced-key", 4);
    Item item = ItemFactory.createItem(
        null, "Gallery item", 1L, null, ItemType.ART, CREATED_AT, true);
    long itemId = itemDao.createItem(item);

    try (Connection connection = support.openConnection()) {
      connection.setAutoCommit(false);
      itemMediaDao.insertOrderedGallery(
          connection, itemId, List.of(firstId, secondId, thirdId), secondId);
      connection.commit();
    }
    try (Connection connection = support.openConnection();
         var statement =
             connection.prepareStatement(
                 "UPDATE USERS SET avatar_media_id = ? WHERE user_id = 1")) {
      statement.setLong(1, avatarId);
      statement.executeUpdate();
    }

    try (Connection connection = support.openConnection()) {
      connection.setAutoCommit(false);
      assertEquals(
          1, mediaDao.deleteExpiredUnreferenced(connection, CREATED_AT.plusSeconds(3600)));
      connection.commit();
    }

    assertTrue(mediaDao.findById(firstId).isPresent());
    assertTrue(mediaDao.findById(secondId).isPresent());
    assertTrue(mediaDao.findById(thirdId).isPresent());
    assertTrue(mediaDao.findById(avatarId).isPresent());
    assertTrue(mediaDao.findById(unreferencedId).isEmpty());
  }

  private long createPending(
      MediaDAO dao, String uploadId, String storageKey, long expectedSize)
      throws SQLException {
    return dao.createPending(
        opaqueId(uploadId),
        1,
        opaqueId(storageKey),
        expectedSize,
        CREATED_AT,
        CREATED_AT.plusSeconds(3600));
  }

  private static String readyInsert(String uploadId, String storageKey, String readyMetadata) {
    String[] metadata = readyMetadata.split(", ", 3);
    String contentType = metadata[0];
    String sha256 = metadata.length > 1 ? metadata[1] : "'" + FILE_SHA256 + "'";
    String nextOffset = metadata.length > 2 ? metadata[2] : "4";
    return """
        INSERT INTO MEDIA (
            upload_id, uploaded_by_user_id, storage_key, state,
            expected_size_bytes, next_offset, size_bytes, content_type, sha256,
            created_at_utc, expires_at_utc, completed_at_utc
        ) VALUES (
            '%s', 1, '%s', 'READY', 4, %s, 4, %s, %s,
            '2026-01-02T03:04:05Z', '2026-01-02T04:04:05Z',
            '2026-01-02T03:05:05Z'
        )
        """.formatted(uploadId, storageKey, nextOffset, contentType, sha256);
  }

  private static String chunkInsert(long mediaId, String byteOffset) {
    return """
        INSERT INTO MEDIA_UPLOAD_CHUNKS (
            media_id, byte_offset, byte_length, sha256, created_at_utc
        ) VALUES (%d, %s, 1, '%s', '2026-01-02T03:04:05Z')
        """.formatted(mediaId, byteOffset, CHUNK_SHA256);
  }

  private static String opaqueId(String value) {
    return java.util.UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString();
  }

  private void insertUser(DatabaseTestSupport support, int userId, Long avatarMediaId)
      throws SQLException {
    try (Connection connection = support.openConnection();
         var statement =
             connection.prepareStatement(
                 """
                 INSERT INTO USERS (
                     user_id, username, email, phone, password_hash,
                     display_name, created_at_utc, avatar_media_id
                 ) VALUES (?, ?, ?, ?, 'hash', ?, ?, ?)
                 """)) {
      statement.setInt(1, userId);
      statement.setString(2, "user" + userId);
      statement.setString(3, "user" + userId + "@example.com");
      statement.setString(4, "09000000" + userId);
      statement.setString(5, "User " + userId);
      statement.setString(6, CREATED_AT.toString());
      if (avatarMediaId == null) {
        statement.setNull(7, java.sql.Types.INTEGER);
      } else {
        statement.setLong(7, avatarMediaId);
      }
      statement.executeUpdate();
    }
  }
}
