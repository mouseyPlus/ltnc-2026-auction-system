package com.auction.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Provides SQLite persistence operations for item-gallery references. */
// CHECKSTYLE.OFF: AbbreviationAsWordInName
public class ItemMediaDAO {

  private static final int MIN_GALLERY_SIZE = 3;
  private static final int MAX_GALLERY_SIZE = 6;

  private final ConnectionProvider connectionProvider;

  /**
   * Creates an item-media DAO with a connection provider.
   *
   * @param connectionProvider source of owned SQLite connections
   */
  public ItemMediaDAO(ConnectionProvider connectionProvider) {
    this.connectionProvider =
        Objects.requireNonNull(connectionProvider, "connectionProvider");
  }

  /**
   * Inserts an ordered gallery in a caller-owned transaction.
   *
   * <p>This method never opens, commits, rolls back, or closes the supplied connection.
   * The caller is responsible for inserting the item and gallery in one transaction
   * and for verifying media ownership and READY state.</p>
   *
   * @param connection caller-owned transaction connection
   * @param itemId persisted item ID
   * @param mediaIds media IDs in gallery order
   * @param coverMediaId selected cover ID
   * @throws SQLException if an insert or database constraint fails
   * @throws IllegalArgumentException if the gallery structure is invalid
   */
  public void insertOrderedGallery(
      Connection connection,
      long itemId,
      List<Long> mediaIds,
      long coverMediaId) throws SQLException {
    requireTransaction(connection);
    validateGallery(itemId, mediaIds, coverMediaId);

    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 INSERT INTO ITEM_MEDIA (item_id, media_id, position, is_cover)
                 VALUES (?, ?, ?, ?)
                 """)) {
      for (int position = 0; position < mediaIds.size(); position++) {
        long mediaId = mediaIds.get(position);
        statement.setLong(1, itemId);
        statement.setLong(2, mediaId);
        statement.setInt(3, position);
        statement.setInt(4, mediaId == coverMediaId ? 1 : 0);
        statement.addBatch();
      }
      statement.executeBatch();
    }
  }

  /**
   * Retrieves an item's gallery ordered by its zero-based position.
   *
   * @param itemId persisted item ID
   * @return ordered gallery, possibly empty
   * @throws SQLException if lookup fails
   */
  public List<GalleryReference> findGallery(long itemId) throws SQLException {
    validatePositiveId(itemId, "Item ID");
    try (Connection connection = connectionProvider.getConnection()) {
      return findGallery(connection, itemId);
    }
  }

  /**
   * Retrieves an item's gallery ordered by its zero-based position.
   *
   * @param connection caller-provided connection
   * @param itemId persisted item ID
   * @return ordered gallery, possibly empty
   * @throws SQLException if lookup fails
   */
  public List<GalleryReference> findGallery(Connection connection, long itemId)
      throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validatePositiveId(itemId, "Item ID");
    try (PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT item_id, media_id, position, is_cover
                 FROM ITEM_MEDIA
                 WHERE item_id = ?
                 ORDER BY position ASC
                 """)) {
      statement.setLong(1, itemId);
      try (ResultSet resultSet = statement.executeQuery()) {
        List<GalleryReference> gallery = new ArrayList<>();
        while (resultSet.next()) {
          gallery.add(mapReference(resultSet));
        }
        return List.copyOf(gallery);
      }
    }
  }

  /**
   * Retrieves an item's cover reference.
   *
   * @param itemId persisted item ID
   * @return cover reference, if assigned
   * @throws SQLException if lookup fails
   */
  public Optional<GalleryReference> findCoverReference(long itemId) throws SQLException {
    validatePositiveId(itemId, "Item ID");
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT item_id, media_id, position, is_cover
                 FROM ITEM_MEDIA
                 WHERE item_id = ? AND is_cover = 1
                 """)) {
      statement.setLong(1, itemId);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next()
            ? Optional.of(mapReference(resultSet))
            : Optional.empty();
      }
    }
  }

  /**
   * Checks whether a media ID is referenced by any item gallery.
   *
   * @param mediaId positive media ID
   * @return true if at least one item references the media
   * @throws SQLException if lookup fails
   */
  public boolean isReferenced(long mediaId) throws SQLException {
    validatePositiveId(mediaId, "Media ID");
    try (Connection connection = connectionProvider.getConnection()) {
      return isReferenced(connection, mediaId);
    }
  }

  /**
   * Checks whether a media ID is referenced by any item gallery.
   *
   * @param connection caller-provided connection
   * @param mediaId positive media ID
   * @return true if at least one item references the media
   * @throws SQLException if lookup fails
   */
  public boolean isReferenced(Connection connection, long mediaId) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    validatePositiveId(mediaId, "Media ID");
    try (PreparedStatement statement =
             connection.prepareStatement(
                 "SELECT 1 FROM ITEM_MEDIA WHERE media_id = ? LIMIT 1")) {
      statement.setLong(1, mediaId);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next();
      }
    }
  }

  /**
   * Checks whether a media file is attached to an item returned by the public auction list.
   *
   * <p>The public auction list is backed by all persisted AUCTIONS rows and does not filter
   * lifecycle status or item activity, so this query intentionally uses the same visibility
   * boundary: any auction row for an attached item.</p>
   *
   * @param mediaId positive media ID
   * @return true if the media is attached to an item with a listed auction
   * @throws SQLException if lookup fails
   */
  public boolean isAttachedToPublicAuction(long mediaId) throws SQLException {
    validatePositiveId(mediaId, "Media ID");
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT 1
                 FROM ITEM_MEDIA
                 JOIN AUCTIONS ON AUCTIONS.item_id = ITEM_MEDIA.item_id
                 WHERE ITEM_MEDIA.media_id = ?
                 LIMIT 1
                 """)) {
      statement.setLong(1, mediaId);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next();
      }
    }
  }

  /**
   * Checks whether an item is visible through the public auction list.
   *
   * @param itemId positive item ID
   * @return true if the item has an auction row returned by the public list
   * @throws SQLException if lookup fails
   */
  public boolean isItemVisibleThroughPublicAuctions(long itemId) throws SQLException {
    validatePositiveId(itemId, "Item ID");
    try (Connection connection = connectionProvider.getConnection();
         PreparedStatement statement =
             connection.prepareStatement(
                 """
                 SELECT 1
                 FROM AUCTIONS
                 WHERE item_id = ?
                 LIMIT 1
                 """)) {
      statement.setLong(1, itemId);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next();
      }
    }
  }

  private static GalleryReference mapReference(ResultSet resultSet) throws SQLException {
    return new GalleryReference(
        resultSet.getLong("item_id"),
        resultSet.getLong("media_id"),
        resultSet.getInt("position"),
        resultSet.getInt("is_cover") == 1);
  }

  private static void validateGallery(
      long itemId, List<Long> mediaIds, long coverMediaId) {
    validatePositiveId(itemId, "Item ID");
    Objects.requireNonNull(mediaIds, "mediaIds");
    if (mediaIds.size() < MIN_GALLERY_SIZE || mediaIds.size() > MAX_GALLERY_SIZE) {
      throw new IllegalArgumentException("Gallery must contain between 3 and 6 media IDs");
    }
    Set<Long> uniqueIds = new HashSet<>();
    for (Long mediaId : mediaIds) {
      if (mediaId == null || mediaId <= 0) {
        throw new IllegalArgumentException("Media IDs must be positive");
      }
      if (!uniqueIds.add(mediaId)) {
        throw new IllegalArgumentException("Gallery media IDs must be unique");
      }
    }
    validatePositiveId(coverMediaId, "Cover media ID");
    if (!uniqueIds.contains(coverMediaId)) {
      throw new IllegalArgumentException("Cover media ID must belong to the gallery");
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

  /** One item-gallery relationship. */
  public record GalleryReference(
      long itemId,
      long mediaId,
      int position,
      boolean cover) {
  }
}
