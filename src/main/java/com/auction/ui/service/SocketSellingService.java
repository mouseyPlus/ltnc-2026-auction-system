package com.auction.ui.service;

import com.auction.network.AuctionClient;
import com.auction.ui.model.AuctionSession;
import com.auction.ui.model.SellingItem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/**
 * Loads the authenticated seller's inventory from the server.
 */
public final class SocketSellingService {

  private SocketSellingService() {
  }

  /**
   * Retrieves selling items and their cover images.
   *
   * @return the seller's current inventory
   */
  public static List<SellingItem> getItems()
      throws IOException, InterruptedException,
      ExecutionException, TimeoutException {

    AuctionClient client = SocketClientManager.getClient();

    List<AuctionClient.MySellingItem> inventory =
        SocketAuctionService.listMySelling();

    List<AuctionSession> sessions =
        SocketAuctionService.listAuctionSessions();

    Map<Long, String> sessionNames = new HashMap<>();

    for (AuctionSession session : sessions) {
      sessionNames.put(session.id(), session.name());
    }

    List<SellingItem> result = new ArrayList<>();

    for (AuctionClient.MySellingItem item : inventory) {

      String imagePath = loadCoverImage(client, item.itemId());

      for (AuctionClient.MySellingAuction auction : item.auctions()) {

        String sessionName = sessionNames.getOrDefault(
            auction.sessionId(), "Auction session");

        SellingItem.Status status = mapStatus(auction.status());

        result.add(new SellingItem(
            auction.auctionId(),
            item.name(),
            item.category(),
            sessionName,
            imagePath,
            auction.startingPriceVnd(),
            0L,
            status
        ));
      }
    }

    return List.copyOf(result);
  }

  private static SellingItem.Status mapStatus(String status) {
    return switch (status) {
      case "OPEN" -> SellingItem.Status.PENDING;
      case "RUNNING" -> SellingItem.Status.ACTIVE;
      case "FINISHED" -> SellingItem.Status.ENDED;
      case "CANCELED" -> SellingItem.Status.CANCELLED;
      default -> throw new IllegalArgumentException(
          "Unknown auction status: " + status);
    };
  }

  private static String loadCoverImage(
      AuctionClient client,
      long itemId
  ) throws InterruptedException {

    try {
      List<AuctionClient.MediaMetadata> gallery =
          client.getItemMediaGallery(itemId);

      if (gallery.isEmpty()) {
        return "";
      }

      AuctionClient.MediaMetadata cover = gallery.stream()
          .filter(AuctionClient.MediaMetadata::isCover)
          .findFirst()
          .orElse(gallery.getFirst());

      byte[] bytes = client.downloadMedia(cover).bytes();

      Path file = Files.createTempFile(
          "auctionflow-cover-", ".img");

      Files.write(file, bytes);

      file.toFile().deleteOnExit();

      return file.toUri().toString();

    } catch (IOException | TimeoutException e) {
      return "";
    }
  }
}