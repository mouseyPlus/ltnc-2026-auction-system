package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.database.ConnectionProvider;
import com.auction.database.MediaDAO.MediaRecord;
import com.auction.service.MediaStorageService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.util.concurrent.locks.ReentrantLock;

class MediaStorageServiceTest {

  @Test
  void initializesPrivateUploadAndEnforcesOwnershipAndSafeIdentifiers(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, 128);

    assertTrue(upload.mediaId() > 0);
    assertEquals(128, upload.expectedSizeBytes());
    assertEquals(0, upload.nextOffset());
    assertTrue(Files.isRegularFile(fixture.stagingPath(upload.uploadId())));
    assertEquals(0, Files.size(fixture.stagingPath(upload.uploadId())));
    assertEquals(1, fixture.mediaDao.findByUploadId(upload.uploadId()).orElseThrow()
        .uploadedByUserId());

    assertThrows(
        SecurityException.class,
        () -> fixture.service.appendChunk(2, upload.uploadId(), 0, new byte[] {1}));
    assertThrows(
        SecurityException.class,
        () -> fixture.service.completeUpload(2, upload.uploadId()));
    assertThrows(
        IllegalArgumentException.class,
        () -> fixture.service.appendChunk(1, "..\\outside", 0, new byte[] {1}));
    assertFalse(Files.exists(temporaryDirectory.resolve("outside")));
  }

  @Test
  void appendsMultipleChunksAndAcknowledgesOnlyVerifiedExactRetries(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] firstChunk = bytesOfLength(MediaDAO.MAX_CHUNK_BYTES, 1);
    byte[] secondChunk = bytesOfLength(MediaDAO.MAX_CHUNK_BYTES, 2);
    byte[] lastChunk = bytesOfLength(100, 3);
    long expectedSize = (long) firstChunk.length + secondChunk.length + lastChunk.length;
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, expectedSize);

    assertThrows(
        IllegalArgumentException.class,
        () -> fixture.service.appendChunk(1, upload.uploadId(), 1, firstChunk));
    assertThrows(
        IllegalArgumentException.class,
        () -> fixture.service.appendChunk(1, upload.uploadId(), 0, new byte[0]));
    assertThrows(
        IllegalArgumentException.class,
        () -> fixture.service.appendChunk(
            1, upload.uploadId(), 0, new byte[MediaDAO.MAX_CHUNK_BYTES + 1]));

    assertEquals(
        MediaDAO.MAX_CHUNK_BYTES,
        fixture.service.appendChunk(1, upload.uploadId(), 0, firstChunk).nextOffset());
    assertEquals(
        MediaDAO.MAX_CHUNK_BYTES * 2L,
        fixture.service.appendChunk(
            1, upload.uploadId(), firstChunk.length, secondChunk).nextOffset());
    assertEquals(
        MediaDAO.MAX_CHUNK_BYTES * 2L,
        fixture.service.appendChunk(1, upload.uploadId(), 0, firstChunk).nextOffset());
    assertThrows(
        IllegalArgumentException.class,
        () -> fixture.service.appendChunk(1, upload.uploadId(), 0, new byte[] {9}));
    assertEquals(
        expectedSize,
        fixture.service.appendChunk(
            1, upload.uploadId(), firstChunk.length + secondChunk.length, lastChunk)
            .nextOffset());

    byte[] expected = concatenate(firstChunk, secondChunk, lastChunk);
    assertTrue(Arrays.equals(expected, Files.readAllBytes(fixture.stagingPath(upload.uploadId()))));
    assertEquals(expectedSize, fixture.mediaDao.findByUploadId(upload.uploadId())
        .orElseThrow().nextOffset());
  }

  @Test
  void serializesConcurrentWritesForTheSameUpload(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] chunk = bytesOfLength(8192, 45);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, chunk.length);
    CountDownLatch start = new CountDownLatch(1);
    try (var executor = Executors.newFixedThreadPool(2)) {
      Future<MediaStorageService.ChunkProgress> first =
          executor.submit(() -> {
            start.await();
            return fixture.service.appendChunk(1, upload.uploadId(), 0, chunk);
          });
      Future<MediaStorageService.ChunkProgress> second =
          executor.submit(() -> {
            start.await();
            return fixture.service.appendChunk(1, upload.uploadId(), 0, chunk);
          });
      start.countDown();
      assertEquals(chunk.length, first.get().nextOffset());
      assertEquals(chunk.length, second.get().nextOffset());
    }

    assertEquals(chunk.length, Files.size(fixture.stagingPath(upload.uploadId())));
    assertEquals(chunk.length, fixture.mediaDao.findByUploadId(upload.uploadId())
        .orElseThrow().nextOffset());
  }

  @Test
  void acknowledgedRetryIsRejectedIfItsDiskBytesDoNotMatch(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, 4);
    byte[] chunk = new byte[] {1, 2, 3, 4};
    fixture.service.appendChunk(1, upload.uploadId(), 0, chunk);
    Files.write(fixture.stagingPath(upload.uploadId()), new byte[] {9, 2, 3, 4});

    assertThrows(
        java.io.IOException.class,
        () -> fixture.service.appendChunk(1, upload.uploadId(), 0, chunk));
  }

  @Test
  void databaseFailureRollsBackStagingBytesAndProgress(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, 4);
    try (Connection connection = fixture.support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute(
          """
          CREATE TRIGGER reject_media_chunk
          BEFORE INSERT ON MEDIA_UPLOAD_CHUNKS
          BEGIN
              SELECT RAISE(ABORT, 'test database failure');
          END
          """);
    }

    assertThrows(
        SQLException.class,
        () -> fixture.service.appendChunk(1, upload.uploadId(), 0, new byte[] {1, 2, 3, 4}));

    assertEquals(0, Files.size(fixture.stagingPath(upload.uploadId())));
    MediaRecord media = fixture.mediaDao.findByUploadId(upload.uploadId()).orElseThrow();
    assertEquals(0, media.nextOffset());
    assertEquals("PENDING", media.state());
  }

  @Test
  void failedInitializationRemovesThePartiallyCreatedStagingFile(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);

    assertThrows(SQLException.class, () -> fixture.service.startUpload(999, 128));

    try (var files = Files.list(fixture.root.resolve("staging"))) {
      assertEquals(0, files.count());
    }
    assertTrue(fixture.mediaDao.findPending().isEmpty());
  }

  @Test
  void expiredPendingUploadsCannotAcceptChunksOrComplete(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] image = encodedImage("png", 16, 16);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, image.length);
    fixture.expireUpload(upload.uploadId());

    assertThrows(
        MediaStorageService.ExpiredMediaUploadException.class,
        () -> fixture.service.appendChunk(1, upload.uploadId(), 0, image));
    assertThrows(
        MediaStorageService.ExpiredMediaUploadException.class,
        () -> fixture.service.completeUpload(1, upload.uploadId()));
    assertEquals(
        "PENDING", fixture.mediaDao.findByUploadId(upload.uploadId()).orElseThrow().state());
    assertEquals(0, Files.size(fixture.stagingPath(upload.uploadId())));
  }

  @Test
  void recoveryDoesNotPromoteAndCleansExpiredPendingUploadFiles(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] image = encodedImage("png", 16, 16);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, image.length);
    fixture.service.appendChunk(1, upload.uploadId(), 0, image);
    MediaRecord media = fixture.mediaDao.findByUploadId(upload.uploadId()).orElseThrow();
    Path finalFile = fixture.objectPath(media.storageKey());
    Files.copy(fixture.stagingPath(upload.uploadId()), finalFile);
    fixture.expireUpload(upload.uploadId());

    MediaStorageService.RecoveryReport report = fixture.service.recover();

    assertEquals(0, report.reconciledReady());
    assertTrue(fixture.mediaDao.findByUploadId(upload.uploadId()).isEmpty());
    assertFalse(Files.exists(fixture.stagingPath(upload.uploadId())));
    assertFalse(Files.exists(finalFile));
  }

  @Test
  void cleanupPreservesReferencedReadyMediaAndNonExpiredPendingUploads(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] image = encodedImage("png", 16, 16);
    MediaStorageService.UploadSession readyUpload =
        fixture.service.startUpload(1, image.length);
    fixture.service.appendChunk(1, readyUpload.uploadId(), 0, image);
    MediaStorageService.CompletedMedia ready =
        fixture.service.completeUpload(1, readyUpload.uploadId());
    MediaRecord readyRecord = fixture.mediaDao.findById(ready.mediaId()).orElseThrow();
    Path finalFile = fixture.objectPath(readyRecord.storageKey());
    fixture.expireUpload(readyUpload.uploadId());
    try (Connection connection = fixture.support.openConnection();
         var statement = connection.prepareStatement(
             "UPDATE USERS SET avatar_media_id = ? WHERE user_id = 1")) {
      statement.setLong(1, ready.mediaId());
      statement.executeUpdate();
    }

    MediaStorageService.UploadSession pending = fixture.service.startUpload(1, 8);
    MediaStorageService.CleanupReport report = fixture.service.cleanupExpiredUploads();

    assertEquals(0, report.expiredUploadsDeleted());
    assertTrue(fixture.mediaDao.findById(ready.mediaId()).isPresent());
    assertTrue(Files.isRegularFile(finalFile));
    assertTrue(fixture.mediaDao.findByUploadId(pending.uploadId()).isPresent());
    assertTrue(Files.isRegularFile(fixture.stagingPath(pending.uploadId())));
  }

  @Test
  void periodicCleanupContinuesAfterOneUploadDeletionFails(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    MediaStorageService.UploadSession blocked = fixture.service.startUpload(1, 8);
    MediaStorageService.UploadSession removable = fixture.service.startUpload(1, 8);
    fixture.expireUpload(blocked.uploadId());
    fixture.expireUpload(removable.uploadId());
    try (Connection connection = fixture.support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute(
          """
          CREATE TRIGGER reject_one_expired_media_delete
          BEFORE DELETE ON MEDIA
          WHEN OLD.upload_id = '%s'
          BEGIN
              SELECT RAISE(ABORT, 'test cleanup failure');
          END
          """.formatted(blocked.uploadId()));
    }
    fixture.service.startPeriodicCleanup(Duration.ofMillis(20));
    try {
      awaitUntil(() ->
          !uploadExists(fixture, removable.uploadId())
              && !Files.exists(fixture.stagingPath(removable.uploadId())));
      assertTrue(fixture.mediaDao.findByUploadId(blocked.uploadId()).isPresent());

      try (Connection connection = fixture.support.openConnection();
           Statement statement = connection.createStatement()) {
        statement.execute("DROP TRIGGER reject_one_expired_media_delete");
      }

      awaitUntil(() ->
          !uploadExists(fixture, blocked.uploadId())
              && !Files.exists(fixture.stagingPath(blocked.uploadId())));
      assertFalse(Files.exists(fixture.stagingPath(blocked.uploadId())));
      assertFalse(Files.exists(fixture.stagingPath(removable.uploadId())));
    } finally {
      fixture.service.close();
    }
  }

  @Test
  void cleanupWaitsForTheUploadLockBeforeDeletingExpiredFiles(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, 8);
    fixture.expireUpload(upload.uploadId());

    var lockMethod = MediaStorageService.class.getDeclaredMethod("lockFor", String.class);
    lockMethod.setAccessible(true);
    ReentrantLock uploadLock =
        (ReentrantLock) lockMethod.invoke(null, upload.uploadId());
    uploadLock.lock();
    CountDownLatch cleanupStarted = new CountDownLatch(1);
    AtomicReference<Thread> cleanupThread = new AtomicReference<>();
    var executor = Executors.newSingleThreadExecutor();
    try {
      Future<MediaStorageService.CleanupReport> cleanup = executor.submit(() -> {
        cleanupThread.set(Thread.currentThread());
        cleanupStarted.countDown();
        return fixture.service.cleanupExpiredUploads();
      });
      assertTrue(cleanupStarted.await(2, TimeUnit.SECONDS));
      awaitCondition(() -> uploadLock.hasQueuedThread(cleanupThread.get()));
      assertTrue(fixture.mediaDao.findByUploadId(upload.uploadId()).isPresent());
      assertTrue(Files.isRegularFile(fixture.stagingPath(upload.uploadId())));

      uploadLock.unlock();
      cleanup.get(5, TimeUnit.SECONDS);
      assertTrue(fixture.mediaDao.findByUploadId(upload.uploadId()).isEmpty());
      assertFalse(Files.exists(fixture.stagingPath(upload.uploadId())));
    } finally {
      if (uploadLock.isHeldByCurrentThread()) {
        uploadLock.unlock();
      }
      executor.shutdownNow();
      executor.awaitTermination(5, TimeUnit.SECONDS);
    }
  }

  @Test
  void closeWaitsForAnActiveCleanupBeforeReturning(@TempDir Path temporaryDirectory)
      throws Exception {
    LifecycleFixture fixture = new LifecycleFixture(temporaryDirectory);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, 8);
    fixture.expireUpload(upload.uploadId());
    fixture.connectionGate.arm(true);
    fixture.service.startPeriodicCleanup(Duration.ofMillis(1));
    assertTrue(fixture.connectionGate.entered.await(5, TimeUnit.SECONDS));

    var cleanupExecutor = cleanupExecutor(fixture.service);
    CloseAttempt close = startClose(fixture.service);
    try {
      awaitCondition(cleanupExecutor::isShutdown);
      assertEquals(1, close.finished().getCount());
      assertSame(cleanupExecutor, cleanupExecutor(fixture.service));

      fixture.connectionGate.release.countDown();
      assertTrue(close.finished().await(5, TimeUnit.SECONDS));
      assertNull(close.failure().get());
      assertTrue(cleanupExecutor.isTerminated());
      assertNull(cleanupExecutor(fixture.service));
      assertTrue(fixture.mediaDao.findByUploadId(upload.uploadId()).isEmpty());
      assertFalse(Files.exists(fixture.stagingPath(upload.uploadId())));
    } finally {
      fixture.connectionGate.release.countDown();
      close.thread().join(5_000);
      fixture.service.close();
    }
  }

  @Test
  void closeWaitsForScheduledCleanupBlockedOnAnUploadLock(@TempDir Path temporaryDirectory)
      throws Exception {
    LifecycleFixture fixture = new LifecycleFixture(temporaryDirectory);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, 8);
    fixture.expireUpload(upload.uploadId());
    ReentrantLock uploadLock = lockFor(upload.uploadId());
    uploadLock.lock();
    fixture.connectionGate.arm(false);
    fixture.service.startPeriodicCleanup(Duration.ofMillis(1));
    assertTrue(fixture.connectionGate.entered.await(5, TimeUnit.SECONDS));
    Thread cleanupThread = fixture.connectionGate.connectionThread.get();
    assertTrue(cleanupThread != null);

    var cleanupExecutor = cleanupExecutor(fixture.service);
    CloseAttempt close = null;
    try {
      awaitCondition(() -> uploadLock.hasQueuedThread(cleanupThread));
      close = startClose(fixture.service);
      awaitCondition(cleanupExecutor::isShutdown);
      assertEquals(1, close.finished().getCount());
      assertTrue(Files.isRegularFile(fixture.stagingPath(upload.uploadId())));

      uploadLock.unlock();
      assertTrue(close.finished().await(5, TimeUnit.SECONDS));
      assertNull(close.failure().get());
      assertTrue(cleanupExecutor.isTerminated());
      assertTrue(fixture.mediaDao.findByUploadId(upload.uploadId()).isEmpty());
      assertFalse(Files.exists(fixture.stagingPath(upload.uploadId())));
    } finally {
      if (uploadLock.isHeldByCurrentThread()) {
        uploadLock.unlock();
      }
      if (close != null) {
        close.thread().join(5_000);
      }
      fixture.service.close();
    }
  }

  @Test
  void interruptedCloseRetainsExecutorUntilCleanupFinishesAndIsIdempotent(
      @TempDir Path temporaryDirectory) throws Exception {
    LifecycleFixture fixture = new LifecycleFixture(temporaryDirectory);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, 8);
    fixture.expireUpload(upload.uploadId());
    fixture.connectionGate.arm(true);
    fixture.service.startPeriodicCleanup(Duration.ofMillis(1));
    assertTrue(fixture.connectionGate.entered.await(5, TimeUnit.SECONDS));

    var cleanupExecutor = cleanupExecutor(fixture.service);
    CloseAttempt close = startClose(fixture.service);
    try {
      awaitCondition(cleanupExecutor::isShutdown);
      close.thread().interrupt();

      assertEquals(1, close.finished().getCount());
      assertSame(cleanupExecutor, cleanupExecutor(fixture.service));
      assertFalse(cleanupExecutor.isTerminated());

      fixture.connectionGate.release.countDown();
      assertTrue(close.finished().await(5, TimeUnit.SECONDS));
      assertNull(close.failure().get());
      assertTrue(close.interruptedAfterClose().get());
      assertTrue(cleanupExecutor.isTerminated());
      assertNull(cleanupExecutor(fixture.service));

      fixture.service.close();
      assertNull(cleanupExecutor(fixture.service));
    } finally {
      fixture.connectionGate.release.countDown();
      close.thread().join(5_000);
      fixture.service.close();
    }
  }

  @Test
  void repeatedCompletionReturnsTheSameReadyMetadataWithoutChangingTheObject(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] image = encodedImage("png", 16, 16);
    MediaStorageService.UploadSession upload =
        fixture.service.startUpload(1, image.length);
    fixture.service.appendChunk(1, upload.uploadId(), 0, image);

    MediaStorageService.CompletedMedia first =
        fixture.service.completeUpload(1, upload.uploadId());
    Path finalFile = fixture.objectPath(
        fixture.mediaDao.findById(first.mediaId()).orElseThrow().storageKey());
    var modifiedAt = Files.getLastModifiedTime(finalFile);
    byte[] originalContents = Files.readAllBytes(finalFile);

    MediaStorageService.CompletedMedia second =
        fixture.service.completeUpload(1, upload.uploadId());

    assertEquals(first, second);
    assertEquals(modifiedAt, Files.getLastModifiedTime(finalFile));
    assertArrayEquals(originalContents, Files.readAllBytes(finalFile));
    assertThrows(
        SecurityException.class,
        () -> fixture.service.completeUpload(2, upload.uploadId()));
  }

  @Test
  void recoveryTruncatesUncommittedTrailingBytesAndReportsMissingStagingFiles(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    MediaStorageService.UploadSession first = fixture.service.startUpload(1, 8);
    fixture.service.appendChunk(1, first.uploadId(), 0, new byte[] {1, 2, 3, 4});
    Files.write(
        fixture.stagingPath(first.uploadId()),
        new byte[] {1, 2, 3, 4, 9, 9, 9},
        java.nio.file.StandardOpenOption.APPEND);

    MediaStorageService.UploadSession missing = fixture.service.startUpload(1, 8);
    Files.delete(fixture.stagingPath(missing.uploadId()));

    MediaStorageService restarted =
        new MediaStorageService(
            fixture.mediaDao, fixture.support::openConnection, fixture.root);
    MediaStorageService.RecoveryReport report = restarted.recover();

    assertEquals(1, report.truncatedStagingFiles());
    assertEquals(1, report.incompleteUploads());
    assertEquals(4, Files.size(fixture.stagingPath(first.uploadId())));
    assertTrue(report.unresolvedUploads().stream()
        .anyMatch(issue -> issue.uploadId().equals(missing.uploadId())));
    assertEquals(4, fixture.mediaDao.findByUploadId(first.uploadId())
        .orElseThrow().nextOffset());
    assertTrue(fixture.mediaDao.findByUploadId(missing.uploadId()).isPresent());
  }

  @Test
  void recoveryValidatesAndCommitsFinalFileLeftByInterruptedCompletion(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] png = encodedImage("png", 16, 16);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, png.length);
    fixture.service.appendChunk(1, upload.uploadId(), 0, png);
    Path finalPath = fixture.objectPath(fixture.mediaDao.findByUploadId(upload.uploadId())
        .orElseThrow().storageKey());
    Files.copy(fixture.stagingPath(upload.uploadId()), finalPath);

    MediaStorageService.RecoveryReport report = fixture.service.recover();

    assertEquals(1, report.reconciledReady());
    assertTrue(report.unresolvedUploads().isEmpty());
    assertEquals("READY", fixture.mediaDao.findByUploadId(upload.uploadId())
        .orElseThrow().state());
    assertTrue(Files.isRegularFile(finalPath));
    assertFalse(Files.exists(fixture.stagingPath(upload.uploadId())));
  }

  @Test
  void recoveryKeepsMismatchedFinalAndStagingFilesForInspection(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] stagedPng = encodedImage("png", 16, 16, 17);
    byte[] finalPng = encodedImage("png", 16, 16, 18);
    assertEquals(stagedPng.length, finalPng.length);
    MediaStorageService.UploadSession upload =
        fixture.service.startUpload(1, stagedPng.length);
    fixture.service.appendChunk(1, upload.uploadId(), 0, stagedPng);
    MediaRecord media = fixture.mediaDao.findByUploadId(upload.uploadId()).orElseThrow();
    Path finalPath = fixture.objectPath(media.storageKey());
    Files.write(finalPath, finalPng);

    MediaStorageService.RecoveryReport report = fixture.service.recover();

    assertEquals(0, report.reconciledReady());
    assertTrue(report.unresolvedUploads().stream()
        .anyMatch(issue -> issue.uploadId().equals(upload.uploadId())
            && issue.reason().contains("checksums do not match")));
    assertEquals("PENDING", fixture.mediaDao.findByUploadId(upload.uploadId())
        .orElseThrow().state());
    assertTrue(Arrays.equals(stagedPng, Files.readAllBytes(fixture.stagingPath(upload.uploadId()))));
    assertTrue(Arrays.equals(finalPng, Files.readAllBytes(finalPath)));
  }

  @Test
  void recoveryDeletesOnlyCanonicalUuidOrphanStagingFiles(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    MediaStorageService.UploadSession pending = fixture.service.startUpload(1, 8);
    Path pendingFile = fixture.stagingPath(pending.uploadId());
    Path orphanFile =
        fixture.root.resolve("staging")
            .resolve(java.util.UUID.randomUUID().toString() + ".part");
    Path invalidName = fixture.root.resolve("staging").resolve("not-a-uuid.part");
    Files.write(orphanFile, new byte[] {1, 2, 3});
    Files.write(invalidName, new byte[] {4, 5, 6});

    MediaStorageService.RecoveryReport report = fixture.service.recover();

    assertEquals(1, report.orphanStagingFilesDeleted());
    assertFalse(Files.exists(orphanFile));
    assertTrue(Files.isRegularFile(pendingFile));
    assertTrue(Files.isRegularFile(invalidName));
    assertEquals("PENDING", fixture.mediaDao.findByUploadId(pending.uploadId())
        .orElseThrow().state());
  }

  @Test
  void completesVerifiedJpegAndPngUploads(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    for (String format : new String[] {"jpeg", "png"}) {
      byte[] image = encodedImage(format, 32, 24);
      MediaStorageService.UploadSession upload =
          fixture.service.startUpload(1, image.length);
      fixture.service.appendChunk(1, upload.uploadId(), 0, image);

      MediaStorageService.CompletedMedia completed =
          fixture.service.completeUpload(1, upload.uploadId());

      assertEquals("image/" + ("jpeg".equals(format) ? "jpeg" : "png"),
          completed.contentType());
      assertEquals(image.length, completed.sizeBytes());
      MediaRecord stored = fixture.mediaDao.findById(completed.mediaId()).orElseThrow();
      assertEquals("READY", stored.state());
      assertEquals(completed.sha256(), stored.sha256());
      assertTrue(Files.isRegularFile(fixture.objectPath(stored.storageKey())));
      assertTrue(Arrays.equals(image, Files.readAllBytes(fixture.objectPath(stored.storageKey()))));
      assertFalse(Files.exists(fixture.stagingPath(upload.uploadId())));
    }
  }

  @Test
  void rejectsMalformedUnsupportedAndOversizedImagesWithoutMarkingReady(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[][] invalidImages = {
        new byte[] {1, 2, 3, 4, 5},
        encodedImage("gif", 8, 8),
        pngWithDeclaredDimensions(8_001, 1),
        pngWithDeclaredDimensions(5_000, 5_000)
    };
    for (int index = 0; index < invalidImages.length; index++) {
      byte[] image = invalidImages[index];
      MediaStorageService.UploadSession upload =
          fixture.service.startUpload(1, image.length);
      fixture.service.appendChunk(1, upload.uploadId(), 0, image);

      assertThrows(
          java.io.IOException.class,
          () -> fixture.service.completeUpload(1, upload.uploadId()));

      MediaRecord stored = fixture.mediaDao.findByUploadId(upload.uploadId()).orElseThrow();
      assertEquals("PENDING", stored.state());
      assertFalse(Files.exists(fixture.objectPath(stored.storageKey())));
      assertTrue(Files.isRegularFile(fixture.stagingPath(upload.uploadId())));
    }
  }

  @Test
  void failedCompletionNeverLeavesReadyMetadataWithoutAValidFinalFile(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] malformed = new byte[] {1, 2, 3};
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, malformed.length);
    fixture.service.appendChunk(1, upload.uploadId(), 0, malformed);

    assertThrows(
        java.io.IOException.class,
        () -> fixture.service.completeUpload(1, upload.uploadId()));

    MediaRecord stored = fixture.mediaDao.findByUploadId(upload.uploadId()).orElseThrow();
    assertEquals("PENDING", stored.state());
    assertFalse(Files.exists(fixture.objectPath(stored.storageKey())));
  }

  @Test
  void readyTransactionFailureLeavesRecoverableFinalFileAndPendingRow(
      @TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    byte[] image = encodedImage("png", 16, 16);
    MediaStorageService.UploadSession upload = fixture.service.startUpload(1, image.length);
    fixture.service.appendChunk(1, upload.uploadId(), 0, image);
    try (Connection connection = fixture.support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute(
          """
          CREATE TRIGGER reject_media_ready
          BEFORE UPDATE ON MEDIA
          WHEN NEW.state = 'READY'
          BEGIN
              SELECT RAISE(ABORT, 'test ready failure');
          END
          """);
    }

    assertThrows(
        SQLException.class,
        () -> fixture.service.completeUpload(1, upload.uploadId()));

    MediaRecord pending = fixture.mediaDao.findByUploadId(upload.uploadId()).orElseThrow();
    Path finalFile = fixture.objectPath(pending.storageKey());
    assertEquals("PENDING", pending.state());
    assertTrue(Files.isRegularFile(finalFile));
    assertTrue(Arrays.equals(image, Files.readAllBytes(finalFile)));

    try (Connection connection = fixture.support.openConnection();
         Statement statement = connection.createStatement()) {
      statement.execute("DROP TRIGGER reject_media_ready");
    }
    assertEquals(1, fixture.service.recover().reconciledReady());
    assertEquals("READY", fixture.mediaDao.findByUploadId(upload.uploadId())
        .orElseThrow().state());
    assertTrue(Files.isRegularFile(finalFile));
  }

  @Test
  void rejectsStorageSizeAndChunkBounds(@TempDir Path temporaryDirectory) throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);
    assertThrows(
        IllegalArgumentException.class,
        () -> fixture.service.startUpload(1, 0));
    assertThrows(
        IllegalArgumentException.class,
        () -> fixture.service.startUpload(1, MediaDAO.MAX_SIZE_BYTES + 1));
    assertThrows(
        IllegalArgumentException.class,
        () -> fixture.service.startUpload(0, 10));
  }


  @Test
  void returnsVerifiedAvatarMetadataOnlyToItsOwner(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);

    byte[] image = encodedImage("png", 32, 32);
    MediaStorageService.UploadSession upload =
        fixture.service.startUpload(1, image.length);

    fixture.service.appendChunk(1, upload.uploadId(), 0, image);

    MediaStorageService.CompletedMedia completed =
        fixture.service.completeUpload(1, upload.uploadId());

    MediaStorageService.ReadyMediaMetadata metadata =
        fixture.service.getOwnedReadyMediaMetadata(1, completed.mediaId());

    assertEquals(completed.mediaId(), metadata.mediaId());
    assertEquals(image.length, metadata.sizeBytes());
    assertEquals("image/png", metadata.contentType());
    assertEquals(completed.sha256(), metadata.sha256());

    // User B không được đọc metadata Avatar của User A.
    assertThrows(
        SecurityException.class,
        () -> fixture.service.getOwnedReadyMediaMetadata(2, completed.mediaId()));

    // ID không hợp lệ phải bị từ chối.
    assertThrows(
        IllegalArgumentException.class,
        () -> fixture.service.getOwnedReadyMediaMetadata(1, 0));
  }

  @Test
  void onlyAvatarOwnerCanDownloadPrivateAvatarChunks(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);

    byte[] originalImage = encodedImage("png", 32, 32);
    MediaStorageService.UploadSession upload =
        fixture.service.startUpload(1, originalImage.length);

    fixture.service.appendChunk(1, upload.uploadId(), 0, originalImage);

    MediaStorageService.CompletedMedia completed =
        fixture.service.completeUpload(1, upload.uploadId());

    // Mô phỏng User A đăng nhập lại: server nhận lại đúng userId từ session mới.
    MediaStorageService.MediaDownloadChunk chunk =
        fixture.service.readMediaChunk(
            completed.mediaId(), 0, 1L, "SELLER");

    assertEquals(completed.mediaId(), chunk.mediaId());
    assertEquals(0, chunk.offset());
    assertEquals(originalImage.length, chunk.nextOffset());
    assertArrayEquals(originalImage, chunk.data());

    // User B không được tải Avatar riêng của User A.
    assertThrows(
        MediaStorageService.UnknownMediaException.class,
        () -> fixture.service.readMediaChunk(
            completed.mediaId(), 0, 2L, "SELLER"));

    // Guest cũng không được tải Avatar riêng.
    assertThrows(
        MediaStorageService.UnknownMediaException.class,
        () -> fixture.service.readMediaChunk(
            completed.mediaId(), 0, null, null));
  }

  @Test
  void doesNotExposeMetadataForPendingAvatarUpload(@TempDir Path temporaryDirectory)
      throws Exception {
    Fixture fixture = new Fixture(temporaryDirectory);

    MediaStorageService.UploadSession upload =
        fixture.service.startUpload(1, 128);

    assertThrows(
        IllegalStateException.class,
        () -> fixture.service.getOwnedReadyMediaMetadata(1, upload.mediaId()));
  }

  private static byte[] encodedImage(String format, int width, int height) throws Exception {
    return encodedImage(format, width, height, 17);
  }

  private static byte[] encodedImage(String format, int width, int height, int seed)
      throws Exception {
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Random random = new Random(seed);
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        image.setRGB(x, y, random.nextInt(0x1000000));
      }
    }
    try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      assertTrue(ImageIO.write(image, format, output));
      return output.toByteArray();
    }
  }

  private static byte[] pngWithDeclaredDimensions(int width, int height) throws Exception {
    byte[] png = encodedImage("png", 1, 1);
    byte[] altered = png.clone();
    putInt(altered, 16, width);
    putInt(altered, 20, height);
    CRC32 crc = new CRC32();
    crc.update(altered, 12, 17);
    putInt(altered, 29, (int) crc.getValue());
    return altered;
  }

  private static void putInt(byte[] bytes, int offset, int value) {
    bytes[offset] = (byte) (value >>> 24);
    bytes[offset + 1] = (byte) (value >>> 16);
    bytes[offset + 2] = (byte) (value >>> 8);
    bytes[offset + 3] = (byte) value;
  }

  private static byte[] bytesOfLength(int length, int seed) {
    byte[] bytes = new byte[length];
    new Random(seed).nextBytes(bytes);
    return bytes;
  }

  private static byte[] concatenate(byte[]... parts) {
    int total = Arrays.stream(parts).mapToInt(part -> part.length).sum();
    byte[] combined = new byte[total];
    int offset = 0;
    for (byte[] part : parts) {
      System.arraycopy(part, 0, combined, offset, part.length);
      offset += part.length;
    }
    return combined;
  }

  private static void awaitUntil(BooleanSupplier condition) throws Exception {
    awaitCondition(condition);
  }

  private static void awaitCondition(BooleanSupplier condition) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      if (condition.getAsBoolean()) {
        return;
      }
      Thread.yield();
    }
    assertTrue(condition.getAsBoolean(), "Condition did not become true before timeout");
  }

  private static ReentrantLock lockFor(String uploadId) throws Exception {
    var lockMethod = MediaStorageService.class.getDeclaredMethod("lockFor", String.class);
    lockMethod.setAccessible(true);
    return (ReentrantLock) lockMethod.invoke(null, uploadId);
  }

  private static java.util.concurrent.ScheduledExecutorService cleanupExecutor(
      MediaStorageService service) throws Exception {
    var executorField = MediaStorageService.class.getDeclaredField("cleanupExecutor");
    executorField.setAccessible(true);
    return (java.util.concurrent.ScheduledExecutorService) executorField.get(service);
  }

  private static CloseAttempt startClose(MediaStorageService service) {
    CountDownLatch finished = new CountDownLatch(1);
    AtomicReference<Throwable> failure = new AtomicReference<>();
    AtomicBoolean interruptedAfterClose = new AtomicBoolean();
    Thread thread = new Thread(() -> {
      try {
        service.close();
      } catch (Throwable closeFailure) {
        failure.set(closeFailure);
      } finally {
        interruptedAfterClose.set(Thread.currentThread().isInterrupted());
        finished.countDown();
      }
    }, "media-storage-close-test");
    thread.start();
    return new CloseAttempt(thread, finished, failure, interruptedAfterClose);
  }

  private record CloseAttempt(
      Thread thread,
      CountDownLatch finished,
      AtomicReference<Throwable> failure,
      AtomicBoolean interruptedAfterClose) {}

  private static boolean uploadExists(Fixture fixture, String uploadId) {
    try {
      return fixture.mediaDao.findByUploadId(uploadId).isPresent();
    } catch (SQLException failure) {
      throw new AssertionError("Could not inspect media upload", failure);
    }
  }

  private static final class LifecycleFixture {
    private final DatabaseTestSupport support;
    private final CleanupConnectionGate connectionGate;
    private final MediaDAO mediaDao;
    private final MediaStorageService service;
    private final Path root;

    private LifecycleFixture(Path temporaryDirectory) throws Exception {
      support = new DatabaseTestSupport(temporaryDirectory.resolve("database"));
      root = temporaryDirectory.resolve("media-root");
      try (Connection connection = support.openConnection();
           Statement statement = connection.createStatement()) {
        statement.executeUpdate(
            """
            INSERT INTO USERS (
                user_id, username, email, phone, password_hash,
                display_name, created_at_utc
            ) VALUES (1, 'user1', 'user1@example.com', '090000001',
                      'hash', 'User 1', '2026-01-01T00:00:00Z')
            """);
      }
      connectionGate = new CleanupConnectionGate(support);
      mediaDao = new MediaDAO(connectionGate);
      service = new MediaStorageService(mediaDao, connectionGate, root);
    }

    private Path stagingPath(String uploadId) {
      return root.resolve("staging").resolve(uploadId + ".part");
    }

    private void expireUpload(String uploadId) throws SQLException {
      try (Connection connection = support.openConnection();
           var statement = connection.prepareStatement(
               "UPDATE MEDIA SET expires_at_utc = ? WHERE upload_id = ?")) {
        statement.setString(1, Instant.now().minusSeconds(10).toString());
        statement.setString(2, uploadId);
        statement.executeUpdate();
      }
    }
  }

  private static final class CleanupConnectionGate implements ConnectionProvider {
    private final DatabaseTestSupport support;
    private final AtomicBoolean armed = new AtomicBoolean();
    private final AtomicBoolean block = new AtomicBoolean();
    private final AtomicReference<Thread> connectionThread = new AtomicReference<>();
    private volatile CountDownLatch entered = new CountDownLatch(0);
    private volatile CountDownLatch release = new CountDownLatch(0);

    private CleanupConnectionGate(DatabaseTestSupport support) {
      this.support = support;
    }

    private void arm(boolean shouldBlock) {
      entered = new CountDownLatch(1);
      release = new CountDownLatch(1);
      block.set(shouldBlock);
      armed.set(true);
    }

    @Override
    public Connection getConnection() throws SQLException {
      if (armed.compareAndSet(true, false)) {
        connectionThread.set(Thread.currentThread());
        entered.countDown();
        if (block.get()) {
          try {
            release.await();
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SQLException("Test cleanup gate was interrupted", interrupted);
          }
        }
      }
      return support.openConnection();
    }
  }

  private static final class Fixture {
    private final DatabaseTestSupport support;
    private final MediaDAO mediaDao;
    private final MediaStorageService service;
    private final Path root;

    private Fixture(Path temporaryDirectory) throws Exception {
      support = new DatabaseTestSupport(temporaryDirectory.resolve("database"));
      root = temporaryDirectory.resolve("media-root");
      try (Connection connection = support.openConnection();
           Statement statement = connection.createStatement()) {
        for (int userId = 1; userId <= 2; userId++) {
          statement.executeUpdate(
              """
              INSERT INTO USERS (
                  user_id, username, email, phone, password_hash,
                  display_name, created_at_utc
              ) VALUES (%d, 'user%d', 'user%d@example.com', '09000000%d',
                        'hash', 'User %d', '2026-01-01T00:00:00Z')
              """.formatted(userId, userId, userId, userId, userId));
        }
      }
      mediaDao = new MediaDAO(support::openConnection);
      service = new MediaStorageService(mediaDao, support::openConnection, root);
    }

    private Path stagingPath(String uploadId) {
      return root.resolve("staging").resolve(uploadId + ".part");
    }

    private Path objectPath(String storageKey) {
      return root.resolve("objects").resolve(storageKey + ".media");
    }

    private void expireUpload(String uploadId) throws SQLException {
      try (Connection connection = support.openConnection();
           var statement = connection.prepareStatement(
               "UPDATE MEDIA SET expires_at_utc = ? WHERE upload_id = ?")) {
        statement.setString(1, Instant.now().minusSeconds(10).toString());
        statement.setString(2, uploadId);
        statement.executeUpdate();
      }
    }
  }
}
