package com.auction.ui.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.auction.network.AuctionClient;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SocketAuctionServicePendingListingTest {

  @Test
  void pendingSubmissionDefensivelyCopiesPhotosAndPreservesFormSnapshot(
      @TempDir Path temporaryDirectory) throws Exception {
    List<File> photos = new ArrayList<>(writeFiles(temporaryDirectory, 3));
    ItemDetails details = new ItemDetails("Detail", "SIGNED", "Provenance", "Condition");
    ListingContact contact =
        new ListingContact("Nguyen Van A", "owner@example.com", "+84", "0901234567");
    Instant start = Instant.parse("2027-01-01T08:00:00Z");
    Instant end = start.plusSeconds(3_600);

    SocketAuctionService.PendingSubmission submission =
        new SocketAuctionService.PendingSubmission(
            "00000000-0000-0000-0000-000000000010",
            "Snapshot listing",
            "Description",
            "ART",
            "Hanoi",
            500L,
            start,
            end,
            null,
            details,
            contact,
            photos,
            1);
    photos.clear();

    assertEquals(3, submission.photos().size());
    assertEquals("00000000-0000-0000-0000-000000000010", submission.submissionId());
    assertEquals("Snapshot listing", submission.name());
    assertEquals("Description", submission.description());
    assertEquals("ART", submission.category());
    assertEquals("Hanoi", submission.location());
    assertEquals(500L, submission.startingPrice());
    assertEquals(start, submission.startTimeUtc());
    assertEquals(end, submission.endTimeUtc());
    assertEquals(details, submission.details());
    assertEquals(contact, submission.contact());
  }

  @Test
  void retryingGalleryUploadReusesAlreadyUploadedPhotosAndPreservesOrder(
      @TempDir Path temporaryDirectory) throws Exception {
    List<File> photos = writeFiles(temporaryDirectory, 3);
    Instant start = Instant.parse("2027-01-01T08:00:00Z");
    Instant end = start.plusSeconds(3_600);
    SocketAuctionService.PendingSubmission submission =
        new SocketAuctionService.PendingSubmission(
            "00000000-0000-0000-0000-000000000011",
            "Partial upload",
            "Description",
            "ART",
            "Hanoi",
            500L,
            start,
            end,
            null,
            null,
            null,
            photos,
            1);
    FakeGalleryClient client = new FakeGalleryClient();
    client.failOnUploadCall = 2;
    Map<Integer, Long> uploadedMediaIds = new HashMap<>();

    assertThrows(
        IOException.class,
        () -> SocketAuctionService.uploadGallery(client, submission, uploadedMediaIds));
    assertEquals(2, client.uploadCalls);
    assertEquals(1, uploadedMediaIds.size());
    Long firstMediaId = uploadedMediaIds.get(0);

    SocketAuctionService.PendingListing listing =
        SocketAuctionService.uploadGallery(client, submission, uploadedMediaIds);

    assertEquals(4, client.uploadCalls);
    assertEquals(Set.of(0, 1, 2), uploadedMediaIds.keySet());
    assertEquals(3, listing.mediaIds().size());
    assertEquals(firstMediaId, listing.mediaIds().get(0));
    assertEquals(uploadedMediaIds.get(1), listing.mediaIds().get(1));
    assertEquals(uploadedMediaIds.get(2), listing.mediaIds().get(2));
    assertEquals(listing.mediaIds().get(1).longValue(), listing.coverMediaId());
    assertEquals(submission.submissionId(), listing.submissionId());
    assertEquals(submission.name(), listing.name());
    assertEquals(submission.description(), listing.description());
    assertEquals(submission.category(), listing.category());
    assertEquals(submission.location(), listing.location());
    assertEquals(submission.startingPrice(), listing.startingPrice());
    assertEquals(submission.startTimeUtc(), listing.startTimeUtc());
    assertEquals(submission.endTimeUtc(), listing.endTimeUtc());
    assertEquals(submission.sessionId(), listing.sessionId());
    assertEquals(submission.details(), listing.details());
    assertEquals(submission.contact(), listing.contact());
  }

  @Test
  void duplicateEqualFileEntriesUseDistinctPhotoIndexesAndMediaIds(
      @TempDir Path temporaryDirectory) throws Exception {
    List<File> files = writeFiles(temporaryDirectory, 2);
    List<File> photos = List.of(files.get(0), files.get(0), files.get(1));
    Instant start = Instant.parse("2027-01-01T08:00:00Z");
    Instant end = start.plusSeconds(3_600);
    SocketAuctionService.PendingSubmission submission =
        new SocketAuctionService.PendingSubmission(
            "00000000-0000-0000-0000-000000000012",
            "Duplicate file",
            "Description",
            "ART",
            "Hanoi",
            500L,
            start,
            end,
            null,
            null,
            null,
            photos,
            1);
    FakeGalleryClient client = new FakeGalleryClient();
    Map<Integer, Long> uploadedMediaIds = new HashMap<>();

    SocketAuctionService.PendingListing listing =
        SocketAuctionService.uploadGallery(client, submission, uploadedMediaIds);

    assertEquals(3, client.uploadCalls);
    assertEquals(Set.of(0, 1, 2), uploadedMediaIds.keySet());
    assertEquals(3, listing.mediaIds().size());
    assertEquals(3, Set.copyOf(listing.mediaIds()).size());
    assertEquals(uploadedMediaIds.get(0), listing.mediaIds().get(0));
    assertEquals(uploadedMediaIds.get(1), listing.mediaIds().get(1));
    assertEquals(uploadedMediaIds.get(2), listing.mediaIds().get(2));
    assertEquals(listing.mediaIds().get(1).longValue(), listing.coverMediaId());
  }

  @Test
  void rejectsCoverPhotoIndexOutsidePhotoList(@TempDir Path temporaryDirectory) throws Exception {
    List<File> photos = writeFiles(temporaryDirectory, 3);
    Instant start = Instant.parse("2027-01-01T08:00:00Z");
    Instant end = start.plusSeconds(3_600);

    assertThrows(
        IllegalArgumentException.class,
        () -> new SocketAuctionService.PendingSubmission(
            "00000000-0000-0000-0000-000000000013",
            "Invalid cover",
            "Description",
            "ART",
            "Hanoi",
            500L,
            start,
            end,
            null,
            null,
            null,
            photos,
            -1));
    assertThrows(
        IllegalArgumentException.class,
        () -> new SocketAuctionService.PendingSubmission(
            "00000000-0000-0000-0000-000000000014",
            "Invalid cover",
            "Description",
            "ART",
            "Hanoi",
            500L,
            start,
            end,
            null,
            null,
            null,
            photos,
            photos.size()));
  }

  private static List<File> writeFiles(Path temporaryDirectory, int count) throws IOException {
    Path directory = temporaryDirectory.resolve("pending-photos");
    Files.createDirectories(directory);
    List<File> files = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      Path file = directory.resolve("photo-" + index + ".png");
      Files.write(file, new byte[] {(byte) index, (byte) (index + 1), (byte) (index + 2)});
      files.add(file.toFile());
    }
    return List.copyOf(files);
  }

  private static final class FakeGalleryClient extends AuctionClient {
    private int uploadCalls;
    private int failOnUploadCall = -1;

    @Override
    public AuctionClient.CompletedMedia uploadMedia(byte[] imageBytes)
        throws IOException, InterruptedException, TimeoutException {
      uploadCalls++;
      if (uploadCalls == failOnUploadCall) {
        throw new IOException("Simulated gallery upload failure.");
      }
      return new AuctionClient.CompletedMedia(
          100L + uploadCalls,
          "upload-" + uploadCalls,
          imageBytes.length,
          "image/png",
          "0".repeat(64));
    }
  }
}
