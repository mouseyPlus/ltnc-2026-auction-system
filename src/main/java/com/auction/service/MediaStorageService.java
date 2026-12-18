package com.auction.service;

import com.auction.database.ConnectionProvider;
import com.auction.database.ItemDAO;
import com.auction.database.ItemMediaDAO;
import com.auction.database.MediaDAO;
import com.auction.database.MediaDAO.ChunkReceipt;
import com.auction.database.MediaDAO.ChunkReceiptResult;
import com.auction.database.MediaDAO.MediaRecord;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.event.IIOReadWarningListener;
import javax.imageio.stream.ImageInputStream;

/**
 * Stores image uploads using server-generated paths and coordinates durable file writes
 * with media metadata transactions.
 */
public final class MediaStorageService implements AutoCloseable {

  public static final int MAX_IMAGE_WIDTH = 8_000;
  public static final int MAX_IMAGE_HEIGHT = 8_000;
  public static final long MAX_IMAGE_PIXELS = 20_000_000L;

  private static final Duration UPLOAD_LIFETIME = Duration.ofHours(24);
  private static final Logger LOGGER =
      Logger.getLogger(MediaStorageService.class.getName());
  private static final int LOCK_STRIPES = 64;
  private static final ReentrantLock[] UPLOAD_LOCKS = createLocks();

  private final MediaDAO mediaDao;
  private final ItemDAO itemDao;
  private final ItemMediaDAO itemMediaDao;
  private final ConnectionProvider connectionProvider;
  private final Path storageRoot;
  private final Path stagingDirectory;
  private final Path objectsDirectory;
  private final Object cleanupLifecycleMonitor = new Object();
  private ScheduledExecutorService cleanupExecutor;
  private volatile boolean closed;
  private int activeCleanupRuns;

  /**
   * Creates storage directories under the injected root.
   *
   * @param mediaDao media metadata DAO
   * @param connectionProvider provider used for caller-owned DAO transactions
   * @param storageRoot configured private storage root
   * @throws IOException if the root cannot be initialized safely
   */
  public MediaStorageService(
      MediaDAO mediaDao, ConnectionProvider connectionProvider, Path storageRoot)
      throws IOException {
    this.mediaDao = Objects.requireNonNull(mediaDao, "mediaDao");
    this.connectionProvider =
        Objects.requireNonNull(connectionProvider, "connectionProvider");
    this.itemDao = new ItemDAO(connectionProvider);
    this.itemMediaDao = new ItemMediaDAO(connectionProvider);
    Objects.requireNonNull(storageRoot, "storageRoot");

    Files.createDirectories(storageRoot.toAbsolutePath().normalize());
    this.storageRoot = storageRoot.toAbsolutePath().normalize().toRealPath();
    this.stagingDirectory = createStorageDirectory("staging");
    this.objectsDirectory = createStorageDirectory("objects");
  }

  /**
   * Starts an upload for the authenticated user and creates its private staging file.
   *
   * @param authenticatedUserId trusted user ID from the authenticated session
   * @param expectedSizeBytes declared image size
   * @return server-generated upload identifiers and initial progress
   * @throws SQLException if the owner or media row cannot be persisted
   * @throws IOException if the staging file cannot be created
   */
  public UploadSession startUpload(long authenticatedUserId, long expectedSizeBytes)
      throws SQLException, IOException {
    if (authenticatedUserId <= 0) {
      throw new IllegalArgumentException("Authenticated user ID must be positive");
    }
    if (expectedSizeBytes < 1 || expectedSizeBytes > MediaDAO.MAX_SIZE_BYTES) {
      throw new IllegalArgumentException("Expected media size is invalid");
    }

    String uploadId = UUID.randomUUID().toString();
    String storageKey = UUID.randomUUID().toString();
    Path stagingFile = stagingPath(uploadId);
    ReentrantLock lock = lockFor(uploadId);
    lock.lock();
    try {
      boolean fileCreated = false;
      try {
        try (FileChannel channel =
            FileChannel.open(
                stagingFile,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS)) {
          fileCreated = true;
          channel.force(true);
        }
        Instant createdAt = Instant.now();
        long mediaId =
            mediaDao.createPending(
                uploadId,
                authenticatedUserId,
                storageKey,
                expectedSizeBytes,
                createdAt,
                createdAt.plus(UPLOAD_LIFETIME));
        return new UploadSession(mediaId, uploadId, expectedSizeBytes, 0);
      } catch (SQLException | IOException | RuntimeException failure) {
        if (fileCreated) {
          try {
            Files.deleteIfExists(stagingFile);
          } catch (IOException cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
          }
        }
        throw failure;
      }
    } finally {
      lock.unlock();
    }
  }

  /**
   * Appends one raw chunk after forcing it to disk, then commits its receipt and progress.
   *
   * @param authenticatedUserId trusted user ID from the authenticated session
   * @param uploadId opaque server-generated upload ID
   * @param byteOffset required offset or an exact acknowledged retry
   * @param bytes raw uploaded bytes
   * @return committed upload progress
   * @throws SQLException if metadata transaction or ownership validation fails
   * @throws IOException if the staging file cannot be safely written or verified
   */
  public ChunkProgress appendChunk(
      long authenticatedUserId, String uploadId, long byteOffset, byte[] bytes)
      throws SQLException, IOException {
    validateUserId(authenticatedUserId);
    validateUploadId(uploadId);
    Objects.requireNonNull(bytes, "bytes");
    if (bytes.length == 0 || bytes.length > MediaDAO.MAX_CHUNK_BYTES) {
      throw new IllegalArgumentException("Chunk size must be between 1 and 24576 bytes");
    }
    if (byteOffset < 0) {
      throw new IllegalArgumentException("Chunk offset must not be negative");
    }

    ReentrantLock lock = lockFor(uploadId);
    lock.lock();
    try {
      String chunkHash = sha256(bytes);
      try (Connection connection = connectionProvider.getConnection()) {
        connection.setAutoCommit(false);
        MediaRecord media =
            requireOwnedPending(connection, authenticatedUserId, uploadId);
        ensureNotExpired(media, Instant.now());
        Path stagingFile = stagingPath(media.uploadId());
        ensureCommittedStagingFile(stagingFile, media.nextOffset());

        if (byteOffset < media.nextOffset()) {
          ChunkReceipt receipt =
              mediaDao.findChunkReceipt(connection, media.mediaId(), byteOffset)
                  .orElseThrow(
                      () -> new IllegalArgumentException("No acknowledged chunk at this offset"));
          if (receipt.byteLength() != bytes.length || !receipt.sha256().equals(chunkHash)) {
            throw new MediaUploadConflictException("Chunk retry conflicts with its receipt");
          }
          String storedHash =
              sha256Range(stagingFile, byteOffset, receipt.byteLength());
          if (!receipt.sha256().equals(storedHash)) {
            throw new IOException("Acknowledged chunk bytes do not match the staging file");
          }
          connection.rollback();
          return new ChunkProgress(uploadId, media.nextOffset());
        }
        if (byteOffset != media.nextOffset()) {
          throw new IllegalArgumentException("Chunk offset must equal the committed next offset");
        }
        if (byteOffset + bytes.length > media.expectedSizeBytes()) {
          throw new IllegalArgumentException("Chunk exceeds the declared upload size");
        }

        boolean writeAttempted = false;
        try {
          writeAttempted = true;
          writeChunk(stagingFile, byteOffset, bytes);
          ensureNotExpired(media, Instant.now());
          ChunkReceiptResult result =
              mediaDao.recordChunkAndAdvance(
                  connection,
                  media.mediaId(),
                  byteOffset,
                  bytes.length,
                  chunkHash,
                  Instant.now());
          if (result != ChunkReceiptResult.RECORDED) {
            throw new SQLException("Chunk receipt already exists at the next offset");
          }
          connection.commit();
          return new ChunkProgress(uploadId, byteOffset + bytes.length);
        } catch (SQLException | IOException | RuntimeException failure) {
          rollback(connection, failure);
          if (writeAttempted) {
            restoreStagingAfterFailure(
                media, stagingFile, byteOffset, bytes.length, failure);
          }
          throw failure;
        }
      }
    } finally {
      lock.unlock();
    }
  }

  /**
   * Validates a complete image, installs its opaque final object, and then marks it READY.
   *
   * @param authenticatedUserId trusted user ID from the authenticated session
   * @param uploadId opaque server-generated upload ID
   * @return verified media metadata
   * @throws SQLException if the READY transition cannot be committed
   * @throws IOException if the upload is incomplete, unsafe, or not a valid supported image
   */
  public CompletedMedia completeUpload(long authenticatedUserId, String uploadId)
      throws SQLException, IOException {
    validateUserId(authenticatedUserId);
    validateUploadId(uploadId);
    ReentrantLock lock = lockFor(uploadId);
    lock.lock();
    try {
      MediaRecord media = requireOwnedMedia(authenticatedUserId, uploadId);
      if ("READY".equals(media.state())) {
        return completedReadyMedia(media);
      }
      if (!"PENDING".equals(media.state())) {
        throw new IllegalStateException("Media upload is not pending");
      }
      ensureNotExpired(media, Instant.now());
      if (media.nextOffset() != media.expectedSizeBytes()) {
        throw new IllegalStateException("Media upload is incomplete");
      }

      Path stagingFile = stagingPath(media.uploadId());
      Path finalFile = objectPath(media.storageKey());
      VerifiedImage verified;
      if (Files.exists(finalFile, LinkOption.NOFOLLOW_LINKS)) {
        verified = verifyImage(finalFile, media.expectedSizeBytes());
        if (Files.exists(stagingFile, LinkOption.NOFOLLOW_LINKS)) {
          VerifiedImage staged = verifyImage(stagingFile, media.expectedSizeBytes());
          if (!staged.sha256().equals(verified.sha256())) {
            throw new IOException("Staging and completed media files differ");
          }
        }
      } else {
        ensureCommittedStagingFile(stagingFile, media.nextOffset());
        verifyImage(stagingFile, media.expectedSizeBytes());
        moveToFinal(stagingFile, finalFile);
        verified = verifyImage(finalFile, media.expectedSizeBytes());
      }

      if (Files.exists(stagingFile, LinkOption.NOFOLLOW_LINKS)) {
        Files.delete(stagingFile);
      }
      markReady(media, authenticatedUserId, verified);
      return new CompletedMedia(
          media.mediaId(),
          media.uploadId(),
          verified.sizeBytes(),
          verified.contentType(),
          verified.sha256());
    } finally {
      lock.unlock();
    }
  }

  /**
   * Verifies that a media object exists, is READY, and belongs to the authenticated user.
   *
   * @param authenticatedUserId trusted user ID from the authenticated session
   * @param mediaId target media ID
   * @throws SQLException if metadata cannot be read
   */
  public void requireOwnedReadyMedia(long authenticatedUserId, long mediaId)
      throws SQLException {
    validateUserId(authenticatedUserId);
    if (mediaId <= 0) {
      throw new IllegalArgumentException("Media ID must be positive");
    }
    MediaRecord media = mediaDao.findById(mediaId).orElseThrow(UnknownMediaException::new);
    if (media.uploadedByUserId() != authenticatedUserId) {
      throw new SecurityException("Media belongs to another user");
    }
    if (!"READY".equals(media.state())) {
      throw new IllegalStateException("Media upload is not ready");
    }
  }

  /**
   * Returns verified metadata for an Avatar owned by the authenticated user.
   *
   * <p>Only READY media with complete and valid metadata can be returned.
   * Metadata belonging to another user is never exposed.</p>
   *
   * @param authenticatedUserId trusted ID from the authenticated session
   * @param mediaId Avatar media ID
   * @return metadata required by the client to download and verify the Avatar
   * @throws SQLException if media metadata cannot be read
   */
  public ReadyMediaMetadata getOwnedReadyMediaMetadata(
      long authenticatedUserId, long mediaId) throws SQLException {

    validateUserId(authenticatedUserId);

    if (mediaId <= 0) {
      throw new IllegalArgumentException("Media ID must be positive");
    }

    MediaRecord media =
        mediaDao.findById(mediaId).orElseThrow(UnknownMediaException::new);

    if (media.uploadedByUserId() != authenticatedUserId) {
      throw new SecurityException("Media belongs to another user");
    }

    if (!"READY".equals(media.state())) {
      throw new IllegalStateException("Media upload is not ready");
    }

    Long sizeBytes = media.sizeBytes();

    if (sizeBytes == null
        || sizeBytes < 1
        || sizeBytes > MediaDAO.MAX_SIZE_BYTES
        || sizeBytes != media.expectedSizeBytes()
        || !isSupportedContentType(media.contentType())
        || !isSha256(media.sha256())) {
      throw new IllegalStateException("Avatar media metadata is inconsistent");
    }

    return new ReadyMediaMetadata(
        media.mediaId(),
        sizeBytes,
        media.contentType(),
        media.sha256());
  }

  /**
   * Lists authorized READY media attached to an item in gallery-position order.
   *
   * @param itemId item whose gallery is requested
   * @param requestingUserId authenticated user ID, or null for a public request
   * @param requestingRole authenticated role, or null for a public request
   * @return authorized READY gallery entries
   * @throws SQLException if media metadata cannot be read
   */
  public List<GalleryMedia> getItemGallery(
      long itemId, Long requestingUserId, String requestingRole) throws SQLException {
    if (itemId <= 0) {
      throw new IllegalArgumentException("Item ID must be positive");
    }
    var item = itemDao.findById(itemId).orElseThrow(UnknownMediaException::new);
    boolean authorizedForItem =
        "ADMIN".equalsIgnoreCase(requestingRole)
            || (requestingUserId != null && requestingUserId.equals(item.getOwnerId()))
            || itemMediaDao.isItemVisibleThroughPublicAuctions(itemId);
    if (!authorizedForItem) {
      throw new UnknownMediaException();
    }

    List<GalleryMedia> gallery = new ArrayList<>();
    for (ItemMediaDAO.GalleryReference reference : itemMediaDao.findGallery(itemId)) {
      MediaRecord media = mediaDao.findById(reference.mediaId()).orElse(null);
      if (media == null || !canReadMedia(media, requestingUserId, requestingRole)) {
        continue;
      }
      gallery.add(
          new GalleryMedia(
              media.mediaId(),
              reference.position(),
              reference.cover(),
              media.contentType(),
              media.sizeBytes(),
              media.sha256()));
    }
    return List.copyOf(gallery);
  }

  /**
   * Reads no more than one fixed-size chunk from authorized READY media.
   *
   * @param mediaId media identifier
   * @param offset requested byte offset
   * @param requestingUserId authenticated user ID, or null for a public request
   * @param requestingRole authenticated role, or null for a public request
   * @return chunk progress and bytes
   * @throws SQLException if metadata cannot be read
   * @throws IOException if the managed media object is missing or inconsistent
   */
  public MediaDownloadChunk readMediaChunk(
      long mediaId, long offset, Long requestingUserId, String requestingRole)
      throws SQLException, IOException {
    if (mediaId <= 0) {
      throw new IllegalArgumentException("Media ID must be positive");
    }
    if (offset < 0) {
      throw new IllegalArgumentException("Media offset must not be negative");
    }
    MediaRecord media = mediaDao.findById(mediaId).orElseThrow(UnknownMediaException::new);
    if (!canReadMedia(media, requestingUserId, requestingRole)) {
      throw new UnknownMediaException();
    }

    long sizeBytes = media.sizeBytes() == null ? -1 : media.sizeBytes();
    if (sizeBytes < 1
        || sizeBytes > MediaDAO.MAX_SIZE_BYTES
        || media.expectedSizeBytes() != sizeBytes
        || !isSupportedContentType(media.contentType())
        || !isSha256(media.sha256())) {
      throw new IOException("Media metadata is inconsistent");
    }
    if (offset >= sizeBytes) {
      throw new IllegalArgumentException("Media offset is outside the stored file");
    }

    Path object = objectPath(media.storageKey());
    if (!isRegularFileWithoutFollowingLinks(object) || Files.size(object) != sizeBytes) {
      throw new IOException("Stored media object is missing or inconsistent");
    }
    int chunkLength = (int) Math.min(MediaDAO.MAX_CHUNK_BYTES, sizeBytes - offset);
    byte[] data = new byte[chunkLength];
    try (FileChannel channel =
        FileChannel.open(object, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
      channel.position(offset);
      ByteBuffer buffer = ByteBuffer.wrap(data);
      while (buffer.hasRemaining()) {
        if (channel.read(buffer) < 0) {
          throw new IOException("Stored media object ended before its declared size");
        }
      }
    }
    return new MediaDownloadChunk(mediaId, offset, offset + chunkLength, data);
  }

  private boolean canReadMedia(
      MediaRecord media, Long requestingUserId, String requestingRole) throws SQLException {
    if (!"READY".equals(media.state())
        || media.sizeBytes() == null
        || media.expectedSizeBytes() != media.sizeBytes()) {
      return false;
    }
    if ("ADMIN".equalsIgnoreCase(requestingRole)) {
      return true;
    }
    if (requestingUserId != null && requestingUserId == media.uploadedByUserId()) {
      return true;
    }
    return itemMediaDao.isAttachedToPublicAuction(media.mediaId());
  }

  /**
   * Reconciles pending database rows with staging and completed files.
   *
   * <p>The database offset is authoritative. Extra staging bytes are truncated and forced;
   * missing committed bytes are left pending. Valid final files left by a crash between the
   * filesystem move and READY commit are revalidated before the row is transitioned.
   * This method must run before the server accepts new uploads, so orphan-file cleanup
   * cannot race with upload initialization.</p>
   *
   * @return counts and unresolved upload IDs, without exposing filesystem paths
   * @throws SQLException if pending metadata cannot be read or reconciled
   * @throws IOException if a staging file cannot be safely reconciled
   */
  public RecoveryReport recover() throws SQLException, IOException {
    int reconciled = 0;
    int truncated = 0;
    int incomplete = 0;
    List<RecoveryIssue> issues = new ArrayList<>();

    CleanupReport expiredCleanup = cleanupExpiredUploads();
    issues.addAll(expiredCleanup.issues());

    for (MediaRecord listed : mediaDao.findPending()) {
      ReentrantLock lock = lockFor(listed.uploadId());
      lock.lock();
      try {
        MediaRecord media =
            mediaDao.findById(listed.mediaId()).orElse(null);
        if (media == null || !"PENDING".equals(media.state())) {
          continue;
        }
        Instant now = Instant.now();
        if (isExpired(media, now)) {
          deleteExpiredUploadLocked(media, now, issues);
          continue;
        }
        Path stagingFile = stagingPath(media.uploadId());
        Path finalFile = objectPath(media.storageKey());
        boolean hasStaging = Files.exists(stagingFile, LinkOption.NOFOLLOW_LINKS);
        boolean hasFinal = Files.exists(finalFile, LinkOption.NOFOLLOW_LINKS);

        boolean stagingUsable = hasStaging;
        if (hasStaging) {
          if (!isRegularFileWithoutFollowingLinks(stagingFile)) {
            issues.add(new RecoveryIssue(media.uploadId(), "Staging file is not a regular file"));
            stagingUsable = false;
          } else {
            long stagingSize = Files.size(stagingFile);
            if (stagingSize > media.nextOffset()) {
              truncateFile(stagingFile, media.nextOffset());
              truncated++;
            } else if (stagingSize < media.nextOffset()) {
              issues.add(
                  new RecoveryIssue(media.uploadId(), "Committed staging bytes are missing"));
              stagingUsable = false;
            }
          }
        }

        if (hasFinal) {
          if (media.nextOffset() != media.expectedSizeBytes()) {
            issues.add(
                new RecoveryIssue(media.uploadId(), "Final file exists for an incomplete upload"));
            continue;
          }
          VerifiedImage verified;
          try {
            verified = verifyImage(finalFile, media.expectedSizeBytes());
          } catch (IOException invalidFinal) {
            issues.add(new RecoveryIssue(media.uploadId(), "Final file failed image validation"));
            continue;
          }
          if (hasStaging) {
            if (!stagingUsable) {
              issues.add(
                  new RecoveryIssue(
                      media.uploadId(), "Final and staging files are not consistently available"));
              continue;
            }
            VerifiedImage staged;
            try {
              staged = verifyImage(stagingFile, media.expectedSizeBytes());
            } catch (IOException invalidStaging) {
              issues.add(
                  new RecoveryIssue(
                      media.uploadId(), "Final file is valid but staging file is inconsistent"));
              continue;
            }
            if (!staged.sha256().equals(verified.sha256())) {
              issues.add(
                  new RecoveryIssue(
                      media.uploadId(), "Final and staging file checksums do not match"));
              continue;
            }
          }
          try {
            markReady(media, media.uploadedByUserId(), verified);
          } catch (ExpiredMediaUploadException expired) {
            deleteExpiredUploadLocked(media, Instant.now(), issues);
            continue;
          }
          reconciled++;
          deleteStagingAfterRecovery(
              stagingFile, stagingUsable, media.uploadId(), issues);
          continue;
        }

        if (!hasStaging) {
          issues.add(new RecoveryIssue(media.uploadId(), "Staging file is missing"));
          continue;
        }
        if (!stagingUsable) {
          continue;
        }
        if (media.nextOffset() != media.expectedSizeBytes()) {
          incomplete++;
          continue;
        }

        try {
          verifyImage(stagingFile, media.expectedSizeBytes());
          moveToFinal(stagingFile, finalFile);
          VerifiedImage verified = verifyImage(finalFile, media.expectedSizeBytes());
          try {
            markReady(media, media.uploadedByUserId(), verified);
          } catch (ExpiredMediaUploadException expired) {
            deleteExpiredUploadLocked(media, Instant.now(), issues);
            continue;
          }
          reconciled++;
        } catch (IOException invalidOrUnavailable) {
          issues.add(
              new RecoveryIssue(media.uploadId(), "Completed upload could not be reconciled"));
        }
      } finally {
        lock.unlock();
      }
    }
    OrphanCleanupCounts orphanCounts = deleteConfirmedOrphanFiles(issues);
    return new RecoveryReport(
        reconciled,
        truncated,
        incomplete,
        expiredCleanup.orphanStagingFilesDeleted() + orphanCounts.stagingFilesDeleted(),
        issues);
  }

  /**
   * Removes expired, unreferenced PENDING uploads and retries deletion of orphaned files.
   *
   * @return counts and unresolved cleanup issues
   * @throws SQLException if expired upload metadata cannot be enumerated
   * @throws IOException if a storage directory cannot be enumerated
   */
  public CleanupReport cleanupExpiredUploads() throws SQLException, IOException {
    beginCleanupRun();
    try {
      Instant now = Instant.now();
      List<RecoveryIssue> issues = new ArrayList<>();
      int expiredUploadsDeleted = 0;
      for (MediaRecord media : mediaDao.findExpiredPending(now)) {
        ReentrantLock lock = lockFor(media.uploadId());
        lock.lock();
        try {
          if (deleteExpiredUploadLocked(media, now, issues)) {
            expiredUploadsDeleted++;
          }
        } finally {
          lock.unlock();
        }
      }

      OrphanCleanupCounts orphanCounts = deleteConfirmedOrphanFiles(issues);
      return new CleanupReport(
          expiredUploadsDeleted,
          orphanCounts.stagingFilesDeleted(),
          orphanCounts.objectFilesDeleted(),
          issues);
    } finally {
      endCleanupRun();
    }
  }

  /**
   * Starts periodic cleanup. Each run isolates failures so later scheduled runs continue.
   *
   * @param interval positive delay between cleanup runs
   */
  public synchronized void startPeriodicCleanup(Duration interval) {
    Objects.requireNonNull(interval, "interval");
    if (interval.isZero() || interval.isNegative()) {
      throw new IllegalArgumentException("Cleanup interval must be positive");
    }
    if (closed) {
      throw new IllegalStateException("Media storage service is closed");
    }
    if (cleanupExecutor != null) {
      return;
    }
    long intervalNanos;
    try {
      intervalNanos = interval.toNanos();
    } catch (ArithmeticException tooLarge) {
      throw new IllegalArgumentException("Cleanup interval is too large", tooLarge);
    }
    cleanupExecutor = Executors.newSingleThreadScheduledExecutor(task -> {
      Thread thread = new Thread(task, "media-expired-upload-cleanup");
      thread.setDaemon(true);
      return thread;
    });
    cleanupExecutor.scheduleWithFixedDelay(
        this::runScheduledCleanup, intervalNanos, intervalNanos, TimeUnit.NANOSECONDS);
  }

  @Override
  public synchronized void close() {
    closed = true;
    ScheduledExecutorService executor = cleanupExecutor;
    boolean interrupted = Thread.interrupted();
    try {
      if (executor != null) {
        executor.shutdown();
        while (!executor.isTerminated()) {
          try {
            executor.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
          } catch (InterruptedException interruption) {
            interrupted = true;
          }
        }
      }

      synchronized (cleanupLifecycleMonitor) {
        while (activeCleanupRuns > 0) {
          try {
            cleanupLifecycleMonitor.wait();
          } catch (InterruptedException interruption) {
            interrupted = true;
          }
        }
      }

      if (executor != null && executor.isTerminated()) {
        cleanupExecutor = null;
      }
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private void beginCleanupRun() {
    synchronized (cleanupLifecycleMonitor) {
      if (closed) {
        throw new IllegalStateException("Media storage service is closed");
      }
      activeCleanupRuns++;
    }
  }

  private void endCleanupRun() {
    synchronized (cleanupLifecycleMonitor) {
      activeCleanupRuns--;
      cleanupLifecycleMonitor.notifyAll();
    }
  }

  private void runScheduledCleanup() {
    try {
      CleanupReport report = cleanupExpiredUploads();
      if (!report.issues().isEmpty()) {
        LOGGER.log(
            Level.WARNING,
            "Media cleanup left {0} item(s) unresolved",
            report.issues().size());
      }
    } catch (SQLException | IOException | RuntimeException failure) {
      LOGGER.log(Level.SEVERE, "Periodic media cleanup failed; a later run will retry", failure);
    }
  }

  private OrphanCleanupCounts deleteConfirmedOrphanFiles(List<RecoveryIssue> issues)
      throws IOException {
    int deletedStaging = deleteConfirmedOrphanStagingFiles(issues);
    int deletedObjects = deleteConfirmedOrphanObjects(issues);
    return new OrphanCleanupCounts(deletedStaging, deletedObjects);
  }

  private int deleteConfirmedOrphanStagingFiles(List<RecoveryIssue> issues) throws IOException {
    int deleted = 0;
    try (var entries = Files.newDirectoryStream(stagingDirectory)) {
      for (Path entry : entries) {
        String fileName = entry.getFileName().toString();
        if (!fileName.endsWith(".part")) {
          continue;
        }
        String uploadId = fileName.substring(0, fileName.length() - ".part".length());
        if (!isCanonicalUuid(uploadId) || !isRegularFileWithoutFollowingLinks(entry)) {
          continue;
        }
        ReentrantLock lock = lockFor(uploadId);
        lock.lock();
        try {
          try {
            if (mediaDao.findByUploadId(uploadId).isPresent()) {
              continue;
            }
          } catch (SQLException lookupFailure) {
            issues.add(new RecoveryIssue(uploadId, "Staging file ownership could not be checked"));
            continue;
          }
          try {
            if (Files.deleteIfExists(entry)) {
              deleted++;
            }
          } catch (IOException deletionFailure) {
            issues.add(
                new RecoveryIssue(uploadId, "Confirmed orphan staging file could not be deleted"));
          }
        } finally {
          lock.unlock();
        }
      }
    }
    return deleted;
  }

  private int deleteConfirmedOrphanObjects(List<RecoveryIssue> issues) throws IOException {
    int deleted = 0;
    try (var entries = Files.newDirectoryStream(objectsDirectory)) {
      for (Path entry : entries) {
        String fileName = entry.getFileName().toString();
        if (!fileName.endsWith(".media")) {
          continue;
        }
        String storageKey = fileName.substring(0, fileName.length() - ".media".length());
        if (!isCanonicalUuid(storageKey) || !isRegularFileWithoutFollowingLinks(entry)) {
          continue;
        }
        try {
          if (mediaDao.hasStorageKey(storageKey)) {
            continue;
          }
        } catch (SQLException lookupFailure) {
          issues.add(new RecoveryIssue(storageKey, "Object file ownership could not be checked"));
          continue;
        }
        try {
          if (Files.deleteIfExists(entry)) {
            deleted++;
          }
        } catch (IOException deletionFailure) {
          issues.add(
              new RecoveryIssue(storageKey, "Confirmed orphan object file could not be deleted"));
        }
      }
    }
    return deleted;
  }

  private boolean deleteExpiredUploadLocked(
      MediaRecord candidate, Instant now, List<RecoveryIssue> issues) {
    MediaRecord expired;
    try (Connection connection = connectionProvider.getConnection()) {
      connection.setAutoCommit(false);
      try {
        expired = mediaDao.findById(connection, candidate.mediaId()).orElse(null);
        if (expired == null
            || !"PENDING".equals(expired.state())
            || !isExpired(expired, now)
            || !mediaDao.deleteExpiredUnreferenced(connection, expired.mediaId(), now)) {
          connection.rollback();
          return false;
        }
        connection.commit();
      } catch (SQLException | RuntimeException failure) {
        rollback(connection, failure);
        throw failure;
      }
    } catch (SQLException | RuntimeException failure) {
      issues.add(
          new RecoveryIssue(candidate.uploadId(), "Expired upload metadata could not be removed"));
      LOGGER.log(Level.WARNING, "Could not remove expired media upload metadata", failure);
      return false;
    }

    try {
      deleteExpiredFile(stagingPath(expired.uploadId()), expired.uploadId(), issues);
    } catch (IOException unsafePath) {
      issues.add(
          new RecoveryIssue(expired.uploadId(), "Expired staging path could not be resolved"));
    }
    try {
      deleteExpiredFile(objectPath(expired.storageKey()), expired.uploadId(), issues);
    } catch (IOException unsafePath) {
      issues.add(
          new RecoveryIssue(expired.uploadId(), "Expired object path could not be resolved"));
    }
    return true;
  }

  private void deleteExpiredFile(Path file, String uploadId, List<RecoveryIssue> issues) {
    try {
      Files.deleteIfExists(file);
    } catch (IOException deletionFailure) {
      issues.add(new RecoveryIssue(uploadId, "Expired upload file could not be deleted"));
      LOGGER.log(Level.WARNING, "Could not remove an expired media file", deletionFailure);
    }
  }

  private void markReady(
      MediaRecord original, long ownerId, VerifiedImage verified) throws SQLException {
    try (Connection connection = connectionProvider.getConnection()) {
      connection.setAutoCommit(false);
      try {
        MediaRecord current =
            mediaDao.findById(connection, original.mediaId())
                .orElseThrow(() -> new SQLException("Media upload no longer exists"));
        if (current.uploadedByUserId() != ownerId
            || !"PENDING".equals(current.state())
            || current.expectedSizeBytes() != verified.sizeBytes()
            || current.nextOffset() != current.expectedSizeBytes()) {
          throw new SQLException("Media upload changed before completion");
        }
        ensureNotExpired(current, Instant.now());
        if (!mediaDao.markReady(
            connection,
            current.mediaId(),
            verified.sizeBytes(),
            verified.contentType(),
            verified.sha256(),
            Instant.now())) {
          throw new SQLException("Media upload could not transition to READY");
        }
        connection.commit();
      } catch (SQLException | RuntimeException failure) {
        rollback(connection, failure);
        throw failure;
      }
    }
  }

  private CompletedMedia completedReadyMedia(MediaRecord media) throws SQLException, IOException {
    if (media.sizeBytes() == null
        || media.sizeBytes() != media.expectedSizeBytes()
        || media.nextOffset() != media.expectedSizeBytes()
        || media.completedAtUtc() == null
        || !isSupportedContentType(media.contentType())
        || !isSha256(media.sha256())) {
      throw new IllegalStateException("Completed media metadata is inconsistent");
    }

    Path finalFile = objectPath(media.storageKey());
    if (!isRegularFileWithoutFollowingLinks(finalFile)
        || Files.size(finalFile) != media.sizeBytes()
        || !media.sha256().equals(sha256File(finalFile))) {
      throw new IOException("Completed media object is missing or inconsistent");
    }
    return new CompletedMedia(
        media.mediaId(),
        media.uploadId(),
        media.sizeBytes(),
        media.contentType(),
        media.sha256());
  }

  private static boolean isSupportedContentType(String contentType) {
    return "image/jpeg".equals(contentType) || "image/png".equals(contentType);
  }

  private static boolean isSha256(String value) {
    return value != null && value.matches("[0-9a-f]{64}");
  }

  private static boolean isExpired(MediaRecord media, Instant now) throws SQLException {
    try {
      return !now.isBefore(Instant.parse(media.expiresAtUtc()));
    } catch (DateTimeParseException invalidExpiry) {
      throw new SQLException("Media upload has an invalid expiry timestamp", invalidExpiry);
    }
  }

  private static void ensureNotExpired(MediaRecord media, Instant now) throws SQLException {
    if (isExpired(media, now)) {
      throw new ExpiredMediaUploadException();
    }
  }

  private MediaRecord requireOwnedMedia(long ownerId, String uploadId) throws SQLException {
    MediaRecord media =
        mediaDao.findByUploadId(uploadId)
            .orElseThrow(() -> new UnknownMediaUploadException());
    if (media.uploadedByUserId() != ownerId) {
      throw new SecurityException("Media upload belongs to another user");
    }
    return media;
  }

  private MediaRecord requireOwnedPending(
      Connection connection, long ownerId, String uploadId) throws SQLException {
    MediaRecord media =
        mediaDao.findByUploadId(connection, uploadId)
            .orElseThrow(() -> new UnknownMediaUploadException());
    if (media.uploadedByUserId() != ownerId) {
      throw new SecurityException("Media upload belongs to another user");
    }
    if (!"PENDING".equals(media.state())) {
      throw new IllegalStateException("Media upload is not pending");
    }
    return media;
  }

  private void ensureCommittedStagingFile(Path stagingFile, long committedOffset)
      throws IOException {
    if (!isRegularFileWithoutFollowingLinks(stagingFile)) {
      throw new IOException("Staging file is missing or unsafe");
    }
    long size = Files.size(stagingFile);
    if (size < committedOffset) {
      throw new IOException("Committed staging bytes are missing");
    }
    if (size > committedOffset) {
      truncateFile(stagingFile, committedOffset);
    }
  }

  private void writeChunk(Path stagingFile, long byteOffset, byte[] bytes) throws IOException {
    if (!isRegularFileWithoutFollowingLinks(stagingFile)) {
      throw new IOException("Staging file is missing or unsafe");
    }
    try (FileChannel channel =
        FileChannel.open(
            stagingFile, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
      if (channel.size() != byteOffset) {
        throw new IOException("Staging file does not match the committed upload offset");
      }
      channel.position(byteOffset);
      ByteBuffer buffer = ByteBuffer.wrap(bytes);
      while (buffer.hasRemaining()) {
        channel.write(buffer);
      }
      channel.force(true);
    }
  }

  private void truncateFile(Path file, long length) throws IOException {
    try (FileChannel channel =
        FileChannel.open(file, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
      channel.truncate(length);
      channel.force(true);
    }
  }

  private void restoreStagingAfterFailure(
      MediaRecord media, Path stagingFile, long oldOffset, int attemptedLength, Throwable failure) {
    try {
      long committedOffset =
          mediaDao.findById(media.mediaId())
              .map(MediaRecord::nextOffset)
              .orElse(oldOffset);
      if (committedOffset == oldOffset) {
        truncateFile(stagingFile, oldOffset);
      } else if (committedOffset != oldOffset + attemptedLength) {
        failure.addSuppressed(
            new IOException("Database upload offset changed unexpectedly after write failure"));
      }
    } catch (SQLException | IOException | RuntimeException cleanupFailure) {
      failure.addSuppressed(cleanupFailure);
    }
  }

  private void deleteStagingAfterRecovery(
      Path stagingFile,
      boolean hasStaging,
      String uploadId,
      List<RecoveryIssue> issues) {
    if (!hasStaging) {
      return;
    }
    try {
      Files.deleteIfExists(stagingFile);
    } catch (IOException failure) {
      issues.add(new RecoveryIssue(uploadId, "READY upload has a leftover staging file"));
    }
  }

  private VerifiedImage verifyImage(Path file, long expectedSizeBytes) throws IOException {
    if (!isRegularFileWithoutFollowingLinks(file)) {
      throw new IOException("Media file is missing or unsafe");
    }
    long size = Files.size(file);
    if (size != expectedSizeBytes) {
      throw new InvalidImageException("Media file size does not match the declared upload size");
    }
    String sha256 = sha256File(file);

    try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
         ImageInputStream imageInput = ImageIO.createImageInputStream(input)) {
      if (imageInput == null) {
        throw new InvalidImageException("Image data could not be inspected");
      }
      Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
      if (!readers.hasNext()) {
        throw new InvalidImageException("Unsupported or malformed image data");
      }
      ImageReader reader = readers.next();
      try {
        reader.setInput(imageInput, true, true);
        List<String> warnings = new ArrayList<>();
        IIOReadWarningListener warningListener =
            (source, warning) -> warnings.add(warning);
        reader.addIIOReadWarningListener(warningListener);
        String format = reader.getFormatName();
        String contentType;
        if ("JPEG".equalsIgnoreCase(format) || "JPG".equalsIgnoreCase(format)) {
          contentType = "image/jpeg";
        } else if ("PNG".equalsIgnoreCase(format)) {
          contentType = "image/png";
        } else {
          throw new InvalidImageException("Only JPEG and PNG images are supported");
        }

        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        long pixels = (long) width * height;
        if (width <= 0
            || height <= 0
            || width > MAX_IMAGE_WIDTH
            || height > MAX_IMAGE_HEIGHT
            || pixels > MAX_IMAGE_PIXELS) {
          throw new InvalidImageException("Image dimensions exceed the supported limits");
        }
        BufferedImage decoded = reader.read(0);
        if (decoded == null
            || decoded.getWidth() != width
            || decoded.getHeight() != height
            || !warnings.isEmpty()) {
          throw new InvalidImageException("Image data could not be fully decoded");
        }
        return new VerifiedImage(size, contentType, sha256);
      } finally {
        reader.dispose();
      }
    } catch (IllegalArgumentException invalidImage) {
      throw new InvalidImageException("Image data is malformed", invalidImage);
    } catch (IOException decodeFailure) {
      throw new InvalidImageException("Image data is malformed or corrupted", decodeFailure);
    }
  }

  private String sha256File(Path file) throws IOException {
    MessageDigest digest = newDigest();
    byte[] buffer = new byte[8192];
    try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
      int count;
      while ((count = input.read(buffer)) != -1) {
        digest.update(buffer, 0, count);
      }
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private String sha256Range(Path file, long offset, int length) throws IOException {
    MessageDigest digest = newDigest();
    ByteBuffer buffer = ByteBuffer.allocate(Math.min(8192, length));
    try (FileChannel channel =
        FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
      channel.position(offset);
      int remaining = length;
      while (remaining > 0) {
        buffer.clear();
        buffer.limit(Math.min(buffer.capacity(), remaining));
        int count = channel.read(buffer);
        if (count < 0) {
          throw new IOException("Acknowledged chunk bytes are missing from disk");
        }
        if (count == 0) {
          continue;
        }
        digest.update(buffer.array(), 0, count);
        remaining -= count;
      }
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static String sha256(byte[] bytes) {
    return HexFormat.of().formatHex(newDigest().digest(bytes));
  }

  private static MessageDigest newDigest() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("SHA-256 is not available", unavailable);
    }
  }

  private void moveToFinal(Path stagingFile, Path finalFile) throws IOException {
    if (!isRegularFileWithoutFollowingLinks(stagingFile)) {
      throw new IOException("Staging file is missing or unsafe");
    }
    if (Files.exists(finalFile, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("Completed media object already exists");
    }
    try {
      Files.move(stagingFile, finalFile, StandardCopyOption.ATOMIC_MOVE);
    } catch (AtomicMoveNotSupportedException unsupported) {
      Files.move(stagingFile, finalFile);
    }
  }

  private Path createStorageDirectory(String name) throws IOException {
    Path directory = storageRoot.resolve(name).normalize();
    if (!directory.startsWith(storageRoot)) {
      throw new IOException("Storage directory escapes the configured root");
    }
    Files.createDirectories(directory);
    if (Files.isSymbolicLink(directory)
        || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
        || !directory.toRealPath().startsWith(storageRoot)) {
      throw new IOException("Storage directory is not a safe directory under the root");
    }
    return directory.toRealPath();
  }

  private Path stagingPath(String uploadId) throws IOException {
    validateUploadId(uploadId);
    return resolveSafePath(stagingDirectory, uploadId + ".part");
  }

  private Path objectPath(String storageKey) throws IOException {
    validateUploadId(storageKey);
    return resolveSafePath(objectsDirectory, storageKey + ".media");
  }

  private Path resolveSafePath(Path directory, String fileName) throws IOException {
    Path resolved = directory.resolve(fileName).normalize();
    if (!resolved.startsWith(directory) || !resolved.getParent().equals(directory)) {
      throw new IOException("Resolved media path escapes its storage directory");
    }
    if (Files.isSymbolicLink(directory)
        || !directory.toRealPath().equals(directory)
        || !directory.startsWith(storageRoot)) {
      throw new IOException("Media storage directory changed unexpectedly");
    }
    return resolved;
  }

  private static boolean isRegularFileWithoutFollowingLinks(Path file) {
    return !Files.isSymbolicLink(file) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
  }

  private static void validateUserId(long userId) {
    if (userId <= 0) {
      throw new IllegalArgumentException("Authenticated user ID must be positive");
    }
  }

  private static void validateUploadId(String uploadId) {
    if (!isCanonicalUuid(uploadId)) {
      throw new IllegalArgumentException("Upload ID must be a server-generated UUID");
    }
  }

  private static boolean isCanonicalUuid(String value) {
    if (value == null || value.length() != 36) {
      return false;
    }
    try {
      return UUID.fromString(value).toString().equals(value);
    } catch (IllegalArgumentException invalidUuid) {
      return false;
    }
  }

  private static ReentrantLock lockFor(String uploadId) {
    return UPLOAD_LOCKS[Math.floorMod(uploadId.hashCode(), UPLOAD_LOCKS.length)];
  }

  private static ReentrantLock[] createLocks() {
    ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPES];
    for (int index = 0; index < locks.length; index++) {
      locks[index] = new ReentrantLock();
    }
    return locks;
  }

  private static void rollback(Connection connection, Throwable failure) {
    try {
      connection.rollback();
    } catch (SQLException rollbackFailure) {
      failure.addSuppressed(rollbackFailure);
    }
  }

  /** Indicates that an upload identifier is valid but has no corresponding media row. */
  public static final class UnknownMediaUploadException extends IllegalArgumentException {
    /** Creates an unknown media upload exception. */
    public UnknownMediaUploadException() {
      super("Media upload does not exist");
    }
  }

  /** Indicates that media does not exist or is not visible to the requesting client. */
  public static final class UnknownMediaException extends IllegalArgumentException {
    /** Creates an unknown media exception. */
    public UnknownMediaException() {
      super("Media was not found");
    }
  }

  /** Indicates that an exact chunk retry conflicts with its stored receipt. */
  public static final class MediaUploadConflictException extends IllegalArgumentException {
    /** Creates a media upload conflict exception. */
    public MediaUploadConflictException(String message) {
      super(message);
    }
  }

  /** Indicates that a pending upload has passed its server-assigned expiry time. */
  public static final class ExpiredMediaUploadException extends IllegalStateException {
    /** Creates an expired media upload exception. */
    public ExpiredMediaUploadException() {
      super("Media upload has expired");
    }
  }

  /** Indicates that uploaded bytes are not a valid supported image. */
  public static final class InvalidImageException extends IOException {
    /** Creates an invalid image exception. */
    public InvalidImageException(String message) {
      super(message);
    }

    /** Creates an invalid image exception with a cause. */
    public InvalidImageException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /** Upload identifiers and initial state returned by {@link #startUpload(long, long)}. */
  public record UploadSession(
      long mediaId, String uploadId, long expectedSizeBytes, long nextOffset) {
  }

  /** Committed progress returned after a new chunk or verified retry. */
  public record ChunkProgress(String uploadId, long nextOffset) {
  }

  /** Verified metadata returned after successful completion. */
  public record CompletedMedia(
      long mediaId, String uploadId, long sizeBytes, String contentType, String sha256) {
  }

  /** Verified metadata for an owned READY media object. */
  public record ReadyMediaMetadata(
      long mediaId,
      long sizeBytes,
      String contentType,
      String sha256) {
  }

  /** Authorized gallery metadata, without upload IDs or server storage keys. */
  public record GalleryMedia(
      long mediaId,
      int position,
      boolean isCover,
      String contentType,
      Long sizeBytes,
      String sha256) {
  }

  /** One chunk from an authorized sequential media download. */
  public record MediaDownloadChunk(long mediaId, long offset, long nextOffset, byte[] data) {
  }

  /** One unresolved recovery condition, identified without exposing a filesystem path. */
  public record RecoveryIssue(String uploadId, String reason) {
  }

  /** Summary of periodic expired-upload cleanup. */
  public record CleanupReport(
      int expiredUploadsDeleted,
      int orphanStagingFilesDeleted,
      int orphanObjectFilesDeleted,
      List<RecoveryIssue> issues) {
    /** Defensively copies recovery issues. */
    public CleanupReport {
      issues = List.copyOf(issues);
    }
  }

  private record OrphanCleanupCounts(int stagingFilesDeleted, int objectFilesDeleted) {
  }

  /**
   * Summary of startup reconciliation work.
   *
   * @param reconciledReady pending rows safely transitioned to READY
   * @param truncatedStagingFiles staging files truncated to committed offsets
   * @param incompleteUploads valid pending uploads awaiting more bytes
   * @param orphanStagingFilesDeleted confirmed unreferenced staging files removed at startup
   * @param unresolvedUploads missing, unsafe, or invalid files left for inspection
   */
  public record RecoveryReport(
      int reconciledReady,
      int truncatedStagingFiles,
      int incompleteUploads,
      int orphanStagingFilesDeleted,
      List<RecoveryIssue> unresolvedUploads) {
    /** Copies unresolved issues to keep the report immutable. */
    public RecoveryReport {
      unresolvedUploads = List.copyOf(unresolvedUploads);
    }
  }

  private record VerifiedImage(long sizeBytes, String contentType, String sha256) {
  }
}
