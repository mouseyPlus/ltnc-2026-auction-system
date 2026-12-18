package com.auction.ui.service;

import com.auction.network.AuctionClient;
import com.auction.ui.model.AuctionLot;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeoutException;

/** Downloads auction lot images from the server. */
public final class SocketLotMediaService {

  private SocketLotMediaService() {}

  /** Downloads the cover image of a lot. */
  public static byte[] loadCover(AuctionLot lot)
      throws IOException, InterruptedException,
      TimeoutException {

    AuctionClient client = SocketClientManager.getClient();

    List<AuctionClient.MediaMetadata> gallery =
        client.getItemMediaGallery(lot.itemId());

    if (gallery.isEmpty()) {
      return new byte[0];
    }

    AuctionClient.MediaMetadata cover = gallery.stream()
        .filter(media ->
            lot.coverMediaId() != null
                && media.mediaId() == lot.coverMediaId())
        .findFirst()
        .orElseGet(() -> gallery.stream()
            .filter(AuctionClient.MediaMetadata::isCover)
            .findFirst()
            .orElse(gallery.getFirst()));

    return client.downloadMedia(cover).bytes();
  }

  /** Represents a downloaded gallery image. */
  public record GalleryImage(
      long mediaId,
      byte[] bytes) {}

  /** Downloads the images associated with a lot. */
  public static List<GalleryImage> loadGallery(
      AuctionLot lot)
      throws IOException, InterruptedException,
      TimeoutException {

    AuctionClient client =
        SocketClientManager.getClient();

    List<AuctionClient.MediaMetadata> gallery =
        new ArrayList<>(
            client.getItemMediaGallery(lot.itemId()));

    gallery.sort(Comparator.comparingInt(media -> {

      boolean cover = lot.coverMediaId() != null
          && media.mediaId() == lot.coverMediaId();

      return cover || media.isCover() ? 0 : 1;
    }));

    List<GalleryImage> result = new ArrayList<>();

    for (AuctionClient.MediaMetadata media : gallery) {

      if (Thread.currentThread().isInterrupted()) {
        throw new InterruptedException(
            "Gallery loading interrupted.");
      }

      try {

        byte[] bytes =
            client.downloadMedia(media).bytes();

        if (bytes.length > 0) {

          result.add(new GalleryImage(
              media.mediaId(), bytes));
        }

      } catch (IOException | TimeoutException e) {
        // Continue loading the remaining images.
      }
    }

    return List.copyOf(result);
  }
}