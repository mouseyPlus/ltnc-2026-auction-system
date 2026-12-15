package com.auction.ui.service;

import com.auction.enums.AuctionStatus;
import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import com.auction.network.MessageType;
import com.auction.ui.model.Auction;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Retrieves auction data from the auction server through the shared socket client. */
public class SocketAuctionService {
  private static final long REQUEST_TIMEOUT_SECONDS = 5L;
  private static final String DEFAULT_LOCATION = "Unknown";
  private static final String DEFAULT_ART_IMAGE = "/com/auction/image/auctions/art1.jpg";
  private static final String DEFAULT_VEHICLE_IMAGE = "/com/auction/image/auctions/vehicle1.jpg";
  private static final String DEFAULT_JEWELRY_IMAGE = "/com/auction/image/auctions/jewelry1.jpg";

  private SocketAuctionService() {}

  /**
   * Fetches all auctions using the shared socket connection.
   *
   * @return parsed list of auctions for the UI
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<Auction> listAuctions()
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return listAuctions(SocketClientManager.getClient());
  }

  /**
   * Fetches all auctions through a specific {@link AuctionClient} instance.
   *
   * @param client connected auction client
   * @return parsed list of auctions for the UI
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<Auction> listAuctions(AuctionClient client)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");

    AuctionMessage request = AuctionMessage.listAuctions(client.nextRequestId());
    AuctionMessage response
        = client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    if (response.getType() == MessageType.ERROR) {
      JsonObject errorPayload = response.getPayload();
      String code = readOptionalString(errorPayload, "code");
      String message = readOptionalString(errorPayload, "message");

      throw new IOException("Server rejected LIST_AUCTIONS"
          + ((code != null) ? " [" + code + "]" : "")
          + ((message != null) ? ": " + message : "."));
    }

    if (response.getType() != MessageType.AUCTION_LIST) {
      throw new IOException("Unexpected auction list response: " + response.getType());
    }

    return parseAuctionList(response.getPayload());
  }

  static List<Auction> parseAuctionList(JsonObject payload) throws IOException {
    if (payload == null || !payload.has("auctions") || payload.get("auctions").isJsonNull()) {
      return List.of();
    }

    JsonArray array = payload.getAsJsonArray("auctions");
    List<Auction> result = new ArrayList<>((array.size()));
    ZoneId localZone = ZoneId.systemDefault();

    for (JsonElement element : array) {
      if (element == null || !element.isJsonObject()) {
        continue;
      }
      result.add(parseAuction(element.getAsJsonObject(), localZone));
    }
    return List.copyOf(result);
  }

  private static Auction parseAuction(JsonObject jsonObject, ZoneId zoneId) throws IOException {
    try {

      long auctionId = jsonObject.get("auctionId").getAsLong();

      String title = readRequiredString(jsonObject, "itemName");

      String category = mapCategory(readOptionalString(jsonObject, "category"));

      String location = readOptionalString(jsonObject, "location");
      if (location == null || location.isBlank()) {
        location = DEFAULT_LOCATION;
      }

      String imagePath = resolveImagePath(
          readOptionalString(jsonObject, "imagePath"), category);

      LocalDateTime startTime = LocalDateTime.ofInstant(
          Instant.parse(readRequiredString(jsonObject, "startTimeUtc")), zoneId);

      LocalDateTime endTime = LocalDateTime.ofInstant(
          Instant.parse(readRequiredString(jsonObject, "endTimeUtc")), zoneId);

      AuctionStatus status = AuctionStatus.valueOf(
          readRequiredString(jsonObject, "status").trim().toUpperCase(Locale.ENGLISH));

      return new Auction(
          Math.toIntExact(auctionId),
          title,
          location,
          category,
          imagePath,
          startTime,
          endTime,
          status);
    } catch (RuntimeException e) {
      throw new IOException("Invalid auction item payload: " + jsonObject, e);
    }
  }

  private static String mapCategory(String rawCategory) {
    if (rawCategory == null || rawCategory.isBlank()) {
      return "Art";
    }
    return switch (rawCategory.trim().toUpperCase(Locale.ENGLISH)) {
      case "ART" -> "Art";
      case "VEHICLE" -> "Vehicle";
      case "JEWELRY" -> "Jewelry";
      default -> rawCategory.trim();
    };
  }

  private static String resolveImagePath(String rawImagePath, String mappedCategory) {
    if (rawImagePath != null && !rawImagePath.isBlank()) {
      String candidate = rawImagePath.trim();
      if (SocketAuctionService.class.getResource(candidate) != null) {
        return candidate;
      }
    }
    return switch (mappedCategory) {
      case "Jewelry" -> DEFAULT_JEWELRY_IMAGE;
      case "Vehicle" -> DEFAULT_VEHICLE_IMAGE;
      default -> DEFAULT_ART_IMAGE;
    };
  }

  private static String readRequiredString(JsonObject jsonObject, String field) {
    String value = readOptionalString(jsonObject, field);
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("Missing required field: " + field);
    }
    return value;
  }

  private static String readOptionalString(JsonObject jsonObject, String field) {
    if (jsonObject == null || !jsonObject.has(field)) {
      return null;
    }
    JsonElement element = jsonObject.get(field);
    if (element == null || element.isJsonNull()) {
      return null;
    }
    return element.getAsString();
  }
}