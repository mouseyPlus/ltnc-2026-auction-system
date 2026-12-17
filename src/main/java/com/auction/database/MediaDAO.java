package com.auction.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** Provides SQLite persistence operations for media upload metadata and chunk receipts. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class MediaDAO {

  public static final long MAX_SIZE_BYTES = 10L * 1024 * 1024;
  public static final int MAX_CHUNK_BYTES = 24 * 1024;

  private static final Pattern SHA256_PATTERN = Pattern.compile("[0-9a-f]{64}");
  private static final Pattern OPAQUE_ID_PATTERN =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

  private final ConnectionProvider connectionProvider;

  /**
   * Creates a media DAO with a connection provider.
   *
   * @param connectionProvider source of owned SQLite connections
   */
  public MediaDAO(ConnectionProvider connectionProvider) {
    this.connectionProvider =
        Objects.requireNonNull(connectionProvider, "connectionProvider");
  }

  private static void validateOpaqueId(String value, String label) {
    if (value == null || !OPAQUE_ID_PATTERN.matcher(value).matches()) {
      throw new IllegalArgumentException(
          label + " must be a server-generated lowercase UUID");
    }
  }

  /**
   * Creates a PENDING upload row using a DAO-owned connection.
   *
   * @param uploadId opaque server-generated upload identifier
   * @param uploadedByUserId owner user ID
   * @param storageKey opaque server-generated storage key
   * @param expectedSizeBytes expected upload size
   * @param createdAtUtc creation timestamp
   * @param expiresAtUtc expiration timestamp
   * @return generated media ID
   * @throws SQLException if the insert fails
   * @throws IllegalArgumentException if supplied metadata is invalid
   */
  public long createPending(
      String uploadId,
      long uploadedByUserId,
      String storageKey,
      long expectedSizeBytes,
      Instant createdAtUtc,
      Instant expiresAtUtc) throws SQLException {
    validatePendingArguments(
        uploadId,
        uploadedByUserId,
        storageKey,
        expectedSizeBytes,
        createdAtUtc,
        expiresAtUtc);

    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 INSERT INTO MEDIA (
                     upload_id, uploaded_by_user_id, storage_key, state,
                     expected_size_bytes, next_offset, created_at_utc, expires_at_utc
                 ) VALUES (?, ?, ?, 'PENDING', ?, 0, ?, ?)
                 """,
                 Statement.RETURN_GENERATED_KEYS)) {
      statement.setString(1, uploadId);
      statement.setLong(2, uploadedByUserId);
      statement.setString(3, storageKey);
      statement.setLong(4, expectedSizeBytes);
      statement.setString(5, createdAtUtc.toString());
      statement.setString(6, expiresAtUtc.toString());
      statement.executeUpdate();
      return readGeneratedId(connection, statement);
    }
  }

  /**
   * Finds media by numeric ID using a DAO-owned connection.
   *
   * @param mediaId positive media ID
   * @return media metadata, if present
   * @throws SQLException if lookup fails
   */
  public Optional<MediaRecord> findById(long mediaId) throws SQLException {
    validatePositiveId(mediaId, "Media ID");
    try (Connection connection = connectionProvider.getConnection()) {
      return findById(connection, mediaId);
    }
  }

  /**
   * Finds media by numeric ID using the supplied connection.
   *
   * @param connection caller-provided connection
   * @param mediaId positive media ID
   * @return media metadata, if present
   * @throws SQLException if lookup fails
   */
  public Optional<MediaRecord> findById(Connection connection, long mediaId)
      throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validatePositiveId(mediaId, "Media ID");
    try (PreparedStatement statement =
             connection.prepareStatement(
                 "SELECT * FROM MEDIA WHERE media_id = ?")) {
      statement.setLong(1, mediaId);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next()
            ? Optional.of(mapMedia(resultSet))
            : Optional.empty();
      }
    }
  }

  /**
   * Checks that every selected media row is READY and owned by the supplied user.
   *
   * @param connection caller-provided connection
   * @param userId authenticated user ID
   * @param mediaIds selected media IDs
   * @return true only when every ID matches an owned READY row
   * @throws SQLException if lookup fails
   */
  public boolean areReadyAndOwnedBy(
      Connection connection, long userId, List<Long> mediaIds) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    Objects.requireNonNull(mediaIds, "mediaIds");
    if (userId <= 0 || mediaIds.isEmpty()) {
      return false;
    }

    String placeholders = String.join(",", java.util.Collections.nCopies(mediaIds.size(), "?"));
    String sql =
        "SELECT COUNT(*) FROM MEDIA WHERE uploaded_by_user_id = ? AND state = 'READY' "
            + "AND media_id IN (" + placeholders + ")";
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setLong(1, userId);
      for (int index = 0; index < mediaIds.size(); index++) {
        statement.setLong(index + 2, mediaIds.get(index));
      }
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next() && resultSet.getInt(1) == mediaIds.size();
      }
    }
  }

  /**
   * Finds media by upload ID using a DAO-owned connection.
   *
   * @param uploadId upload identifier
   * @return media metadata, if present
   * @throws SQLException if lookup fails
   */
  public Optional<MediaRecord> findByUploadId(String uploadId) throws SQLException {
    validateOpaqueId(uploadId, "Upload ID");
    try (Connection connection = connectionProvider.getConnection()) {
      return findByUploadId(connection, uploadId);
    }
  }

  /**
   * Finds media by upload ID using the supplied connection.
   *
   * @param connection caller-provided connection
   * @param uploadId upload identifier
   * @return media metadata, if present
   * @throws SQLException if lookup fails
   */
  public Optional<MediaRecord> findByUploadId(Connection connection, String uploadId)
      throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validateOpaqueId(uploadId, "Upload ID");
    try (PreparedStatement statement =
             connection.prepareStatement("SELECT * FROM MEDIA WHERE upload_id = ?")) {
      statement.setString(1, uploadId);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next()
            ? Optional.of(mapMedia(resultSet))
            : Optional.empty();
      }
    }
  }

  /**
   * Finds all pending uploads in deterministic media-ID order.
   *
   * @return pending media records
   * @throws SQLException if lookup fails
   */
  public List<MediaRecord> findPending() throws SQLException {
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 "SELECT * FROM MEDIA WHERE state = 'PENDING' ORDER BY media_id");
         ResultSet resultSet = statement.executeQuery()) {
      List<MediaRecord> pending = new ArrayList<>();
      while (resultSet.next()) {
        pending.add(mapMedia(resultSet));
      }
      return List.copyOf(pending);
    }
  }

  /**
   * Finds PENDING uploads whose server-assigned expiry is at or before the supplied time.
   *
   * @param nowUtc server-side current time
   * @return expired pending media in deterministic order
   * @throws SQLException if the lookup fails
   */
  public List<MediaRecord> findExpiredPending(Instant nowUtc) throws SQLException {
    Objects.requireNonNull(nowUtc, "nowUtc");
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT * FROM MEDIA
                 WHERE state = 'PENDING'
                   AND julianday(expires_at_utc) <= julianday(?)
                 ORDER BY media_id
                 """)) {
      statement.setString(1, nowUtc.toString());
      try (ResultSet resultSet = statement.executeQuery()) {
        List<MediaRecord> expired = new ArrayList<>();
        while (resultSet.next()) {
          expired.add(mapMedia(resultSet));
        }
        return List.copyOf(expired);
      }
    }
  }

  /**
   * Checks whether a server-generated storage key is still present in MEDIA.
   *
   * @param storageKey opaque storage key
   * @return true if any media row references the key
   * @throws SQLException if the lookup fails
   */
  public boolean hasStorageKey(String storageKey) throws SQLException {
    validateOpaqueId(storageKey, "Storage key");
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement("SELECT 1 FROM MEDIA WHERE storage_key = ? LIMIT 1")) {
      statement.setString(1, storageKey);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next();
      }
    }
  }

  /**
   * Records a chunk receipt and advances upload progress in the caller's transaction.
   *
   * <p>The future storage service must fsync the chunk to its staging file before calling
   * this method. The receipt and next-offset update are then committed or rolled back
   * together by the caller.</p>
   *
   * @param connection caller-owned transaction connection
   * @param mediaId media being uploaded
   * @param byteOffset required next byte offset
   * @param byteLength chunk length
   * @param sha256 lowercase SHA-256 digest of the chunk
   * @param createdAtUtc receipt timestamp
   * @return whether the receipt was newly recorded or was an exact idempotent retry
   * @throws SQLException if the upload state, offset, or retry receipt conflicts
   * @throws IllegalArgumentException if chunk metadata is invalid
   */
  public ChunkReceiptResult recordChunkAndAdvance(
      Connection connection,
      long mediaId,
      long byteOffset,
      int byteLength,
      String sha256,
      Instant createdAtUtc) throws SQLException {
    requireTransaction(connection);
    validatePositiveId(mediaId, "Media ID");
    if (byteOffset < 0 || byteLength < 1 || byteLength > MAX_CHUNK_BYTES) {
      throw new IllegalArgumentException("Invalid media chunk offset or length");
    }
    validateSha256(sha256);
    Objects.requireNonNull(createdAtUtc, "createdAtUtc");

    Optional<ChunkReceipt> existing = findChunkReceipt(connection, mediaId, byteOffset);
    if (existing.isPresent()) {
      ChunkReceipt receipt = existing.orElseThrow();
      if (receipt.byteLength() == byteLength && receipt.sha256().equals(sha256)) {
        return ChunkReceiptResult.MATCHING_DUPLICATE;
      }
      throw new SQLException("Chunk retry conflicts with the existing receipt");
    }

    MediaRecord media = findById(connection, mediaId)
        .orElseThrow(() -> new SQLException("Media upload does not exist"));
    if (!"PENDING".equals(media.state())
        || media.nextOffset() != byteOffset
        || byteOffset + byteLength > media.expectedSizeBytes()) {
      throw new SQLException("Chunk is not the next valid upload segment");
    }

    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 INSERT INTO MEDIA_UPLOAD_CHUNKS (
                     media_id, byte_offset, byte_length, sha256, created_at_utc
                 ) VALUES (?, ?, ?, ?, ?)
                 """)) {
      statement.setLong(1, mediaId);
      statement.setLong(2, byteOffset);
      statement.setInt(3, byteLength);
      statement.setString(4, sha256);
      statement.setString(5, createdAtUtc.toString());
      statement.executeUpdate();
    }

    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 UPDATE MEDIA
                 SET next_offset = ?
                 WHERE media_id = ?
                   AND state = 'PENDING'
                   AND next_offset = ?
                   AND expected_size_bytes >= ?
                 """)) {
      long nextOffset = byteOffset + byteLength;
      statement.setLong(1, nextOffset);
      statement.setLong(2, mediaId);
      statement.setLong(3, byteOffset);
      statement.setLong(4, nextOffset);
      if (statement.executeUpdate() != 1) {
        throw new SQLException("Upload progress changed while recording chunk");
      }
    }
    return ChunkReceiptResult.RECORDED;
  }

  /**
   * Reads the receipt for an exact chunk offset using a caller-owned connection.
   *
   * @param connection caller-provided connection
   * @param mediaId media ID
   * @param byteOffset chunk offset
   * @return receipt, if one exists
   * @throws SQLException if lookup fails
   */
  public Optional<ChunkReceipt> findChunkReceipt(
      Connection connection, long mediaId, long byteOffset) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validatePositiveId(mediaId, "Media ID");
    if (byteOffset < 0) {
      throw new IllegalArgumentException("Chunk offset must not be negative");
    }
    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT media_id, byte_offset, byte_length, sha256, created_at_utc
                 FROM MEDIA_UPLOAD_CHUNKS
                 WHERE media_id = ? AND byte_offset = ?
                 """)) {
      statement.setLong(1, mediaId);
      statement.setLong(2, byteOffset);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          return Optional.empty();
        }
        return Optional.of(
            new ChunkReceipt(
                resultSet.getLong("media_id"),
                resultSet.getLong("byte_offset"),
                resultSet.getInt("byte_length"),
                resultSet.getString("sha256"),
                resultSet.getString("created_at_utc")));
      }
    }
  }

  /**
   * Transitions a fully uploaded PENDING row to READY in the caller's transaction.
   *
   * @param connection caller-owned transaction connection
   * @param mediaId media ID
   * @param verifiedSizeBytes verified complete file size
   * @param contentType detected supported media type
   * @param sha256 lowercase SHA-256 digest of the complete file
   * @param completedAtUtc completion timestamp
   * @return true if the row transitioned, false if it was absent or not fully pending
   * @throws SQLException if the update fails
   * @throws IllegalArgumentException if verified metadata is invalid
   */
  public boolean markReady(
      Connection connection,
      long mediaId,
      long verifiedSizeBytes,
      String contentType,
      String sha256,
      Instant completedAtUtc) throws SQLException {
    requireTransaction(connection);
    validatePositiveId(mediaId, "Media ID");
    if (verifiedSizeBytes < 1 || verifiedSizeBytes > MAX_SIZE_BYTES) {
      throw new IllegalArgumentException("Verified media size is invalid");
    }
    if (!"image/jpeg".equals(contentType) && !"image/png".equals(contentType)) {
      throw new IllegalArgumentException("Unsupported media content type");
    }
    validateSha256(sha256);
    Objects.requireNonNull(completedAtUtc, "completedAtUtc");

    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 UPDATE MEDIA
                 SET state = 'READY',
                     size_bytes = ?,
                     content_type = ?,
                     sha256 = ?,
                     completed_at_utc = ?
                 WHERE media_id = ?
                   AND state = 'PENDING'
                   AND expected_size_bytes = ?
                   AND next_offset = expected_size_bytes
                 """)) {
      statement.setLong(1, verifiedSizeBytes);
      statement.setString(2, contentType);
      statement.setString(3, sha256);
      statement.setString(4, completedAtUtc.toString());
      statement.setLong(5, mediaId);
      statement.setLong(6, verifiedSizeBytes);
      return statement.executeUpdate() == 1;
    }
  }

  /**
   * Deletes expired media that has no item-gallery or profile-avatar reference.
   *
   * <p>The caller owns the transaction. Chunk receipts are removed by their
   * {@code ON DELETE CASCADE} foreign key. File deletion is intentionally outside
   * this DAO and must be reconciled by the future storage service.</p>
   *
   * @param connection caller-owned transaction connection
   * @param nowUtc current UTC instant
   * @return number of deleted media rows
   * @throws SQLException if deletion fails
   */
  public int deleteExpiredUnreferenced(Connection connection, Instant nowUtc)
      throws SQLException {
    requireTransaction(connection);
    Objects.requireNonNull(nowUtc, "nowUtc");
    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 DELETE FROM MEDIA
                 WHERE state = 'PENDING'
                   AND julianday(expires_at_utc) <= julianday(?)
                   AND NOT EXISTS (
                       SELECT 1 FROM ITEM_MEDIA
                       WHERE ITEM_MEDIA.media_id = MEDIA.media_id
                   )
                   AND NOT EXISTS (
                       SELECT 1 FROM USERS
                       WHERE USERS.avatar_media_id = MEDIA.media_id
                   )
                 """)) {
      statement.setString(1, nowUtc.toString());
      return statement.executeUpdate();
    }
  }

  /**
   * Deletes one expired PENDING upload only if it remains unreferenced.
   *
   * @param connection caller-owned transaction connection
   * @param mediaId media row to remove
   * @param nowUtc server-side current time
   * @return true if the row was deleted
   * @throws SQLException if deletion fails
   */
  public boolean deleteExpiredUnreferenced(
      Connection connection, long mediaId, Instant nowUtc) throws SQLException {
    requireTransaction(connection);
    validatePositiveId(mediaId, "Media ID");
    Objects.requireNonNull(nowUtc, "nowUtc");
    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 DELETE FROM MEDIA
                 WHERE media_id = ?
                   AND state = 'PENDING'
                   AND julianday(expires_at_utc) <= julianday(?)
                   AND NOT EXISTS (
                       SELECT 1 FROM ITEM_MEDIA
                       WHERE ITEM_MEDIA.media_id = MEDIA.media_id
                   )
                   AND NOT EXISTS (
                       SELECT 1 FROM USERS
                       WHERE USERS.avatar_media_id = MEDIA.media_id
                   )
                 """)) {
      statement.setLong(1, mediaId);
      statement.setString(2, nowUtc.toString());
      return statement.executeUpdate() == 1;
    }
  }

  private static MediaRecord mapMedia(ResultSet resultSet) throws SQLException {
    long size = resultSet.getLong("size_bytes");
    Long nullableSize = resultSet.wasNull() ? null : size;
    return new MediaRecord(
        resultSet.getLong("media_id"),
        resultSet.getString("upload_id"),
        resultSet.getLong("uploaded_by_user_id"),
        resultSet.getString("storage_key"),
        resultSet.getString("state"),
        resultSet.getLong("expected_size_bytes"),
        resultSet.getLong("next_offset"),
        nullableSize,
        resultSet.getString("content_type"),
        resultSet.getString("sha256"),
        resultSet.getString("created_at_utc"),
        resultSet.getString("expires_at_utc"),
        resultSet.getString("completed_at_utc"));
  }

  private static long readGeneratedId(Connection connection, PreparedStatement statement)
      throws SQLException {
    try (ResultSet keys = statement.getGeneratedKeys()) {
      if (keys.next() && keys.getLong(1) > 0) {
        return keys.getLong(1);
      }
    }
    try (Statement fallback = connection.createStatement();
         ResultSet resultSet = fallback.executeQuery("SELECT last_insert_rowid()")) {
      if (resultSet.next() && resultSet.getLong(1) > 0) {
        return resultSet.getLong(1);
      }
    }
    throw new SQLException("SQLite did not return a generated media ID");
  }

  private static void validatePendingArguments(
      String uploadId,
      long ownerId,
      String storageKey,
      long expectedSizeBytes,
      Instant createdAtUtc,
      Instant expiresAtUtc) {
    validateOpaqueId(uploadId, "Upload ID");
    validatePositiveId(ownerId, "Owner ID");
    validateOpaqueId(storageKey, "Storage key");
    if (expectedSizeBytes < 1 || expectedSizeBytes > MAX_SIZE_BYTES) {
      throw new IllegalArgumentException("Expected media size is invalid");
    }
    Objects.requireNonNull(createdAtUtc, "createdAtUtc");
    Objects.requireNonNull(expiresAtUtc, "expiresAtUtc");
    if (!expiresAtUtc.isAfter(createdAtUtc)) {
      throw new IllegalArgumentException("Expiry must be after creation");
    }
  }

  private static void validateSha256(String sha256) {
    if (sha256 == null || !SHA256_PATTERN.matcher(sha256).matches()) {
      throw new IllegalArgumentException("SHA-256 must be 64 lowercase hexadecimal characters");
    }
  }

  private static void validatePositiveId(long id, String label) {
    if (id <= 0) {
      throw new IllegalArgumentException(label + " must be positive");
    }
  }

  private static void requireTransaction(Connection connection) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    if (connection.getAutoCommit()) {
      throw new SQLException("Caller-owned transaction is required");
    }
  }

  /** Stored database representation of one media upload. */
  public record MediaRecord(
      long mediaId,
      String uploadId,
      long uploadedByUserId,
      String storageKey,
      String state,
      long expectedSizeBytes,
      long nextOffset,
      Long sizeBytes,
      String contentType,
      String sha256,
      String createdAtUtc,
      String expiresAtUtc,
      String completedAtUtc) {
  }

  /** Result of recording a chunk receipt. */
  public enum ChunkReceiptResult {
    RECORDED,
    MATCHING_DUPLICATE
  }

  /** Persisted idempotency receipt for one upload chunk. */
  public record ChunkReceipt(
      long mediaId,
      long byteOffset,
      int byteLength,
      String sha256,
      String createdAtUtc) {
  }
}
