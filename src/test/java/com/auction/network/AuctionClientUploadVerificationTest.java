package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class AuctionClientUploadVerificationTest {

  @Test
  void uploadMediaRejectsServerSizeMismatch() throws Exception {
    byte[] image = new byte[] {1, 2, 3, 4, 5};
    AuctionClient.CompletedMedia forged = new AuctionClient.CompletedMedia(
        7L, "upload-1", image.length + 1, "image/png", sha256(image));
    FakeUploadClient client = new FakeUploadClient(forged);

    IOException failure =
        assertThrows(IOException.class, () -> client.uploadMedia(image));

    assertEquals(
        "Uploaded media size does not match server metadata.",
        failure.getMessage());
  }

  @Test
  void uploadMediaRejectsServerSha256Mismatch() throws Exception {
    byte[] image = new byte[] {1, 2, 3, 4, 5};
    AuctionClient.CompletedMedia forged = new AuctionClient.CompletedMedia(
        7L, "upload-1", image.length, "image/png", "0".repeat(64));
    FakeUploadClient client = new FakeUploadClient(forged);

    IOException failure =
        assertThrows(IOException.class, () -> client.uploadMedia(image));

    assertEquals(
        "Uploaded media failed SHA-256 verification.",
        failure.getMessage());
  }

  @Test
  void uploadMediaReturnsCompletedMediaWhenSizeAndSha256Match() throws Exception {
    byte[] image = new byte[30_000];
    Arrays.fill(image, (byte) 0x5A);
    AuctionClient.CompletedMedia expected = new AuctionClient.CompletedMedia(
        7L, "upload-1", image.length, "image/png", sha256(image));
    FakeUploadClient client = new FakeUploadClient(expected);

    AuctionClient.CompletedMedia actual = client.uploadMedia(image);

    assertEquals(expected, actual);
    assertEquals(2, client.appendCalls);
  }

  private static String sha256(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  private static final class FakeUploadClient extends AuctionClient {
    private final AuctionClient.CompletedMedia completed;
    private int appendCalls;

    private FakeUploadClient(AuctionClient.CompletedMedia completed) {
      this.completed = completed;
    }

    @Override
    public MediaUploadSession startMediaUpload(long expectedSizeBytes)
        throws IOException, InterruptedException, TimeoutException {
      return new MediaUploadSession(
          completed.mediaId(), completed.uploadId(), expectedSizeBytes, 0);
    }

    @Override
    public MediaChunkProgress appendMediaChunk(
        String uploadId, long byteOffset, byte[] bytes)
        throws IOException, InterruptedException, TimeoutException {
      appendCalls++;
      return new MediaChunkProgress(uploadId, byteOffset + bytes.length);
    }

    @Override
    public CompletedMedia completeMediaUpload(String uploadId)
        throws IOException, InterruptedException, TimeoutException {
      return completed;
    }
  }
}
