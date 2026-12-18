package com.auction.network;

import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Handles the lifecycle of a TCP client connection.
 *
 * <p>This class reads incoming messages, dispatches requests to the service
 * gateway, manages client subscriptions, and sends responses or real-time
 * auction events.</p>
 */
public class ClientHandler implements Runnable, AutoCloseable {
  private final Socket socket;
  private final AuctionServer server;
  private final AuctionServiceGateway gateway;
  private final MessageCodec codec;
  private final ConnectionWriter writer;
  private final ClientSession session;
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private final Object subscriptionLock = new Object();
  private volatile boolean running = true;

  /**
   * Creates a handler for a newly accepted client socket.
   *
   * @param socket the client's TCP socket
   * @param server the auction server managing client connections and subscriptions
   * @param gateway the gateway used to access auction business services
   * @param codec the protocol message encoder and decoder
   * @throws IOException if the socket output stream cannot be opened
   */
  public ClientHandler(
      Socket socket,
      AuctionServer server,
      AuctionServiceGateway gateway,
      MessageCodec codec)
      throws IOException {
    this.socket = Objects.requireNonNull(socket, "socket must be non-null.");
    this.server = Objects.requireNonNull(server, "server must be non-null.");
    this.gateway = Objects.requireNonNull(gateway, "gateway must be non-null.");
    this.codec = Objects.requireNonNull(codec, "codec must be non-null.");
    this.writer = new ConnectionWriter(socket.getOutputStream(), codec);
    this.session = new ClientSession(UUID.randomUUID().toString());
  }

  /**
   * Returns the connection session associated with this client.
   *
   * @return the client's connection session
   */
  public ClientSession getSession() {
    return session;
  }

  @Override
  public void run() {
    try (InputStream in = new BufferedInputStream(socket.getInputStream())) {
      while (running && !closed.get()) {
        AuctionMessage message;

        try {
          message = codec.readMessage(in);
        } catch (MessageCodec.MessageTooLargeException e) {
          sendSafe(AuctionMessage.error(null, e.getErrorCode(), e.getMessage()));
          break; // Quá 64 KiB -> đóng kết nối ngay theo [CONTRACT 3.1]
        } catch (MessageCodec.ProtocolException e) {
          sendSafe(AuctionMessage.error(null, e.getErrorCode(), e.getMessage()));
          continue;
        }

        if (message == null) {
          break; // Client EOF sạch
        }

        handleMessage(message);
      }
    } catch (IOException _) {
      // Bỏ qua lỗi I/O khi client ngắt kết nối đột ngột hoặc socket đã bị đóng
    } finally {
      close();
    }
  }

  private void handleMessage(AuctionMessage message) {
    String requestId = message.getRequestId();

    if (requestId == null || requestId.isBlank()) {
      sendSafe(AuctionMessage.error(
          null,
          AuctionMessage.ERR_INVALID_REQUEST,
          "requestId is required."));
      return;
    }

    MessageType type = message.getType();
    JsonObject payload = message.getPayload();

    if (type == MessageType.DISCONNECT) {
      running = false;
      return;
    }

    try {
      // Các bản tin công khai (không yêu cầu đăng nhập)
      if (type == MessageType.REGISTER) {
        handleRegister(requestId, payload);
        return;
      }
      if (type == MessageType.AUTHENTICATE) {
        handleAuthenticate(requestId, payload);
        return;
      }
      if (type == MessageType.LIST_AUCTIONS) {
        handleListAuctions(requestId);
        return;
      }
      if (type == MessageType.LIST_AUCTION_SESSIONS) {
        handleListAuctionSessions(requestId);
        return;
      }
      if (type == MessageType.LIST_AUCTION_ITEMS) {
        handleListAuctionItems(requestId, payload);
        return;
      }
      if (type == MessageType.LEAVE_AUCTION_SESSION) {
        handleLeaveAuctionSession(requestId, payload);
        return;
      }
      if (type == MessageType.GET_PUBLIC_LOT_DETAIL) {
        handleGetPublicLotDetail(requestId, payload);
        return;
      }
      if (type == MessageType.GET_BID_HISTORY) {
        handleGetBidHistory(requestId, payload);
        return;
      }
      if (type == MessageType.GET_ITEM_MEDIA_GALLERY) {
        handleGetItemMediaGallery(requestId, payload);
        return;
      }
      if (type == MessageType.DOWNLOAD_MEDIA_CHUNK) {
        handleDownloadMediaChunk(requestId, payload);
        return;
      }

      // Chặn toàn bộ thao tác cần xác thực bên dưới
      if (!session.isAuthenticated()) {
        sendSafe(AuctionMessage.error(
            requestId,
            AuctionMessage.ERR_UNAUTHENTICATED,
            "Authentication required."));
        return;
      }

      switch (type) {
        case GET_CURRENT_USER_PROFILE:
          handleGetCurrentUserProfile(requestId);
          break;
        case LIST_MY_SELLING:
          handleListMySelling(requestId);
          break;
        case ADD_FAVORITE:
          handleAddFavorite(requestId, payload);
          break;
        case REMOVE_FAVORITE:
          handleRemoveFavorite(requestId, payload);
          break;
        case LIST_MY_FAVORITES:
          handleListMyFavorites(requestId);
          break;
        case LIST_MY_WON_LOTS:
          handleListMyWonLots(requestId);
          break;
        case UPDATE_CURRENT_USER_PROFILE:
          handleUpdateCurrentUserProfile(requestId, payload);
          break;
        case UPDATE_CURRENT_USER_AVATAR:
          handleUpdateCurrentUserAvatar(requestId, payload);
          break;
        case CHANGE_USERNAME:
          handleChangeUsername(requestId, payload);
          break;
        case CHANGE_PASSWORD:
          handleChangePassword(requestId, payload);
          break;
        case START_MEDIA_UPLOAD:
          handleStartMediaUpload(requestId, payload);
          break;
        case APPEND_MEDIA_CHUNK:
          handleAppendMediaChunk(requestId, payload);
          break;
        case COMPLETE_MEDIA_UPLOAD:
          handleCompleteMediaUpload(requestId, payload);
          break;
        case CREATE_ITEM:
          handleCreateItem(requestId, payload);
          break;
        case UPDATE_ITEM:
          handleUpdateItem(requestId, payload);
          break;
        case DELETE_ITEM:
          handleDeleteItem(requestId, payload);
          break;
        case CREATE_AUCTION:
          handleCreateAuction(requestId, payload);
          break;
        case CREATE_LISTING:
          handleCreateListing(requestId, payload);
          break;
        case GET_AUCTION:
          handleGetAuction(requestId, payload);
          break;
        case JOIN_AUCTION:
          handleJoinAuction(requestId, payload);
          break;
        case LEAVE_AUCTION:
          handleLeaveAuction(requestId, payload);
          break;
        case SUBSCRIBE_SESSION:
          handleSubscribeSession(requestId, payload);
          break;
        case UNSUBSCRIBE_SESSION:
          handleUnsubscribeSession(requestId, payload);
          break;
        case CREATE_AUCTION_SESSION:
          handleCreateAuctionSession(requestId, payload);
          break;
        case PLACE_BID:
          handlePlaceBid(requestId, payload);
          break;
        default:
          sendSafe(AuctionMessage.error(
              requestId,
              AuctionMessage.ERR_INVALID_REQUEST,
              "Unsupported message type: " + type + "."));
          break;
      }
    } catch (MessageCodec.ProtocolException e) {
      sendSafe(AuctionMessage.error(requestId, e.getErrorCode(), e.getMessage()));
    } catch (AuctionServiceGateway.ServiceException e) {
      sendSafe(AuctionMessage.error(requestId, e.getErrorCode(), e.getMessage()));
    } catch (Exception e) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_INTERNAL_ERROR,
          "Internal server error."));
    }
  }

  /**
   * Notifies all connected clients that an auction session has been updated.
   *
   * <p>The notification is only sent when the auction belongs to a session.
   * Clients can use this event to refresh the auction session list.</p>
   *
   * @param sessionId the ID of the affected auction session
   */
  private void broadcastAuctionSessionListUpdated(Long sessionId) {
    if (sessionId == null) {
      return;
    }

    JsonObject eventPayload = new JsonObject();
    eventPayload.addProperty("sessionId", sessionId);

    server.broadcastSessions(AuctionMessage.event(
        MessageType.SESSION_LIST_UPDATED, eventPayload));
  }

  /**
   * Notifies clients viewing the specified auction session that its item list
   * has changed.
   *
   * <p>The method reloads the latest auction list and broadcasts the refreshed
   * session-specific item list only to clients subscribed to that session.
   * A notification failure does not undo a listing that has already been
   * created successfully.</p>
   *
   * @param sessionId the ID of the auction session whose item list changed
   */
  private void broadcastAuctionSessionItemsChanged(long sessionId) {
    try {
      JsonObject payload = buildAuctionItemListPayload(sessionId);

      server.broadcastItems(
          sessionId,
          AuctionMessage.event(
              MessageType.ITEM_LIST_UPDATED,
              payload));

    } catch (AuctionServiceGateway.ServiceException e) {
      // The listing has already been created successfully.
      // Skip this notification if the updated item list cannot be retrieved.
    }
  }

  /**
   * Removes this client from an auction session's item-list subscriptions.
   *
   * @param requestId the ID of the incoming request
   * @param payload the request payload containing the session ID
   * @throws MessageCodec.ProtocolException if the session ID is missing,
   *         invalid, or not a positive integer
   */
  private void handleLeaveAuctionSession(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException {
    long sessionId = requireLong(payload, "sessionId");

    if (sessionId <= 0) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "sessionId must be a positive integer.");
    }

    synchronized (subscriptionLock) {
      session.removeSessionSubscription(sessionId);
      server.unsubscribeSession(sessionId, this);

      JsonObject responsePayload = new JsonObject();
      responsePayload.addProperty("left", true);
      responsePayload.addProperty("sessionId", sessionId);

      sendSafe(AuctionMessage.response(
          MessageType.LEAVE_AUCTION_SESSION_RESULT,
          requestId,
          responsePayload));
    }
  }

  private void handleRegister(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    String username = requireNonBlankString(payload, "username");
    String phone = requireNonBlankString(payload, "phone");
    String email = requireNonBlankString(payload, "email");
    String password = requireNonBlankString(payload, "password");

    AuctionServiceGateway.RegisterResult result
        = gateway.register(username, phone, email, password);

    sendSafe(AuctionMessage.response(MessageType.REGISTER_RESULT, requestId, result.toJson()));
  }

  private void handleAuthenticate(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {

    // A single TCP connection only accepts ONE authenticated account
    if (session.isAuthenticated()) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_FORBIDDEN,
          "This connection is already authenticated."));
      return;
    }

    String username = requireNonBlankString(payload, "username");
    String password = requireNonBlankString(payload, "password");

    AuctionServiceGateway.AuthResult result = gateway.authenticate(username, password);

    if (result.isAuthenticated()) {
      session.authenticate(result.getUserId(), result.getRole(), result.getDisplayName());
    }

    sendSafe(AuctionMessage.response(MessageType.AUTH_RESULT, requestId, result.toJson()));
  }

  private void handleGetCurrentUserProfile(String requestId)
      throws AuctionServiceGateway.ServiceException {
    AuctionServiceGateway.UserProfile profile
        = gateway.getCurrentUserProfile(session.getUserId());
    if (profile == null) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_NOT_FOUND,
          "User profile not found."));
      return;
    }

    sendSafe(AuctionMessage.response(MessageType.USER_PROFILE, requestId, profile.toJson()));
  }

  private void handleUpdateCurrentUserProfile(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    String displayName = optionalNonBlankString(payload, "displayName");
    String email = optionalNonBlankString(payload, "email");
    String phone = optionalNonBlankString(payload, "phone");
    if (displayName == null && email == null && phone == null) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "At least one profile field must be provided.");
    }

    AuctionServiceGateway.UserProfile profile = gateway.updateCurrentUserProfile(
        session.getUserId(), displayName, email, phone, null);
    session.updateDisplayName(profile.displayName());

    sendSafe(AuctionMessage.response(MessageType.USER_PROFILE, requestId, profile.toJson()));
  }

  private void handleUpdateCurrentUserAvatar(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long mediaId = requireLong(payload, "mediaId");
    if (mediaId <= 0) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Field mediaId must be a positive integer.");
    }
    AuctionServiceGateway.UserProfile profile =
        gateway.updateCurrentUserAvatar(session.getUserId(), mediaId);
    sendSafe(AuctionMessage.response(MessageType.USER_PROFILE, requestId, profile.toJson()));
  }

  private void handleChangeUsername(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    String username = requireNonBlankString(payload, "username");
    AuctionServiceGateway.UserProfile profile =
        gateway.changeUsername(session.getUserId(), username);
    sendSafe(AuctionMessage.response(MessageType.USER_PROFILE, requestId, profile.toJson()));
  }

  private void handleChangePassword(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    String currentPassword = requireNonBlankString(payload, "currentPassword");
    String newPassword = requireNonBlankString(payload, "newPassword");
    boolean changed =
        gateway.changePassword(session.getUserId(), currentPassword, newPassword);
    if (!changed) {
      throw new AuctionServiceGateway.ServiceException(
          AuctionMessage.ERR_CONFLICT, "Password was changed by another request.");
    }

    JsonObject responsePayload = new JsonObject();
    responsePayload.addProperty("changed", true);
    sendSafe(AuctionMessage.response(
        MessageType.CHANGE_PASSWORD_RESULT, requestId, responsePayload));
  }

  private void handleStartMediaUpload(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    if (!requireMediaUploadRole(requestId)) {
      return;
    }
    long expectedSizeBytes = requireLong(payload, "expectedSizeBytes");
    AuctionServiceGateway.MediaUploadSession upload =
        gateway.startMediaUpload(session.getUserId(), expectedSizeBytes);
    sendSafe(AuctionMessage.mediaUploadStarted(
        requestId,
        upload.mediaId(),
        upload.uploadId(),
        upload.expectedSizeBytes(),
        upload.nextOffset()));
  }

  private void handleAppendMediaChunk(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    if (!requireMediaUploadRole(requestId)) {
      return;
    }
    final String uploadId = requireNonBlankString(payload, "uploadId");
    final long byteOffset = requireLong(payload, "byteOffset");
    String dataBase64 = requireNonBlankString(payload, "dataBase64");
    int maxEncodedLength = ((24 * 1024 + 2) / 3) * 4;
    if (dataBase64.length() > maxEncodedLength) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Encoded media chunk is too large.");
    }
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(dataBase64);
    } catch (IllegalArgumentException malformedBase64) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Media chunk Base64 is invalid.");
    }
    if (bytes.length == 0 || bytes.length > 24 * 1024
        || !Base64.getEncoder().encodeToString(bytes).equals(dataBase64)) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Media chunk size or Base64 encoding is invalid.");
    }
    AuctionServiceGateway.MediaChunkProgress progress =
        gateway.appendMediaChunk(session.getUserId(), uploadId, byteOffset, bytes);
    sendSafe(AuctionMessage.mediaChunkAppended(
        requestId, progress.uploadId(), progress.nextOffset()));
  }

  private void handleCompleteMediaUpload(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    if (!requireMediaUploadRole(requestId)) {
      return;
    }
    String uploadId = requireNonBlankString(payload, "uploadId");
    AuctionServiceGateway.CompletedMedia completed =
        gateway.completeMediaUpload(session.getUserId(), uploadId);
    sendSafe(AuctionMessage.mediaUploadCompleted(
        requestId,
        completed.mediaId(),
        completed.uploadId(),
        completed.sizeBytes(),
        completed.contentType(),
        completed.sha256()));
  }

  private void handleGetItemMediaGallery(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long itemId = requireLong(payload, "itemId");
    Long userId = session.isAuthenticated() ? session.getUserId() : null;
    String role = session.isAuthenticated() ? session.getRole() : null;
    List<AuctionServiceGateway.GalleryMedia> gallery =
        gateway.getItemMediaGallery(itemId, userId, role);
    JsonArray media = new JsonArray();
    for (AuctionServiceGateway.GalleryMedia entry : gallery) {
      JsonObject item = new JsonObject();
      item.addProperty("mediaId", entry.mediaId());
      item.addProperty("position", entry.position());
      item.addProperty("isCover", entry.isCover());
      item.addProperty("contentType", entry.contentType());
      item.addProperty("sizeBytes", entry.sizeBytes());
      item.addProperty("sha256", entry.sha256());
      media.add(item);
    }
    sendSafe(AuctionMessage.itemMediaGallery(requestId, media));
  }

  private void handleDownloadMediaChunk(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long mediaId = requireLong(payload, "mediaId");
    long offset = requireLong(payload, "offset");
    Long userId = session.isAuthenticated() ? session.getUserId() : null;
    String role = session.isAuthenticated() ? session.getRole() : null;
    AuctionServiceGateway.MediaDownloadChunk chunk =
        gateway.downloadMediaChunk(mediaId, offset, userId, role);
    AuctionMessage response = AuctionMessage.mediaChunkDownloaded(
        requestId, chunk.mediaId(), chunk.offset(), chunk.nextOffset(), chunk.data());
    // Encoding here applies the same actual UTF-8 envelope limit as all other responses.
    try {
      codec.encode(response);
    } catch (IllegalArgumentException oversizedResponse) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_CONFLICT,
          "Media chunk exceeds the maximum response size."));
      return;
    }
    sendSafe(response);
  }

  private boolean requireMediaUploadRole(String requestId) {
    String role = session.getRole();
    if ("SELLER".equalsIgnoreCase(role)
        || "BIDDER".equalsIgnoreCase(role)
        || "ADMIN".equalsIgnoreCase(role)) {
      return true;
    }

    sendSafe(AuctionMessage.error(
        requestId,
        AuctionMessage.ERR_FORBIDDEN,
        "Only SELLER, BIDDER, or ADMIN can upload media."));
    return false;
  }

  private void handleCreateItem(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    String role = session.getRole();
    if (!"SELLER".equalsIgnoreCase(role) && !"ADMIN".equalsIgnoreCase(role)) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_FORBIDDEN,
          "Only SELLER or ADMIN can create items."));
      return;
    }
    String name = requireNonBlankString(payload, "name");
    String category = requireNonBlankString(payload, "category");
    String description = optionalString(payload, "description");
    String location = optionalString(payload, "location");
    String imagePath = optionalString(payload, "imagePath");
    String ownerName = requireNonBlankString(payload, "ownerName");
    String ownerEmail = requireNonBlankString(payload, "ownerEmail");
    String ownerPhone = requireNonBlankString(payload, "ownerPhone");

    AuctionServiceGateway.ItemSnapshot snapshot = gateway.createItem(
        session.getUserId(),
        name,
        description,
        category,
        location,
        imagePath,
        ownerName,
        ownerEmail,
        ownerPhone);
    sendSafe(AuctionMessage.response(MessageType.ITEM_CREATED, requestId, snapshot.toJson()));
  }

  private void handleUpdateItem(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    String role = session.getRole();
    if (!"SELLER".equalsIgnoreCase(role) && !"ADMIN".equalsIgnoreCase(role)) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_FORBIDDEN,
          "Only SELLER or ADMIN can update items."));
      return;
    }
    long itemId = requireLong(payload, "itemId");
    String name = requireNonBlankString(payload, "name");
    String category = requireNonBlankString(payload, "category");
    String description = optionalString(payload, "description");
    String location = optionalString(payload, "location");
    String imagePath = optionalString(payload, "imagePath");
    String ownerName = requireNonBlankString(payload, "ownerName");
    String ownerEmail = requireNonBlankString(payload, "ownerEmail");
    String ownerPhone = requireNonBlankString(payload, "ownerPhone");

    AuctionServiceGateway.ItemSnapshot snapshot = gateway.updateItem(
        session.getUserId(),
        itemId,
        name,
        description,
        category,
        location,
        imagePath,
        ownerName,
        ownerEmail,
        ownerPhone);
    sendSafe(AuctionMessage.response(MessageType.ITEM_UPDATED, requestId, snapshot.toJson()));
  }

  private void handleDeleteItem(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    String role = session.getRole();
    if (!"SELLER".equalsIgnoreCase(role) && !"ADMIN".equalsIgnoreCase(role)) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_FORBIDDEN,
          "Only SELLER or ADMIN can delete items."));
      return;
    }
    long itemId = requireLong(payload, "itemId");
    AuctionServiceGateway.ItemSnapshot snapshot =
        gateway.deleteItem(session.getUserId(), itemId);
    sendSafe(AuctionMessage.response(MessageType.ITEM_DELETED, requestId, snapshot.toJson()));
  }

  private void handleCreateAuction(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    // Chặn tài khoản không có quyền SELLER hoặc ADMIN tạo phiên đấu giá
    String role = session.getRole();
    if (!"SELLER".equalsIgnoreCase(role) && !"ADMIN".equalsIgnoreCase(role)) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_FORBIDDEN,
          "Only SELLER or ADMIN can create auctions."));
      return;
    }

    long itemId = requireLong(payload, "itemId");
    Long sessionId = optionalLong(payload, "sessionId");
    long startingPrice = requireLong(payload, "startingPrice");
    String startTimeUtc = requireNonBlankString(payload, "startTimeUtc");
    String endTimeUtc = requireNonBlankString(payload, "endTimeUtc");

    AuctionServiceGateway.AuctionSnapshot snapshot = gateway.createAuction(
        session.getUserId(),
        itemId,
        sessionId,
        startingPrice,
        startTimeUtc,
        endTimeUtc);

    sendSafe(AuctionMessage.response(MessageType.AUCTION_CREATED, requestId, snapshot.toJson()));

<<<<<<< HEAD
    // Broadcast session-level and item-level updates after successful lot creation
    if (sessionId != null) {
      server.broadcastSessionListUpdated(AuctionMessage.sessionListUpdated());
      server.broadcastItemListUpdated(
          sessionId, AuctionMessage.itemListUpdated(sessionId));
    }
=======
    if (sessionId != null) {
      broadcastAuctionSessionItemsChanged(sessionId);
    }
    broadcastAuctionSessionListUpdated(sessionId);
>>>>>>> origin/fix/media-authorization-tests
  }

  private void handleCreateListing(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    String role = session.getRole();
    if (!"SELLER".equalsIgnoreCase(role) && !"ADMIN".equalsIgnoreCase(role)) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_FORBIDDEN,
          "Only SELLER or ADMIN can create listings."));
      return;
    }

    String submissionId = requireNonBlankString(payload, "submissionId");
    String name = requireNonBlankString(payload, "name");
    String category = requireNonBlankString(payload, "category");
    String description = optionalString(payload, "description");
    String location = optionalString(payload, "location");
    List<Long> mediaIds = requireLongArray(payload, "mediaIds");
    long coverMediaId = requireLong(payload, "coverMediaId");
    long startingPrice = requireLong(payload, "startingPrice");
    String startTimeUtc = requireNonBlankString(payload, "startTimeUtc");
    String endTimeUtc = requireNonBlankString(payload, "endTimeUtc");
    Long sessionId = optionalLong(payload, "sessionId");
    ItemDetails details = parseOptionalDetails(payload);
    ListingContact contact = parseOptionalContact(payload);

    AuctionServiceGateway.ListingSnapshot listing = gateway.createListing(
        session.getUserId(),
        submissionId,
        name,
        description,
        category,
        location,
        mediaIds,
        coverMediaId,
        startingPrice,
        startTimeUtc,
        endTimeUtc,
        sessionId,
        details,
        contact);

    sendSafe(AuctionMessage.response(
        MessageType.LISTING_CREATED, requestId, listing.toJson()));

<<<<<<< HEAD
    // Broadcast session-level and item-level updates after successful lot creation
    if (sessionId != null) {
      server.broadcastSessionListUpdated(AuctionMessage.sessionListUpdated());
      server.broadcastItemListUpdated(
          sessionId, AuctionMessage.itemListUpdated(sessionId));
    }
=======
    if (sessionId != null) {
      broadcastAuctionSessionItemsChanged(sessionId);
    }
    broadcastAuctionSessionListUpdated(sessionId);
>>>>>>> origin/fix/media-authorization-tests
  }

  private void handleGetAuction(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long auctionId = requireLong(payload, "auctionId");
    AuctionServiceGateway.AuctionSnapshot snapshot = gateway.getAuction(auctionId);

    sendSafe(AuctionMessage.response(MessageType.AUCTION_STATE, requestId, snapshot.toJson()));
  }

  private void handleListAuctions(String requestId)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    List<AuctionServiceGateway.AuctionListItem> auctions = gateway.listAuctions();

    JsonArray auctionsArray = new JsonArray();
    if (auctions != null) {
      for (AuctionServiceGateway.AuctionListItem item : auctions) {
        auctionsArray.add(item.toJson());
      }
    }

    JsonObject respondPayload = new JsonObject();
    respondPayload.add("auctions", auctionsArray);

    sendSafe(AuctionMessage.response(MessageType.AUCTION_LIST, requestId, respondPayload));
  }

  private void handleListMySelling(String requestId)
      throws AuctionServiceGateway.ServiceException {
    String role = session.getRole();
    if (!"SELLER".equalsIgnoreCase(role) && !"ADMIN".equalsIgnoreCase(role)) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_FORBIDDEN,
          "Only SELLER or ADMIN can view seller inventory."));
      return;
    }

    List<AuctionServiceGateway.MySellingItem> items =
        gateway.listMySelling(session.getUserId());
    JsonArray itemArray = new JsonArray();
    items.forEach(item -> itemArray.add(item.toJson()));
    JsonObject payload = new JsonObject();
    payload.add("items", itemArray);
    AuctionMessage response =
        AuctionMessage.response(MessageType.MY_SELLING_LIST, requestId, payload);
    try {
      codec.encode(response);
    } catch (IllegalArgumentException oversizedResponse) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_CONFLICT,
          "Seller inventory exceeds the maximum response size."));
      return;
    }
    sendSafe(response);
  }

  private void handleGetPublicLotDetail(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long auctionId = requireLong(payload, "auctionId");

    AuctionServiceGateway.PublicLotDetail detail
        = gateway.getPublicLotDetail(auctionId);

    sendSafe(AuctionMessage.response(MessageType.PUBLIC_LOT_DETAIL, requestId, detail.toJson()));
  }

  private void handleGetBidHistory(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long auctionId = requireLong(payload, "auctionId");

    List<AuctionServiceGateway.BidHistoryEntry> history =
        gateway.getBidHistory(auctionId);
    boolean includeBidderId = session.isAuthenticated();

    JsonArray bidsArray = new JsonArray();
    for (AuctionServiceGateway.BidHistoryEntry bid : history) {
      bidsArray.add(bid.toJson(includeBidderId));
    }

    JsonObject responsePayload = new JsonObject();
    responsePayload.addProperty("auctionId", auctionId);
    responsePayload.add("bids", bidsArray);

    sendSafe(AuctionMessage.response(
        MessageType.BID_HISTORY,
        requestId,
        responsePayload));
  }

  private void handleAddFavorite(String requestId, JsonObject requestPayload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long itemId = requireLong(requestPayload, "itemId");
    boolean added = gateway.addFavorite(session.getUserId(), itemId);
    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", itemId);
    payload.addProperty("added", added);
    AuctionMessage response =
        AuctionMessage.response(MessageType.FAVORITE_ADDED, requestId, payload);
    try {
      codec.encode(response);
    } catch (IllegalArgumentException oversizedResponse) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_CONFLICT,
          "Favorite response exceeds the maximum response size."));
      return;
    }
    sendSafe(response);
  }

  private void handleRemoveFavorite(String requestId, JsonObject requestPayload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long itemId = requireLong(requestPayload, "itemId");
    boolean removed = gateway.removeFavorite(session.getUserId(), itemId);
    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", itemId);
    payload.addProperty("removed", removed);
    AuctionMessage response =
        AuctionMessage.response(MessageType.FAVORITE_REMOVED, requestId, payload);
    try {
      codec.encode(response);
    } catch (IllegalArgumentException oversizedResponse) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_CONFLICT,
          "Favorite response exceeds the maximum response size."));
      return;
    }
    sendSafe(response);
  }

  private void handleListMyFavorites(String requestId)
      throws AuctionServiceGateway.ServiceException {
    List<AuctionServiceGateway.MyFavoriteItem> favorites =
        gateway.listMyFavorites(session.getUserId());
    JsonArray itemArray = new JsonArray();
    favorites.forEach(item -> itemArray.add(item.toJson()));
    JsonObject payload = new JsonObject();
    payload.add("items", itemArray);
    AuctionMessage response =
        AuctionMessage.response(MessageType.MY_FAVORITES_LIST, requestId, payload);
    try {
      codec.encode(response);
    } catch (IllegalArgumentException oversizedResponse) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_CONFLICT,
          "Favorites exceed the maximum response size."));
      return;
    }
    sendSafe(response);
  }

  private void handleListMyWonLots(String requestId)
      throws AuctionServiceGateway.ServiceException {
    List<AuctionServiceGateway.MyWonLot> wonLots =
        gateway.listMyWonLots(session.getUserId());
    JsonArray lotArray = new JsonArray();
    wonLots.forEach(lot -> lotArray.add(lot.toJson()));
    JsonObject payload = new JsonObject();
    payload.add("items", lotArray);
    AuctionMessage response =
        AuctionMessage.response(MessageType.MY_WON_LOTS_LIST, requestId, payload);
    try {
      codec.encode(response);
    } catch (IllegalArgumentException oversizedResponse) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_CONFLICT,
          "Won-lots list exceeds the maximum response size."));
      return;
    }
    sendSafe(response);
  }

  private void handleListAuctionSessions(String requestId)
      throws AuctionServiceGateway.ServiceException {
    List<AuctionServiceGateway.AuctionSessionSnapshot> sessions
        = gateway.listAuctionSessions();

    JsonArray sessionsArray = new JsonArray();
    if (sessions != null) {
      for (AuctionServiceGateway.AuctionSessionSnapshot item : sessions) {
        sessionsArray.add(item.toJson());
      }
    }

    JsonObject responsePayload = new JsonObject();
    responsePayload.add("sessions", sessionsArray);

    sendSafe(AuctionMessage.response(
        MessageType.AUCTION_SESSION_LIST, requestId, responsePayload));
  }

  /**
   * Lấy danh sách item thuộc một Auction Session và đăng ký nhận cập nhật realtime.
   */
  private void handleListAuctionItems(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {

    long sessionId = requireLong(payload, "sessionId");

    if (sessionId <= 0) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "sessionId must be a positive integer.");
    }

    synchronized (subscriptionLock) {
      // Đăng ký trước khi lấy dữ liệu để tránh bỏ lỡ cập nhật trong lúc truy vấn.
      session.addSessionSubscription(sessionId);
      server.subscribeSession(sessionId, this);

      try {
        JsonObject responsePayload = buildAuctionItemListPayload(sessionId);

        sendSafe(AuctionMessage.response(
            MessageType.AUCTION_ITEM_LIST,
            requestId,
            responsePayload));

      } catch (AuctionServiceGateway.ServiceException | RuntimeException e) {
        session.removeSessionSubscription(sessionId);
        server.unsubscribeSession(sessionId, this);
        throw e;
      }
    }
  }

  /**
   * Tạo payload danh sách item thuộc một Auction Session.
   */
  private JsonObject buildAuctionItemListPayload(long sessionId)
      throws AuctionServiceGateway.ServiceException {

    List<AuctionServiceGateway.AuctionListItem> auctions = gateway.listAuctions();

    JsonArray itemsArray = new JsonArray();

    if (auctions != null) {
      for (AuctionServiceGateway.AuctionListItem item : auctions) {
        if (item.getSessionId() != null && item.getSessionId() == sessionId) {
          itemsArray.add(item.toJson());
        }
      }
    }

    JsonObject payload = new JsonObject();
    payload.addProperty("sessionId", sessionId);
    payload.add("items", itemsArray);

    return payload;
  }

  private void handleJoinAuction(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long auctionId = requireLong(payload, "auctionId");

    synchronized (subscriptionLock) {
      // Subscribe before taking the snapshot so no event can be missed in between.
      session.addSubscription(auctionId);
      server.subscribe(auctionId, this);

      final AuctionServiceGateway.AuctionSnapshot snapshot;
      try {
        snapshot = gateway.getAuction(auctionId);
      } catch (AuctionServiceGateway.ServiceException | RuntimeException e) {
        session.removeSubscription(auctionId);
        server.unsubscribe(auctionId, this);
        throw e;
      }

      JsonObject responsePayload = new JsonObject();
      responsePayload.addProperty("joined", true);
      responsePayload.addProperty("auctionId", auctionId);
      responsePayload.add("auction", snapshot.toJson());

      // sendEvent() uses the same lock, so realtime events wait until JOIN_RESULT is sent.
      sendSafe(AuctionMessage.response(
          MessageType.JOIN_RESULT, requestId, responsePayload));
    }
  }

  private void handleLeaveAuction(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException {
    long auctionId = requireLong(payload, "auctionId");

    session.removeSubscription(auctionId);
    server.unsubscribe(auctionId, this);

    JsonObject responsePayload = new JsonObject();
    responsePayload.addProperty("left", true);
    responsePayload.addProperty("auctionId", auctionId);

    sendSafe(AuctionMessage.response(MessageType.LEAVE_RESULT, requestId, responsePayload));
  }

  private void handleSubscribeSession(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException {
    long sessionId = requireLong(payload, "sessionId");

    server.subscribeSession(sessionId, this);

    JsonObject responsePayload = new JsonObject();
    responsePayload.addProperty("subscribed", true);
    responsePayload.addProperty("sessionId", sessionId);

    sendSafe(AuctionMessage.response(
        MessageType.SUBSCRIBE_SESSION, requestId, responsePayload));
  }

  private void handleUnsubscribeSession(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException {
    long sessionId = requireLong(payload, "sessionId");

    server.unsubscribeSession(sessionId, this);

    JsonObject responsePayload = new JsonObject();
    responsePayload.addProperty("unsubscribed", true);
    responsePayload.addProperty("sessionId", sessionId);

    sendSafe(AuctionMessage.response(
        MessageType.UNSUBSCRIBE_SESSION, requestId, responsePayload));
  }

  private void handleCreateAuctionSession(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    // Chỉ ADMIN được tạo đợt đấu giá (session)
    String role = session.getRole();
    if (!"ADMIN".equalsIgnoreCase(role)) {
      sendSafe(AuctionMessage.error(
          requestId,
          AuctionMessage.ERR_FORBIDDEN,
          "Only ADMIN can create auction sessions."));
      return;
    }

    String name = requireNonBlankString(payload, "name");
    String description = optionalString(payload, "description");
    String location = optionalString(payload, "location");
    String viewingTime = optionalString(payload, "viewingTime");
    String category = requireNonBlankString(payload, "category");
    String startTimeUtc = requireNonBlankString(payload, "startTimeUtc");
    String endTimeUtc = requireNonBlankString(payload, "endTimeUtc");
    String submissionDeadlineUtc = requireNonBlankString(payload, "submissionDeadlineUtc");
    Integer maxLots = null;
    if (payload.has("maxLots") && !payload.get("maxLots").isJsonNull()) {
      maxLots = (int) requireLong(payload, "maxLots");
    }
    String status = requireNonBlankString(payload, "status");

    AuctionServiceGateway.AuctionSessionSnapshot snapshot = gateway.createAuctionSession(
        name,
        description,
        location,
        viewingTime,
        category,
        startTimeUtc,
        endTimeUtc,
        submissionDeadlineUtc,
        maxLots,
        status);

    // Chỉ broadcast sau khi persisted thành công
    server.broadcastSessionListUpdated(
        AuctionMessage.sessionListUpdated());

    sendSafe(AuctionMessage.response(
        MessageType.AUCTION_SESSION_CREATED, requestId,
        createSessionCreatedPayload(snapshot)));
  }

  private JsonObject createSessionCreatedPayload(
      AuctionServiceGateway.AuctionSessionSnapshot snapshot) {
    JsonObject payload = new JsonObject();
    payload.addProperty("sessionId", snapshot.sessionId());
    payload.addProperty("name", snapshot.name());
    payload.addProperty("status", snapshot.status());
    return payload;
  }

  private void handlePlaceBid(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long auctionId = requireLong(payload, "auctionId");
    long amount = requireLong(payload, "amount");

    AuctionServiceGateway.BidResult result
        = gateway.placeBid(auctionId, session.getUserId(), amount);
    sendSafe(AuctionMessage.response(MessageType.BID_RESULT, requestId, result.toJson()));
  }

  /**
   * Gửi một sự kiện đấu giá realtime tới client thông qua luồng ghi an toàn.
   *
   * @param event bản tin sự kiện cần phát tới client
   * @return {@code true} nếu gửi thành công, {@code false} nếu kết nối đã đóng hoặc gửi lỗi
   */
  public boolean sendEvent(AuctionMessage event) {
    synchronized (subscriptionLock) {
      return sendSafe(event);
    }
  }

  private boolean sendSafe(AuctionMessage message) {
    if (closed.get()) {
      return false;
    }

    try {
      writer.send(message);
      return true;
    } catch (IOException e) {
      close();
      return false;
    }
  }

  private String optionalString(JsonObject payload, String field)
      throws MessageCodec.ProtocolException {
    if (payload == null) {
      return null;
    }
    JsonElement el = payload.get(field);
    if (el == null || el.isJsonNull()) {
      return null;
    }
    if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must be a String.");
    }

    return el.getAsString();
  }

  private Long optionalLong(JsonObject payload, String field)
      throws MessageCodec.ProtocolException {
    if (payload == null) {
      return null;
    }
    JsonElement el = payload.get(field);
    if (el == null || el.isJsonNull()) {
      return null;
    }
    if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must be an INTEGER.");
    }
    try {
      return el.getAsJsonPrimitive().getAsBigDecimal().longValueExact();
    } catch (ArithmeticException | NumberFormatException e) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must be an EXACT integer.");
    }
  }

  private long requireLong(JsonObject payload, String field)
      throws MessageCodec.ProtocolException {
    // Tránh NullPointerException rơi sang ERR_INTERNAL_ERROR khi thiếu payload
    if (payload == null) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Payload is required.");
    }

    JsonElement el = payload.get(field);
    if (el == null || !el.isJsonPrimitive()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Missing required integer field: " + field + ".");
    }

    JsonPrimitive prim = el.getAsJsonPrimitive();
    if (!prim.isNumber()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must be an INTEGER.");
    }

    try {
      return prim.getAsBigDecimal().longValueExact();
    } catch (ArithmeticException | NumberFormatException e) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must be an EXACT integer.");
    }
  }

  private List<Long> requireLongArray(JsonObject payload, String field)
      throws MessageCodec.ProtocolException {
    if (payload == null) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Payload is required.");
    }
    JsonElement element = payload.get(field);
    if (element == null || !element.isJsonArray()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must be an array.");
    }
    JsonArray array = element.getAsJsonArray();
    if (array.size() < 3 || array.size() > 6) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Gallery must contain between 3 and 6 media IDs.");
    }
    List<Long> values = new java.util.ArrayList<>(array.size());
    for (JsonElement value : array) {
      if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
        throw new MessageCodec.ProtocolException(
            AuctionMessage.ERR_INVALID_REQUEST, "Gallery media IDs must be integers.");
      }
      try {
        values.add(value.getAsJsonPrimitive().getAsBigDecimal().longValueExact());
      } catch (ArithmeticException | NumberFormatException invalidInteger) {
        throw new MessageCodec.ProtocolException(
            AuctionMessage.ERR_INVALID_REQUEST, "Gallery media IDs must be exact integers.");
      }
    }
    return List.copyOf(values);
  }

  private String optionalNonBlankString(JsonObject payload, String field)
      throws MessageCodec.ProtocolException {
    String value = optionalString(payload, field);
    if (value != null && value.isBlank()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must NOT be blank.");
    }
    return value;
  }

  private String requireNonBlankString(JsonObject payload, String field)
      throws MessageCodec.ProtocolException {
    // [SỬA] Tránh NullPointerException rơi sang ERR_INTERNAL_ERROR khi thiếu payload
    if (payload == null) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Payload is required.");
    }

    JsonElement el = payload.get(field);
    if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Missing required String field: " + field + ".");
    }

    String value = el.getAsString();
    if (value.isBlank()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must NOT be blank.");
    }

    return value;
  }

  private ItemDetails parseOptionalDetails(JsonObject payload)
      throws MessageCodec.ProtocolException {
    if (payload == null || !payload.has("details") || payload.get("details").isJsonNull()) {
      return null;
    }
    JsonElement element = payload.get("details");
    if (!element.isJsonObject()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field details must be a JSON object.");
    }
    JsonObject detailsJson = element.getAsJsonObject();
    return new ItemDetails(
        optionalString(detailsJson, "categoryDetail"),
        optionalString(detailsJson, "signature"),
        optionalString(detailsJson, "provenance"),
        optionalString(detailsJson, "condition"));
  }

  private ListingContact parseOptionalContact(JsonObject payload)
      throws MessageCodec.ProtocolException {
    if (payload == null || !payload.has("contact") || payload.get("contact").isJsonNull()) {
      return null;
    }
    JsonElement element = payload.get("contact");
    if (!element.isJsonObject()) {
      throw new MessageCodec.ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST, "Field contact must be a JSON object.");
    }
    JsonObject contactJson = element.getAsJsonObject();
    return new ListingContact(
        requireNonBlankString(contactJson, "fullName"),
        requireNonBlankString(contactJson, "email"),
        requireNonBlankString(contactJson, "countryCode"),
        requireNonBlankString(contactJson, "phone"));
  }

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }

    for (Long auctionId : session.getSubscribedAuctionIds()) {
      server.unsubscribe(auctionId, this);
    }
    for (Long sessionId : session.getSubscribedAuctionSessionIds()) {
      server.unsubscribeSession(sessionId, this);
    }

    session.clearSessionSubscriptions();
    session.clearSubscriptions();
    server.unregisterHandler(this);

    try {
      writer.close();
    } catch (IOException _) {
      // Bỏ qua lỗi khi đóng luồng ghi trong quá trình dọn dẹp kết nối
    }
    try {
      socket.close();
    } catch (IOException _) {
      // Bỏ qua lỗi khi đóng socket trong quá trình dọn dẹp kết nối
    }
  }
}