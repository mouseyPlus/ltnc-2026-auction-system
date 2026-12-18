package com.auction.ui.service;

import com.auction.enums.AuctionStatus;
import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import com.auction.network.AuctionServiceGateway;
import com.auction.network.MessageType;
import com.auction.ui.model.Auction;
import com.auction.ui.model.AuctionLot;
import com.auction.ui.model.AuctionSession;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/** Retrieves auction data from the auction server through the shared socket client. */
public class SocketAuctionService {
  private static final long REQUEST_TIMEOUT_SECONDS = 5L;
  private static final long MAX_MEDIA_BYTES = 10L * 1024 * 1024;
  private static final String DEFAULT_LOCATION = "Unknown";
  private static final String DEFAULT_ART_IMAGE = "/com/auction/image/auctions/art1.jpg";
  private static final String DEFAULT_VEHICLE_IMAGE = "/com/auction/image/auctions/vehicle1.jpg";
  private static final String DEFAULT_JEWELRY_IMAGE = "/com/auction/image/auctions/jewel1.jpg";

  /**
   * Listeners waiting for item-list updates, grouped by auction session ID.
   */
  private static final Map<Long, CopyOnWriteArrayList<
      Consumer<List<AuctionServiceGateway.AuctionListItem>>>> sessionItemListeners =
      new ConcurrentHashMap<>();

  /**
   * One shared listener receives server messages and dispatches session updates.
   */
  private static final Consumer<AuctionMessage> SERVER_MESSAGE_LISTENER =
      SocketAuctionService::handleServerMessage;

  static {
    SocketClientManager.addMessageListener(SERVER_MESSAGE_LISTENER);
  }

  private SocketAuctionService() {}

  /**
   * Subscribes a listener to server-push {@code SESSION_LIST_UPDATED} events using
   * the shared socket connection. The same listener instance registered twice is
   * stored once; a listener that throws is isolated from other listeners.
   *
   * @param listener callback invoked from the client reader thread on each event
   * @throws IllegalStateException if the client is not connected yet
   */
  public static void addSessionListListener(Consumer<AuctionMessage> listener) {
    SocketClientManager.getClient()
        .addEventListener(MessageType.SESSION_LIST_UPDATED, listener);
  }

  /**
   * Removes a previously registered {@code SESSION_LIST_UPDATED} listener.
   * No-op when the client is disconnected or the listener was never registered.
   *
   * @param listener the exact listener instance to remove
   */
  public static void removeSessionListListener(Consumer<AuctionMessage> listener) {
    try {
      SocketClientManager.getClient()
          .removeEventListener(MessageType.SESSION_LIST_UPDATED, listener);
    } catch (IllegalStateException _) {
      // Not connected: no listener registry to clean up.
    }
  }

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
   * Creates a new auction session (admin-only operation) using the shared socket connection.
   *
   * @param name session display name
   * @param description optional session description
   * @param category session category name
   * @param location optional session location
   * @param viewingTime optional viewing-time information
   * @param startTimeUtc scheduled start time in UTC
   * @param endTimeUtc scheduled end time in UTC
   * @param submissionDeadlineUtc lot submission deadline in UTC
   * @param maxLots maximum number of lots allowed, or {@code null} for the server default
   * @param status initial session status (e.g. {@code OPEN}, {@code DRAFT})
   * @return parsed created session
   * @throws IOException if communication fails, the requester is not an admin,
   *         or the server rejects the request
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionSession createAuctionSession(
      String name,
      String description,
      String category,
      String location,
      String viewingTime,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Instant submissionDeadlineUtc,
      Integer maxLots,
      String status)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return createAuctionSession(
        SocketClientManager.getClient(),
        name,
        description,
        category,
        location,
        viewingTime,
        startTimeUtc,
        endTimeUtc,
        submissionDeadlineUtc,
        maxLots,
        status);
  }

  /**
   * Creates a new auction session (admin-only operation) through a specific client.
   * The server rejects the request with {@code ERR_FORBIDDEN} when the authenticated
   * user is not an admin; no session is persisted and no broadcast is emitted.
   *
   * @param client connected and authenticated auction client
   * @param name session display name
   * @param description optional session description
   * @param category session category name
   * @param location optional session location
   * @param viewingTime optional viewing-time information
   * @param startTimeUtc scheduled start time in UTC
   * @param endTimeUtc scheduled end time in UTC
   * @param submissionDeadlineUtc lot submission deadline in UTC
   * @param maxLots maximum number of lots allowed, or {@code null} for the server default
   * @param status initial session status (e.g. {@code OPEN}, {@code DRAFT})
   * @return parsed created session
   * @throws IOException if communication fails, the requester is not an admin,
   *         or the server rejects the request
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionSession createAuctionSession(
      AuctionClient client,
      String name,
      String description,
      String category,
      String location,
      String viewingTime,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Instant submissionDeadlineUtc,
      Integer maxLots,
      String status)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");
    Objects.requireNonNull(startTimeUtc, "startTimeUtc");
    Objects.requireNonNull(endTimeUtc, "endTimeUtc");
    Objects.requireNonNull(submissionDeadlineUtc, "submissionDeadlineUtc");

    AuctionMessage request = AuctionMessage.createAuctionSession(
        client.nextRequestId(),
        name,
        description,
        category,
        location,
        viewingTime,
        startTimeUtc,
        endTimeUtc,
        submissionDeadlineUtc,
        maxLots,
        status);
    AuctionMessage response =
        client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(response, MessageType.AUCTION_SESSION_CREATED, "CREATE_AUCTION_SESSION");
    JsonObject payload = response.getPayload();
    JsonObject sessionPayload = new JsonObject();
    sessionPayload.addProperty("sessionId", payload.get("sessionId").getAsLong());
    sessionPayload.addProperty("name", name);
    if (description != null) {
      sessionPayload.addProperty("description", description);
    } else {
      sessionPayload.addProperty("description", "");
    }
    if (location != null) {
      sessionPayload.addProperty("location", location);
    }
    if (viewingTime != null) {
      sessionPayload.addProperty("viewingTime", viewingTime);
    }
    sessionPayload.addProperty("category", category);
    sessionPayload.addProperty("startTimeUtc", startTimeUtc.toString());
    sessionPayload.addProperty("endTimeUtc", endTimeUtc.toString());
    sessionPayload.addProperty("submissionDeadlineUtc", submissionDeadlineUtc.toString());
    sessionPayload.addProperty("maxLots", (maxLots == null) ? 15 : maxLots);
    sessionPayload.addProperty("currentLots", 0);
    sessionPayload.addProperty("status", status);
    return parseAuctionSession(sessionPayload);
  }

  /**
   * Fetches all auction items belonging to a session using the shared socket.
   * The server subscribes this client to the session's item-list updates.
   *
   * @param sessionId auction session ID
   * @return items currently belonging to the session
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<AuctionServiceGateway.AuctionListItem> listAuctionItems(
      long sessionId)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return listAuctionItems(SocketClientManager.getClient(), sessionId);
  }

  /**
   * Fetches all auction items belonging to a session through a specific client.
   *
   * @param sessionId auction session ID
   * @return items currently belonging to the session
   */
  public static List<AuctionServiceGateway.AuctionListItem> listAuctionItems(
      AuctionClient client,
      long sessionId)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {

    Objects.requireNonNull(client, "client");

    AuctionMessage request =
        AuctionMessage.listAuctionItems(client.nextRequestId(), sessionId);

    AuctionMessage response =
        client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(response, MessageType.AUCTION_ITEM_LIST, "LIST_AUCTION_ITEMS");

    long responseSessionId = response.getPayload().get("sessionId").getAsLong();
    if (responseSessionId != sessionId) {
      throw new IOException("Server returned items for an unexpected session.");
    }

    return parseAuctionSessionItems(response.getPayload());
  }

  /**
   * Subscribes to item-list updates for a session and returns its initial item list.
   *
   * @param sessionId auction session ID
   * @param listener callback invoked whenever the session item list changes
   * @return initial item list returned by the server
   */
  public static List<AuctionServiceGateway.AuctionListItem> subscribeAuctionSession(
      long sessionId,
      Consumer<List<AuctionServiceGateway.AuctionListItem>> listener)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {

    Objects.requireNonNull(listener, "listener");

    CopyOnWriteArrayList<Consumer<List<AuctionServiceGateway.AuctionListItem>>> listeners =
        sessionItemListeners.computeIfAbsent(
            sessionId, ignored -> new CopyOnWriteArrayList<>());

    listeners.addIfAbsent(listener);

    try {
      // The listener is registered before the request so an update cannot be missed.
      return listAuctionItems(sessionId);
    } catch (IOException | InterruptedException | ExecutionException | TimeoutException
             | RuntimeException e) {
      listeners.remove(listener);
      if (listeners.isEmpty()) {
        sessionItemListeners.remove(sessionId, listeners);
      }
      throw e;
    }
  }

  /**
   * Removes a listener for updates to a session's item list.
   *
   * @param sessionId auction session ID
   * @param listener callback previously registered
   */
  public static void removeAuctionSessionListener(
      long sessionId,
      Consumer<List<AuctionServiceGateway.AuctionListItem>> listener) {

    if (listener == null) {
      return;
    }

    CopyOnWriteArrayList<Consumer<List<AuctionServiceGateway.AuctionListItem>>> listeners =
        sessionItemListeners.get(sessionId);

    if (listeners == null) {
      return;
    }

    listeners.remove(listener);

    if (listeners.isEmpty()) {
      sessionItemListeners.remove(sessionId, listeners);
    }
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

  /** Immutable form snapshot captured once for one logical listing submission. */
  public record PendingSubmission(
      String submissionId,
      String name,
      String description,
      String category,
      String location,
      long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Long sessionId,
      ItemDetails details,
      ListingContact contact,
      List<File> photos,
      int coverPhotoIndex) {
    /** Validates required fields and defensively copies the ordered photo list. */
    public PendingSubmission {
      Objects.requireNonNull(submissionId, "submissionId");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(category, "category");
      Objects.requireNonNull(startTimeUtc, "startTimeUtc");
      Objects.requireNonNull(endTimeUtc, "endTimeUtc");
      Objects.requireNonNull(photos, "photos");
      photos = List.copyOf(photos);
      if (photos.isEmpty()) {
        throw new IllegalArgumentException("At least one photo is required.");
      }
      if (coverPhotoIndex < 0 || coverPhotoIndex >= photos.size()) {
        throw new IllegalArgumentException(
            "coverPhotoIndex must be within the photo list.");
      }
    }
  }

  /** Immutable server-ready listing payload containing verified uploaded media IDs. */
  public record PendingListing(
      String submissionId,
      String name,
      String description,
      String category,
      String location,
      List<Long> mediaIds,
      long coverMediaId,
      long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Long sessionId,
      ItemDetails details,
      ListingContact contact) {
    /** Validates required fields and defensively copies the ordered media ID list. */
    public PendingListing {
      Objects.requireNonNull(submissionId, "submissionId");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(category, "category");
      Objects.requireNonNull(startTimeUtc, "startTimeUtc");
      Objects.requireNonNull(endTimeUtc, "endTimeUtc");
      Objects.requireNonNull(mediaIds, "mediaIds");
      mediaIds = List.copyOf(mediaIds);
      if (mediaIds.isEmpty()) {
        throw new IllegalArgumentException("At least one media ID is required.");
      }
    }
  }

  /**
   * Uploads gallery photos in selection order and builds a reusable listing snapshot.
   *
   * @param client connected and authenticated auction client
   * @param submission immutable form snapshot for one logical submission
   * @return server-ready payload containing ordered media IDs and the cover media ID
   * @throws IOException if file reading or an upload fails
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if an upload request times out
   */
  public static PendingListing uploadGallery(
      AuctionClient client, PendingSubmission submission)
      throws IOException, InterruptedException, TimeoutException {
    return uploadGallery(client, submission, new HashMap<>());
  }

  /**
   * Uploads gallery photos in selection order, skipping photo indexes already present in the
   * progress map.
   *
   * @param client connected and authenticated auction client
   * @param submission immutable form snapshot for one logical submission
   * @param uploadedMediaIds caller-retained map of photo indexes already uploaded for this
   *     submission
   * @return server-ready payload containing ordered media IDs and the cover media ID
   * @throws IOException if file reading or an upload fails
   * @throws InterruptedException if interrupted or canceled while uploading
   * @throws TimeoutException if an upload request times out
   */
  public static PendingListing uploadGallery(
      AuctionClient client,
      PendingSubmission submission,
      Map<Integer, Long> uploadedMediaIds)
      throws IOException, InterruptedException, TimeoutException {

    Objects.requireNonNull(client, "client");
    Objects.requireNonNull(submission, "submission");
    Objects.requireNonNull(uploadedMediaIds, "uploadedMediaIds");

    List<File> photos = submission.photos();

    // Validate all pending photos before uploading.
    for (int index = 0; index < photos.size(); index++) {
      throwIfInterrupted();

      if (uploadedMediaIds.get(index) == null) {
        File photo = photos.get(index);
        long size = Files.size(photo.toPath());

        if (size == 0 || size > MAX_MEDIA_BYTES) {
          throw new IOException(
              photo.getName()
                  + " must be between 1 byte and 10 MiB.");
        }
      }
    }

    // Upload photos and preserve their original order.
    List<Long> mediaIds = new ArrayList<>(photos.size());

    for (int index = 0; index < photos.size(); index++) {
      throwIfInterrupted();

      Long mediaId = uploadedMediaIds.get(index);

      if (mediaId == null) {
        byte[] imageBytes =
            Files.readAllBytes(photos.get(index).toPath());

        mediaId = client.uploadMedia(imageBytes).mediaId();

        uploadedMediaIds.put(index, mediaId);
      }

      mediaIds.add(mediaId);
    }

    throwIfInterrupted();

    Set<Long> uniqueMediaIds = new HashSet<>();

    for (Long mediaId : mediaIds) {
      if (mediaId == null
          || mediaId <= 0
          || !uniqueMediaIds.add(mediaId)) {

        throw new IllegalStateException(
            "Uploaded gallery media IDs must be unique positive IDs.");
      }
    }

    long coverMediaId =
        mediaIds.get(submission.coverPhotoIndex());

    return new PendingListing(
        submission.submissionId(),
        submission.name(),
        submission.description(),
        submission.category(),
        submission.location(),
        mediaIds,
        coverMediaId,
        submission.startingPrice(),
        submission.startTimeUtc(),
        submission.endTimeUtc(),
        submission.sessionId(),
        submission.details(),
        submission.contact());
  }

  private static void throwIfInterrupted() throws InterruptedException {
    if (Thread.currentThread().isInterrupted()) {
      throw new InterruptedException("Listing upload was cancelled.");
    }
  }

  /**
   * Submits an already-uploaded listing snapshot through the shared socket connection.
   *
   * @param listing immutable server-ready listing payload
   * @return persisted listing snapshot
   * @throws IOException if the listing request fails
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the listing request times out
   */
  public static AuctionServiceGateway.ListingSnapshot createListing(PendingListing listing)
      throws IOException, InterruptedException, TimeoutException {
    return createListing(SocketClientManager.getClient(), listing);
  }

  /**
   * Submits an already-uploaded listing snapshot through a specific {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @param listing immutable server-ready listing payload
   * @return persisted listing snapshot
   * @throws IOException if the listing request fails
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the listing request times out
   */
  public static AuctionServiceGateway.ListingSnapshot createListing(
      AuctionClient client, PendingListing listing)
      throws IOException, InterruptedException, TimeoutException {
    Objects.requireNonNull(client, "client");
    Objects.requireNonNull(listing, "listing");
    return client.createListing(
        listing.submissionId(),
        listing.name(),
        listing.description(),
        listing.category(),
        listing.location(),
        listing.mediaIds(),
        listing.coverMediaId(),
        listing.startingPrice(),
        listing.startTimeUtc(),
        listing.endTimeUtc(),
        listing.sessionId(),
        listing.details(),
        listing.contact());
  }

  /**
   * Uploads gallery images and submits an atomic listing through the shared socket connection.
   *
   * @return persisted listing snapshot
   * @throws IOException if file reading, upload, or listing creation fails
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if any upload or listing request times out
   */
  public static AuctionServiceGateway.ListingSnapshot submitListing(
      String submissionId,
      String name,
      String description,
      String category,
      String location,
      List<File> photos,
      File coverPhoto,
      long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Long sessionId,
      ItemDetails details,
      ListingContact contact)
      throws IOException, InterruptedException, TimeoutException {
    return submitListing(
        SocketClientManager.getClient(),
        submissionId,
        name,
        description,
        category,
        location,
        photos,
        coverPhoto,
        startingPrice,
        startTimeUtc,
        endTimeUtc,
        sessionId,
        details,
        contact);
  }

  /**
   * Uploads gallery images and submits an atomic listing through a specific {@link AuctionClient}.
   *
   * @return persisted listing snapshot
   * @throws IOException if file reading, upload, or listing creation fails
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if any upload or listing request times out
   */
  public static AuctionServiceGateway.ListingSnapshot submitListing(
      AuctionClient client,
      String submissionId,
      String name,
      String description,
      String category,
      String location,
      List<File> photos,
      File coverPhoto,
      long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Long sessionId,
      ItemDetails details,
      ListingContact contact)
      throws IOException, InterruptedException, TimeoutException {
    int coverPhotoIndex = 0;
    if (photos != null && coverPhoto != null) {
      int foundIndex = photos.indexOf(coverPhoto);
      if (foundIndex >= 0) {
        coverPhotoIndex = foundIndex;
      }
    }
    PendingSubmission submission = new PendingSubmission(
        submissionId,
        name,
        description,
        category,
        location,
        startingPrice,
        startTimeUtc,
        endTimeUtc,
        sessionId,
        details,
        contact,
        photos,
        coverPhotoIndex);
    PendingListing listing = uploadGallery(client, submission);
    return createListing(client, listing);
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
   * Updates the authenticated user's profile fields using the shared socket connection.
   *
   * @param displayName optional new display name
   * @param email optional new email address
   * @param phone optional new phone number
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateCurrentUserProfile(
      String displayName, String email, String phone)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return updateCurrentUserProfile(SocketClientManager.getClient(), displayName, email, phone);
  }

  /**
   * Updates the authenticated user's profile fields through a specific {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @param displayName optional new display name
   * @param email optional new email address
   * @param phone optional new phone number
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateCurrentUserProfile(
      AuctionClient client, String displayName, String email, String phone)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");
    AuctionMessage request
        = AuctionMessage.updateCurrentUserProfile(
        client.nextRequestId(), displayName, email, phone, null);
    AuctionMessage response
        = client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(response, MessageType.USER_PROFILE, "UPDATE_CURRENT_USER_PROFILE");
    return parseUserProfile(response.getPayload());
  }

  /**
   * Updates the authenticated user's avatar to an already-uploaded READY media ID.
   *
   * @param mediaId verified media ID owned by the authenticated user
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateCurrentUserAvatar(long mediaId)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return updateCurrentUserAvatar(SocketClientManager.getClient(), mediaId);
  }

  /**
   * Updates the authenticated user's avatar to an already-uploaded READY media ID through a
   * specific {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @param mediaId verified media ID owned by the authenticated user
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateCurrentUserAvatar(
      AuctionClient client, long mediaId)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");
    AuctionMessage request
        = AuctionMessage.updateCurrentUserAvatar(client.nextRequestId(), mediaId);
    AuctionMessage response
        = client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(response, MessageType.USER_PROFILE, "UPDATE_CURRENT_USER_AVATAR");
    return parseUserProfile(response.getPayload());
  }

  /**
   * Uploads an image file and sets it as the authenticated user's avatar using the shared client.
   *
   * @param imageFile local JPEG or PNG image file
   * @return the updated profile snapshot
   * @throws IOException if file reading, upload, or avatar update fails
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateAvatar(Path imageFile)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return updateAvatar(SocketClientManager.getClient(), imageFile);
  }

  /**
   * Uploads an image file and sets it as the authenticated user's avatar through a specific
   * {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @param imageFile local JPEG or PNG image file
   * @return the updated profile snapshot
   * @throws IOException if file reading, upload, or avatar update fails
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile updateAvatar(
      AuctionClient client, Path imageFile)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");
    Objects.requireNonNull(imageFile, "imageFile");
    byte[] imageBytes = Files.readAllBytes(imageFile);
    long mediaId = client.uploadMedia(imageBytes).mediaId();
    return updateCurrentUserAvatar(client, mediaId);
  }

  /**
   * Changes the authenticated user's login username using the shared socket connection.
   *
   * @param newUsername replacement unique username
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile changeUsername(String newUsername)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return changeUsername(SocketClientManager.getClient(), newUsername);
  }

  /**
   * Changes the authenticated user's login username through a specific {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @param newUsername replacement unique username
   * @return the updated profile snapshot
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionServiceGateway.UserProfile changeUsername(
      AuctionClient client, String newUsername)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(client, "client");
    AuctionMessage request =
        AuctionMessage.changeUsername(client.nextRequestId(), newUsername);
    AuctionMessage response =
        client.sendAndAwait(request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    validateResponse(response, MessageType.USER_PROFILE, "CHANGE_USERNAME");
    return parseUserProfile(response.getPayload());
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

  /**
   * Fetches the authenticated seller's inventory and auction history using the shared client.
   *
   * @return owned items and their associated auctions
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<AuctionClient.MySellingItem> listMySelling()
      throws IOException, InterruptedException, TimeoutException {
    return listMySelling(SocketClientManager.getClient());
  }

  /**
   * Fetches the authenticated seller's inventory and auction history via a specific client.
   *
   * @param client connected and authenticated auction client
   * @return owned items and their associated auctions
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<AuctionClient.MySellingItem> listMySelling(AuctionClient client)
      throws IOException, InterruptedException, TimeoutException {
    return Objects.requireNonNull(client, "client").listMySelling();
  }

  /**
   * Adds an item to the authenticated user's favorites using the shared socket connection.
   *
   * @param itemId persisted item ID to favorite
   * @return {@code true} if newly added, {@code false} if already favorited
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static boolean addFavorite(long itemId)
      throws IOException, InterruptedException, TimeoutException {
    return addFavorite(SocketClientManager.getClient(), itemId);
  }

  /**
   * Adds an item to the authenticated user's favorites through a specific {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @param itemId persisted item ID to favorite
   * @return {@code true} if newly added, {@code false} if already favorited
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static boolean addFavorite(AuctionClient client, long itemId)
      throws IOException, InterruptedException, TimeoutException {
    return Objects.requireNonNull(client, "client").addFavorite(itemId);
  }

  /**
   * Removes an item from the authenticated user's favorites using the shared socket connection.
   *
   * @param itemId persisted item ID to remove
   * @return {@code true} if removed, {@code false} if it was not favorited
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static boolean removeFavorite(long itemId)
      throws IOException, InterruptedException, TimeoutException {
    return removeFavorite(SocketClientManager.getClient(), itemId);
  }

  /**
   * Removes an item from the authenticated user's favorites via a specific {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @param itemId persisted item ID to remove
   * @return {@code true} if removed, {@code false} if it was not favorited
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static boolean removeFavorite(AuctionClient client, long itemId)
      throws IOException, InterruptedException, TimeoutException {
    return Objects.requireNonNull(client, "client").removeFavorite(itemId);
  }

  /**
   * Fetches the authenticated user's favorite items using the shared socket connection.
   *
   * @return saved favorite items
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<AuctionClient.MyFavoriteItem> listMyFavorites()
      throws IOException, InterruptedException, TimeoutException {
    return listMyFavorites(SocketClientManager.getClient());
  }

  /**
   * Fetches the authenticated user's favorite items through a specific {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @return saved favorite items
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<AuctionClient.MyFavoriteItem> listMyFavorites(AuctionClient client)
      throws IOException, InterruptedException, TimeoutException {
    return Objects.requireNonNull(client, "client").listMyFavorites();
  }

  /**
   * Fetches the authenticated user's won lots (shopping cart) using the shared socket connection.
   *
   * @return finished auctions won by the authenticated user
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<AuctionClient.MyWonLot> listMyWonLots()
      throws IOException, InterruptedException, TimeoutException {
    return listMyWonLots(SocketClientManager.getClient());
  }

  /**
   * Fetches the authenticated user's won lots (shopping cart) via a specific {@link AuctionClient}.
   *
   * @param client connected and authenticated auction client
   * @return finished auctions won by the authenticated user
   * @throws IOException if communication fails or the server returns an error
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws TimeoutException if the server does not respond in time
   */
  public static List<AuctionClient.MyWonLot> listMyWonLots(AuctionClient client)
      throws IOException, InterruptedException, TimeoutException {
    return Objects.requireNonNull(client, "client").listMyWonLots();
  }

  // --- HELPERS ---
  /**
   * Handles unsolicited server messages and dispatches session item updates.
   *
   * @param message message received from the server
   */
  private static void handleServerMessage(AuctionMessage message) {
    if (message == null || message.getType() != MessageType.ITEM_LIST_UPDATED) {
      return;
    }

    try {
      JsonObject payload = message.getPayload();
      long sessionId = payload.get("sessionId").getAsLong();

      CopyOnWriteArrayList<Consumer<List<AuctionServiceGateway.AuctionListItem>>> listeners =
          sessionItemListeners.get(sessionId);

      if (listeners == null || listeners.isEmpty()) {
        return;
      }

      List<AuctionServiceGateway.AuctionListItem> updatedItems =
          parseAuctionSessionItems(payload);

      for (Consumer<List<AuctionServiceGateway.AuctionListItem>> listener : listeners) {
        try {
          listener.accept(updatedItems);
        } catch (RuntimeException e) {
          // One UI listener must not interrupt delivery to other listeners.
        }
      }
    } catch (IOException | RuntimeException e) {
      // Ignore malformed update messages and keep the socket reader alive.
    }
  }

  /**
   * Parses the item list contained in an AUCTION_ITEM_LIST or ITEM_LIST_UPDATED payload.
   *
   * @param payload server response or event payload
   * @return immutable list of auction items
   * @throws IOException if an item has an invalid payload
   */
  static List<AuctionServiceGateway.AuctionListItem> parseAuctionSessionItems(
      JsonObject payload) throws IOException {

    if (payload == null
        || !payload.has("items")
        || payload.get("items").isJsonNull()) {
      return List.of();
    }

    JsonArray array = payload.getAsJsonArray("items");
    List<AuctionServiceGateway.AuctionListItem> items = new ArrayList<>(array.size());

    for (JsonElement element : array) {
      if (element == null || !element.isJsonObject()) {
        continue;
      }

      JsonObject item = element.getAsJsonObject();

      try {
        items.add(new AuctionServiceGateway.AuctionListItem(
            item.get("auctionId").getAsLong(),
            item.get("itemId").getAsLong(),
            readRequiredString(item, "itemName"),
            readOptionalString(item, "category"),
            readOptionalString(item, "location"),
            readOptionalString(item, "imagePath"),
            item.get("sellerId").getAsLong(),
            item.get("startingPrice").getAsLong(),
            item.get("currentPrice").getAsLong(),
            readRequiredString(item, "status"),
            readRequiredString(item, "startTimeUtc"),
            readRequiredString(item, "endTimeUtc"),
            item.get("bidCount").getAsInt(),
            readOptionalLong(item, "highestBidderId"),
            readOptionalLong(item, "sessionId"),
            readOptionalLong(item, "coverMediaId")));
      } catch (RuntimeException e) {
        throw new IOException("Invalid auction session item payload: " + item, e);
      }
    }

    return List.copyOf(items);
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

  private static AuctionSession parseAuctionSession(
      JsonObject jsonObject) throws IOException {

    try {
      String description =
          readOptionalString(jsonObject, "description");

      return new AuctionSession(
          jsonObject.get("sessionId").getAsLong(),
          readRequiredString(jsonObject, "name"),
          (description == null) ? "" : description,
          readOptionalString(jsonObject, "location"),
          readOptionalString(jsonObject, "viewingTime"),
          readRequiredString(jsonObject, "category"),
          Instant.parse(
              readRequiredString(jsonObject, "startTimeUtc")),
          Instant.parse(
              readRequiredString(jsonObject, "endTimeUtc")),
          Instant.parse(
              readRequiredString(jsonObject, "submissionDeadlineUtc")),
          jsonObject.get("maxLots").getAsInt(),
          jsonObject.get("currentLots").getAsInt(),
          readRequiredString(jsonObject, "status"));

    } catch (RuntimeException e) {
      throw new IOException(
          "Invalid auction session payload: " + jsonObject, e);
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
          parseAvatarMetadata(payload),
          readStringList(payload, "roles"));
    } catch (RuntimeException e) {
      throw new IOException("Invalid USER_PROFILE payload: " + payload, e);
    }
  }

  private static AuctionServiceGateway.AvatarMetadata parseAvatarMetadata(JsonObject payload) {
    JsonElement value = payload.get("avatarMetadata");
    if (value == null || value.isJsonNull()) {
      return null;
    }
    JsonObject metadata = value.getAsJsonObject();
    return new AuctionServiceGateway.AvatarMetadata(
        metadata.get("mediaId").getAsLong(),
        metadata.get("sizeBytes").getAsLong(),
        metadata.get("contentType").getAsString(),
        metadata.get("sha256").getAsString());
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

  /**
   * Retrieves public details of an auction lot.
   *
   * @param auctionId auction identifier
   * @return public lot details
   */
  public static JsonObject getPublicLotDetail(long auctionId)
      throws IOException, InterruptedException,
      ExecutionException, TimeoutException {

    AuctionClient client = SocketClientManager.getClient();

    AuctionMessage request = AuctionMessage.getPublicLotDetail(
        client.nextRequestId(), auctionId);

    AuctionMessage response = client.sendAndAwait(
        request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(
        response,
        MessageType.PUBLIC_LOT_DETAIL,
        "GET_PUBLIC_LOT_DETAIL");

    return response.getPayload();
  }

  /**
   * Retrieves the accepted bids of an auction.
   *
   * @param auctionId auction identifier
   * @return chronological bid history
   */
  public static JsonArray getBidHistory(long auctionId)
      throws IOException, InterruptedException,
      ExecutionException, TimeoutException {

    AuctionClient client = SocketClientManager.getClient();

    AuctionMessage request = AuctionMessage.getBidHistory(
        client.nextRequestId(), auctionId);

    AuctionMessage response = client.sendAndAwait(
        request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(
        response,
        MessageType.BID_HISTORY,
        "GET_BID_HISTORY");

    return response.getPayload().getAsJsonArray("bids");
  }

  /** Retrieves the lots belonging to an auction session. */
  public static List<AuctionLot> listSessionLots(long sessionId)
      throws IOException, InterruptedException,
      ExecutionException, TimeoutException {

    return listAllLots().stream()
        .filter(lot -> lot.sessionId() != null
            && lot.sessionId() == sessionId)
        .toList();
  }

  /** Retrieves all lots exposed by the public auction list. */
  public static List<AuctionLot> listAllLots()
      throws IOException, InterruptedException,
      ExecutionException, TimeoutException {

    AuctionClient client = SocketClientManager.getClient();

    AuctionMessage request =
        AuctionMessage.listAuctions(client.nextRequestId());

    AuctionMessage response = client.sendAndAwait(
        request, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

    validateResponse(
        response, MessageType.AUCTION_LIST, "LIST_AUCTIONS");

    JsonArray auctions =
        response.getPayload().getAsJsonArray("auctions");

    List<AuctionLot> lots = new ArrayList<>();

    if (auctions == null) {
      return List.of();
    }

    for (JsonElement element : auctions) {

      JsonObject item = element.getAsJsonObject();

      lots.add(new AuctionLot(
          item.get("auctionId").getAsLong(),
          item.get("itemId").getAsLong(),
          readNullableLong(item, "sessionId"),
          readRequiredString(item, "itemName"),
          readOptionalString(item, "description"),
          readOptionalString(item, "category"),
          readOptionalString(item, "location"),
          readNullableLong(item, "coverMediaId"),
          item.get("startingPrice").getAsLong(),
          item.get("currentPrice").getAsLong(),
          readNullableLong(item, "minimumNextBid"),
          readRequiredString(item, "status"),
          Instant.parse(
              readRequiredString(item, "startTimeUtc")),
          Instant.parse(
              readRequiredString(item, "endTimeUtc")),
          item.get("bidCount").getAsInt()));
    }

    return List.copyOf(lots);
  }

  private static Long readNullableLong(
      JsonObject object, String key) {

    JsonElement value = object.get(key);

    return value == null || value.isJsonNull()
        ? null : value.getAsLong();
  }

  /** Retrieves the latest public details of a lot. */
  public static AuctionLot loadPublicLot(long auctionId)
      throws IOException, InterruptedException,
      ExecutionException, TimeoutException {

    JsonObject item = getPublicLotDetail(auctionId);

    return new AuctionLot(
        item.get("auctionId").getAsLong(),
        item.get("itemId").getAsLong(),
        readNullableLong(item, "sessionId"),
        readRequiredString(item, "itemName"),
        readOptionalString(item, "description"),
        readOptionalString(item, "category"),
        readOptionalString(item, "location"),
        readNullableLong(item, "coverMediaId"),
        item.get("startingPrice").getAsLong(),
        item.get("currentPrice").getAsLong(),
        readNullableLong(item, "minimumNextBid"),
        readRequiredString(item, "status"),
        Instant.parse(
            readRequiredString(item, "startTimeUtc")),
        Instant.parse(
            readRequiredString(item, "endTimeUtc")),
        item.get("bidCount").getAsInt());
  }
}
