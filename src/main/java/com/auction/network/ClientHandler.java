package com.auction.network;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bộ xử lý vòng đời kết nối TCP cho một client, chịu trách nhiệm đọc yêu cầu,
 * điều phối tới tầng dịch vụ và gửi phản hồi hoặc sự kiện đấu giá realtime.
 */
public class ClientHandler implements Runnable, AutoCloseable {
  private final Socket socket;
  private final AuctionServer server;
  private final AuctionServiceGateway gateway;
  private final MessageCodec codec;
  private final ConnectionWriter writer;
  private final ClientSession session;
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private volatile boolean running = true;

  /**
   * Khởi tạo bộ xử lý cho một kết nối socket mới từ client.
   *
   * @param socket kết nối TCP của client
   * @param server máy chủ đấu giá quản lý kết nối và đăng ký phòng
   * @param gateway cổng giao tiếp với tầng nghiệp vụ đấu giá
   * @param codec bộ mã hóa và giải mã khung bản tin giao thức
   * @throws IOException nếu không thể lấy luồng ghi từ socket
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
        case UPDATE_CURRENT_USER_PROFILE:
          handleUpdateCurrentUserProfile(requestId, payload);
          break;
        case CHANGE_PASSWORD:
          handleChangePassword(requestId, payload);
          break;
        case CREATE_ITEM:
          handleCreateItem(requestId, payload);
          break;
        case CREATE_AUCTION:
          handleCreateAuction(requestId, payload);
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
    String displayName = requireNonBlankString(payload, "displayName");
    AuctionServiceGateway.UserProfile profile =
        gateway.updateCurrentUserProfile(session.getUserId(), displayName);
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

  private void handleJoinAuction(String requestId, JsonObject payload)
      throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
    long auctionId = requireLong(payload, "auctionId");
    final AuctionServiceGateway.AuctionSnapshot snapshot = gateway.getAuction(auctionId);

    session.addSubscription(auctionId);
    server.subscribe(auctionId, this);

    JsonObject responsePayload = new JsonObject();
    responsePayload.addProperty("joined", true);
    responsePayload.addProperty("auctionId", auctionId);
    responsePayload.add("auction", snapshot.toJson());

    sendSafe(AuctionMessage.response(MessageType.JOIN_RESULT, requestId, responsePayload));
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
    return sendSafe(event);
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

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }

    for (Long auctionId : session.getSubscribedAuctionIds()) {
      server.unsubscribe(auctionId, this);
    }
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