package com.auction.ui.service;

import com.auction.enums.AuctionStatus;
import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import com.auction.network.AuctionServiceGateway;
import com.auction.network.MessageType;
import com.auction.ui.model.Auction;
import com.auction.ui.model.AuctionSession;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Retrieves auction data from the auction server through the shared socket client. */
public class SocketAuctionService {
  private static final long REQUEST_TIMEOUT_SECONDS = 5L;
  private static final int MEDIA_UPLOAD_CHUNK_BYTES = 24 * 1024;
  private static final String DEFAULT_LOCATION = "Unknown";
  private static final String DEFAULT_ART_IMAGE = "/com/auction/image/auctions/art1.jpg";
  private static final String DEFAULT_VEHICLE_IMAGE = "/com/auction/image/auctions/vehicle1.jpg";
  private static final String DEFAULT_JEWELRY_IMAGE = "/com/auction/image/auctions/jewel1.jpg";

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

    validateResponse(response, MessageType.AUCTION_LIST, "LIST_AUCTIONS");
    return parseAuctionList(response.getPayload());
  }

  /**
   * Fetches all auction sessions using the shared socket connection.
   *
   * @return parsed list of auction sessions for the seller UI
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<AuctionSession> listAuctionSessions()
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return listAuctionSessions(SocketClientManager.getClient());
  }

  /**
   * Fetches all auction sessions through a specific {@link AuctionClient} instance.
   *
   * @param client connected auction client
   * @return parsed list of auction sessions for the seller UI
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<AuctionSession> listAuctionSessions(AuctionClient client)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");

    AuctionMessage request = AuctionMessage.listAuctionSessions(client.nextRequestId());
    AuctionMessage response =
        client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(response, MessageType.AUCTION_SESSION_LIST, "LIST_AUCTION_SESSIONS");
    return parseAuctionSessionList(response.getPayload());
  }

  /**
   * Creates a new item using the shared socket connection.
   *
   * @param name item display name
   * @param description optional item description
   * @param category item category ({@code Art}, {@code Jewelry}, {@code Vehicles}, or enum name)
   * @param location optional item location
   * @param imagePath optional cover image path
   * @param ownerName contact name of the item owner
   * @param ownerEmail contact email of the item owner
   * @param ownerPhone contact phone number of the item owner
   * @return snapshot of the persisted item
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.ItemSnapshot createItem(
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return createItem(
        SocketClientManager.getClient(),
        name,
        description,
        category,
        location,
        imagePath,
        ownerName,
        ownerEmail,
        ownerPhone);
  }

  /**
   * Creates a new item through a specific {@link AuctionClient} instance.
   *
   * @param client connected and authenticated auction client
   * @param name item display name
   * @param description optional item description
   * @param category item category ({@code Art}, {@code Jewelry}, {@code Vehicles}, or enum name)
   * @param location optional item location
   * @param imagePath optional cover image path
   * @param ownerName contact name of the item owner
   * @param ownerEmail contact email of the item owner
   * @param ownerPhone contact phone number of the item owner
   * @return snapshot of the persisted item
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.ItemSnapshot createItem(
      AuctionClient client,
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    AuctionMessage request = AuctionMessage.createItem(
        client.nextRequestId(),
        name,
        description,
        category,
        location,
        imagePath,
        ownerName,
        ownerEmail,
        ownerPhone);
    AuctionMessage response
        = client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(response, MessageType.ITEM_CREATED, "CREATE_ITEM");
    return parseItemSnapshot(response.getPayload());
  }

  /**
   * Creates a new auction inside an optional session using the shared socket connection.
   *
   * @param itemId persisted item ID owned by the authenticated seller
   * @param sessionId optional auction session ID, or {@code null} if standalone
   * @param startingPrice non-negative starting price
   * @param startTimeUtc auction start timestamp in UTC
   * @param endTimeUtc auction end timestamp in UTC
   * @return snapshot of the created auction
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.AuctionSnapshot createAuction(
      long itemId,
      Long sessionId,
      long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return createAuction(
        SocketClientManager.getClient(),
        itemId,
        sessionId,
        startingPrice,
        startTimeUtc,
        endTimeUtc);
  }

  /**
   * Creates a new auction inside an optional session through a specific {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @param itemId persisted item ID owned by the authenticated seller
   * @param sessionId optional auction session ID, or {@code null} if standalone
   * @param startingPrice non-negative starting price
   * @param startTimeUtc auction start timestamp in UTC
   * @param endTimeUtc auction end timestamp in UTC
   * @return snapshot of the created auction
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.AuctionSnapshot createAuction(
      AuctionClient client,
      long itemId,
      Long sessionId,
      long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");
    Objects.requireNonNull(startTimeUtc, "startTimeUtc");
    Objects.requireNonNull(endTimeUtc, "endTimeUtc");

    AuctionMessage request = AuctionMessage.createAuction(
        client.nextRequestId(),
        itemId,
        sessionId,
        startingPrice,
        startTimeUtc.toString(),
        endTimeUtc.toString());
    AuctionMessage response =
        client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(response, MessageType.AUCTION_CREATED, "CREATE_AUCTION");
    return parseAuctionSnapshot(response.getPayload());
  }

  /**
   * Fetches the authenticated user's profile using the shared socket connection.
   *
   * @return user profile snapshot with user ID, username, display name, email, phone, and roles
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile getCurrentUserProfile()
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return getCurrentUserProfile(SocketClientManager.getClient());
  }

  /**
   * Fetches the authenticated user's profile through a specific {@link AuctionClient} instance.
   *
   * @param client connected and authenticated auction client
   * @return user profile snapshot with user ID, username, display name, email, phone, and roles
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile getCurrentUserProfile(AuctionClient client)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");

    AuctionMessage request = AuctionMessage.getCurrentUserProfile(client.nextRequestId());
    AuctionMessage response =
        client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(response, MessageType.USER_PROFILE, "GET_CURRENT_USER_PROFILE");
    return parseUserProfile(response.getPayload());
  }

  /**
   * Updates the authenticated user's display name.
   *
   * @param displayName new display name
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateCurrentUserProfile(String displayName)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return updateCurrentUserProfile(SocketClientManager.getClient(), displayName);
  }

  /**
   * Updates the authenticated user's display name.
   *
   * @param client connected and authenticated auction client
   * @param displayName new display name
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateCurrentUserProfile(
      AuctionClient client, String displayName)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return updateCurrentUserProfile(client, displayName, null, null, null);
  }

  /**
   * Updates one or more editable profile fields using the shared socket connection.
   *
   * @param displayName optional new display name, or {@code null} to keep current
   * @param email optional new email address, or {@code null} to keep current
   * @param phone optional new phone number, or {@code null} to keep current
   * @param avatarMediaId optional new avatar media ID, or {@code null} to keep current
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateCurrentUserProfile(
      String displayName, String email, String phone, Long avatarMediaId)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return updateCurrentUserProfile(
        SocketClientManager.getClient(), displayName, email, phone, avatarMediaId);
  }

  /**
   * Updates one or more editable profile fields through a specific socket client.
   *
   * @param client connected and authenticated auction client
   * @param displayName optional new display name, or {@code null} to keep current
   * @param email optional new email address, or {@code null} to keep current
   * @param phone optional new phone number, or {@code null} to keep current
   * @param avatarMediaId optional new avatar media ID, or {@code null} to keep current
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateCurrentUserProfile(
      AuctionClient client,
      String displayName,
      String email,
      String phone,
      Long avatarMediaId)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");
    AuctionMessage request = AuctionMessage.updateCurrentUserProfile(
        client.nextRequestId(), displayName, email, phone, avatarMediaId);
    AuctionMessage response =
        client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    validateResponse(response, MessageType.USER_PROFILE, "UPDATE_CURRENT_USER_PROFILE");
    return parseUserProfile(response.getPayload());
  }

  /**
   * Uploads an image file and links it as the authenticated user's avatar.
   *
   * @param imagePath path to the avatar image file
   * @return the updated profile snapshot containing the new {@code avatarMediaId}
   * @throws IOException if reading the file or server communication fails
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateAvatar(Path imagePath)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return updateAvatar(SocketClientManager.getClient(), imagePath);
  }

  /**
   * Uploads an image file through a specific socket client and sets it as the user's avatar.
   *
   * @param client connected and authenticated auction client
   * @param imagePath path to the avatar image file
   * @return the updated profile snapshot containing the new {@code avatarMediaId}
   * @throws IOException if reading the file or server communication fails
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateAvatar(
      AuctionClient client, Path imagePath)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(imagePath, "imagePath");
    return updateAvatar(client, Files.readAllBytes(imagePath));
  }

  /**
   * Uploads raw image bytes through a specific socket client and sets it as the user's avatar.
   *
   * @param client connected and authenticated auction client
   * @param imageBytes non-empty raw image bytes
   * @return the updated profile snapshot containing the new {@code avatarMediaId}
   * @throws IOException if the image is empty or server communication fails
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateAvatar(
      AuctionClient client, byte[] imageBytes)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");
    if (imageBytes == null || imageBytes.length == 0) {
      throw new IOException("Avatar image must not be empty.");
    }

    AuctionMessage startRequest =
        AuctionMessage.startMediaUpload(client.nextRequestId(), imageBytes.length);
    AuctionMessage startResponse =
        client.sendAndAwait(startRequest, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    validateResponse(startResponse, MessageType.MEDIA_UPLOAD_STARTED, "START_MEDIA_UPLOAD");

    JsonObject startPayload = startResponse.getPayload();
    String uploadId = readRequiredString(startPayload, "uploadId");
    long offset = startPayload.get("nextOffset").getAsLong();

    while (offset < imageBytes.length) {
      int start = Math.toIntExact(offset);
      int end = Math.min(imageBytes.length, start + MEDIA_UPLOAD_CHUNK_BYTES);
      byte[] chunk = Arrays.copyOfRange(imageBytes, start, end);

      AuctionMessage chunkRequest =
          AuctionMessage.appendMediaChunk(client.nextRequestId(), uploadId, offset, chunk);
      AuctionMessage chunkResponse =
          client.sendAndAwait(chunkRequest, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      validateResponse(chunkResponse, MessageType.MEDIA_CHUNK_APPENDED, "APPEND_MEDIA_CHUNK");

      long nextOffset = chunkResponse.getPayload().get("nextOffset").getAsLong();
      if (nextOffset <= offset) {
        throw new IOException("Media upload offset did not advance.");
      }
      offset = nextOffset;
    }

    AuctionMessage completeRequest =
        AuctionMessage.completeMediaUpload(client.nextRequestId(), uploadId);
    AuctionMessage completeResponse =
        client.sendAndAwait(completeRequest, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    validateResponse(
        completeResponse, MessageType.MEDIA_UPLOAD_COMPLETED, "COMPLETE_MEDIA_UPLOAD");

    long mediaId = completeResponse.getPayload().get("mediaId").getAsLong();
    return updateCurrentUserProfile(client, null, null, null, mediaId);
  }

  /**
   * Changes the authenticated user's password.
   *
   * @param currentPassword current raw password
   * @param newPassword replacement raw password
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static void changePassword(String currentPassword, String newPassword)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    changePassword(SocketClientManager.getClient(), currentPassword, newPassword);
  }

  /**
   * Changes the authenticated user's password through a specific socket client.
   *
   * @param client connected and authenticated auction client
   * @param currentPassword current raw password
   * @param newPassword replacement raw password
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static void changePassword(
      AuctionClient client, String currentPassword, String newPassword)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");
    AuctionMessage request =
        AuctionMessage.changePassword(client.nextRequestId(), currentPassword, newPassword);
    AuctionMessage response =
        client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    validateResponse(response, MessageType.CHANGE_PASSWORD_RESULT, "CHANGE_PASSWORD");
  }

  // --- HELPERS ---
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

  static List<AuctionSession> parseAuctionSessionList(JsonObject payload) throws IOException {
    if (payload == null || !payload.has("sessions") || payload.get("sessions").isJsonNull()) {
      return List.of();
    }

    JsonArray array = payload.getAsJsonArray("sessions");
    List<AuctionSession> result = new ArrayList<>(array.size());
    for (JsonElement element : array) {
      if (element == null || !element.isJsonObject()) {
        continue;
      }
      result.add(parseAuctionSession(element.getAsJsonObject()));
    }
    return List.copyOf(result);
  }

  private static AuctionSession parseAuctionSession(JsonObject jsonObject) throws IOException {
    try {
      String description = readOptionalString(jsonObject, "description");
      return new AuctionSession(
          jsonObject.get("sessionId").getAsLong(),
          readRequiredString(jsonObject, "name"),
          (description == null) ? "" : description,
          readRequiredString(jsonObject, "category"),
          Instant.parse(readRequiredString(jsonObject, "startTimeUtc")),
          Instant.parse(readRequiredString(jsonObject, "endTimeUtc")),
          Instant.parse(readRequiredString(jsonObject, "submissionDeadlineUtc")),
          jsonObject.get("maxLots").getAsInt(),
          jsonObject.get("currentLots").getAsInt(),
          readRequiredString(jsonObject, "status"));
    } catch (RuntimeException e) {
      throw new IOException("Invalid auction session payload: " + jsonObject, e);
    }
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
      case "VEHICLE" -> "Vehicles";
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
      case "Vehicles" -> DEFAULT_VEHICLE_IMAGE;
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

  private static void validateResponse(
      AuctionMessage response, MessageType expectedType, String actionName) throws IOException {
    if (response.getType() == MessageType.ERROR) {
      JsonObject errorPayload = response.getPayload();
      String code = readOptionalString(errorPayload, "code");
      String message = readOptionalString(errorPayload, "message");

      throw new IOException("Server rejected " + actionName
          + ((code != null) ? " [" + code + "]" : "")
          + ((message != null) ? ": " + message : "."));
    }

    if (response.getType() != expectedType) {
      throw new IOException("Unexpected " + actionName + " response: " + response.getType());
    }
  }

  private static AuctionServiceGateway.ItemSnapshot parseItemSnapshot(JsonObject payload)
      throws IOException {
    if (payload == null) {
      throw new IOException("Missing ITEM_CREATED payload");
    }
    try {
      return new AuctionServiceGateway.ItemSnapshot(
          payload.get("itemId").getAsLong(),
          payload.get("ownerId").getAsLong(),
          readRequiredString(payload, "name"),
          readOptionalString(payload, "description"),
          readRequiredString(payload, "category"),
          readOptionalString(payload, "location"),
          readOptionalString(payload, "imagePath"),
          readOptionalString(payload, "ownerName"),
          readOptionalString(payload, "ownerEmail"),
          readOptionalString(payload, "ownerPhone"),
          readRequiredString(payload, "createdAtUtc"),
          payload.get("active").getAsBoolean());
    } catch (RuntimeException e) {
      throw new IOException("Invalid ITEM_CREATED payload: " + payload, e);
    }
  }

  private static AuctionServiceGateway.AuctionSnapshot parseAuctionSnapshot(JsonObject payload)
      throws IOException {
    if (payload == null) {
      throw new IOException("Missing AUCTION_CREATED payload");
    }
    try {
      return new AuctionServiceGateway.AuctionSnapshot(
          payload.get("auctionId").getAsLong(),
          payload.get("itemId").getAsLong(),
          payload.get("sellerId").getAsLong(),
          payload.get("startingPrice").getAsLong(),
          payload.get("currentPrice").getAsLong(),
          readRequiredString(payload, "status"),
          readRequiredString(payload, "startTimeUtc"),
          readRequiredString(payload, "endTimeUtc"),
          payload.get("bidCount").getAsInt(),
          readOptionalLong(payload, "highestBidderId"),
          readOptionalLong(payload, "sessionId"));
    } catch (RuntimeException e) {
      throw new IOException("Invalid AUCTION_CREATED payload: " + payload, e);
    }
  }

  private static Long readOptionalLong(JsonObject jsonObject, String field) {
    if (jsonObject == null || !jsonObject.has(field)) {
      return null;
    }
    JsonElement element = jsonObject.get(field);
    if (element == null || element.isJsonNull()) {
      return null;
    }
    return element.getAsLong();
  }

  private static AuctionServiceGateway.UserProfile parseUserProfile(JsonObject payload)
      throws IOException {
    if (payload == null) {
      throw new IOException("Missing USER_PROFILE payload");
    }
    try {
      return new AuctionServiceGateway.UserProfile(
          payload.get("userId").getAsLong(),
          readRequiredString(payload, "username"),
          readRequiredString(payload, "displayName"),
          readRequiredString(payload, "email"),
          readRequiredString(payload, "phone"),
          readOptionalLong(payload, "avatarMediaId"),
          readStringList(payload, "roles"));
    } catch (RuntimeException e) {
      throw new IOException("Invalid USER_PROFILE payload: " + payload, e);
    }
  }

  private static List<String> readStringList(JsonObject jsonObject, String field) {
    if (jsonObject == null || !jsonObject.has(field) || jsonObject.get(field).isJsonNull()) {
      return List.of();
    }
    JsonArray array = jsonObject.getAsJsonArray(field);
    List<String> values = new ArrayList<>(array.size());
    for (JsonElement element : array) {
      if (element != null && !element.isJsonNull()) {
        String value = element.getAsString();
        if (!value.isBlank()) {
          values.add(value);
        }
      }
    }
    return List.copyOf(values);
  }
}