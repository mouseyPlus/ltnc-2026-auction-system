package com.auction.network;

import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
<<<<<<< HEAD
import java.util.concurrent.CopyOnWriteArraySet;
=======
import java.util.concurrent.CopyOnWriteArrayList;
>>>>>>> origin/fix/media-authorization-tests
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Client kết nối TCP tới server đấu giá, hỗ trợ gửi tin và nhận sự kiện bất đồng bộ. */
public class AuctionClient implements AutoCloseable {
  private static final long MEDIA_REQUEST_TIMEOUT_SECONDS = 30;
  private static final long AUCTION_ACTION_TIMEOUT_SECONDS = 30;
  private static final int MEDIA_CHUNK_BYTES = 24 * 1024;

  private final MessageCodec codec = new MessageCodec();
  private final AtomicLong requestCounter = new AtomicLong(0);
  private final Map<String, CompletableFuture<AuctionMessage>> pendingRequests
      = new ConcurrentHashMap<>();
  private final Map<MessageType, Set<Consumer<AuctionMessage>>> eventListeners
      = new ConcurrentHashMap<>();
  private final Set<Consumer<AuctionMessage>> wildcardListeners
      = new CopyOnWriteArraySet<>();
  private final Map<Long, Set<Consumer<AuctionMessage>>> sessionItemListeners
      = new ConcurrentHashMap<>();
  /** Tuần tự hóa cặp quyết định + gửi SUBSCRIBE/UNSUBSCRIBE để tránh mất thứ tự. */
  private final Object sessionSubscriptionLock = new Object();
  private final AtomicBoolean closed = new AtomicBoolean(false);

  private volatile Socket socket;
  private ConnectionWriter writer;
<<<<<<< HEAD
=======
  private final CopyOnWriteArrayList<Consumer<AuctionMessage>> messageListeners =
      new CopyOnWriteArrayList<>();
>>>>>>> origin/fix/media-authorization-tests
  private Thread readerThread;

  /**
   * Mở kết nối TCP tới server đấu giá và khởi chạy luồng đọc tin nhắn nền.
   *
   * @param host địa chỉ máy chủ
   * @param port cổng kết nối của máy chủ
   * @throws IOException nếu không thể kết nối tới máy chủ
   */
  public void connect(String host, int port) throws IOException {
    Objects.requireNonNull(host, "host must be non-null.");
<<<<<<< HEAD
=======

    if (closed.get()) {
      throw new IOException("Client has already been closed.");
    }
    if (socket != null) {
      throw new IllegalStateException("Client is already connected.");
    }
    if (messageListener != null) {
      addMessageListener(messageListener);
    }

>>>>>>> origin/fix/media-authorization-tests
    this.socket = new Socket(host, port);
    this.writer = new ConnectionWriter(socket.getOutputStream(), codec);

    this.readerThread = new Thread(this::readerLoop, "auction-client-reader");
    this.readerThread.setDaemon(true);
    this.readerThread.start();
  }

  /**
<<<<<<< HEAD
   * Mở kết nối TCP tới server đấu giá và khởi chạy luồng đọc tin nhắn nền.
   * Đăng ký {@code listener} để nhận mọi bản tin (khớp hành vi listener duy nhất cũ).
   *
   * @param host địa chỉ máy chủ
   * @param port cổng kết nối của máy chủ
   * @param listener hàm xử lý nhận mọi bản tin từ server
   * @throws IOException nếu không thể kết nối tới máy chủ
   */
  public void connect(String host, int port, Consumer<AuctionMessage> listener) throws IOException {
    connect(host, port);
    if (listener != null) {
      wildcardListeners.add(listener);
=======
   * Registers a listener for messages received from the server.
   *
   * @param listener callback that handles an incoming message
   */
  public void addMessageListener(Consumer<AuctionMessage> listener) {
    Objects.requireNonNull(listener, "listener must be non-null.");
    messageListeners.addIfAbsent(listener);
  }

  /**
   * Removes a previously registered message listener.
   *
   * @param listener callback to remove
   */
  public void removeMessageListener(Consumer<AuctionMessage> listener) {
    if (listener != null) {
      messageListeners.remove(listener);
>>>>>>> origin/fix/media-authorization-tests
    }
  }

  /**
   * Kiểm tra kết nối TCP tới server hiện có đang mở hay không.
   *
   * @return {@code true} nếu socket đã kết nối và chưa bị đóng
   */
  public boolean isConnected() {
    Socket current = this.socket;
    return !closed.get()
        && current != null
        && current.isConnected()
        && !current.isClosed();
  }

  /**
   * Tạo mã định danh tăng dần duy nhất cho yêu cầu tiếp theo.
   *
   * @return chuỗi {@code requestId} mới theo định dạng {@code req-<số>}
   */
  public String nextRequestId() {
    return "req-" + requestCounter.incrementAndGet();
  }

  /**
   * Đăng ký listener nhận sự kiện broadcast từ server theo loại bản tin.
   * Một listener có thể được đăng ký cho nhiều loại tin nhắn.
   *
   * @param type     loại bản tin sự kiện cần theo dõi
   * @param listener hàm xử lý khi nhận được sự kiện
   */
  public void addEventListener(MessageType type, Consumer<AuctionMessage> listener) {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(listener, "listener");
    eventListeners.computeIfAbsent(type, ignored -> new CopyOnWriteArraySet<>()).add(listener);
  }

  /**
   * Gỡ bỏ một listener đã đăng ký cho loại bản tin sự kiện.
   *
   * @param type     loại bản tin sự kiện
   * @param listener listener cần gỡ bỏ
   */
  public void removeEventListener(MessageType type, Consumer<AuctionMessage> listener) {
    if (type == null || listener == null) {
      return;
    }
    // compute() nguyên tử: không có khoảng hở giữa kiểm tra rỗng và xóa khỏi map,
    // tránh tình trạng một listener mới đăng ký bị tách rời khỏi map.
    eventListeners.compute(type, (ignored, listeners) -> {
      if (listeners == null) {
        return null;
      }
      listeners.remove(listener);
      return listeners.isEmpty() ? null : listeners;
    });
  }

  /**
   * Gỡ toàn bộ listener đăng ký cho một loại bản tin.
   *
   * @param type loại bản tin sự kiện
   */
  public void removeEventListeners(MessageType type) {
    if (type == null) {
      return;
    }
    eventListeners.remove(type);
  }

  /**
   * Đăng ký một listener nhận bản tin {@code ITEM_LIST_UPDATED} của một đợt đấu giá.
   * Lần đăng ký đầu tiên cho {@code sessionId} sẽ gửi yêu cầu {@code SUBSCRIBE_SESSION}
   * tới server; các listener tiếp theo trên cùng đợt tái sử dụng đăng ký hiện có.
   * Listener bị lỗi không ảnh hưởng listener khác; các đợt khác không nhận sự kiện
   * của đợt này.
   *
   * @param sessionId mã đợt đấu giá cần theo dõi
   * @param listener hàm xử lý khi nhận sự kiện cập nhật danh sách lot
   * @throws IOException nếu gửi yêu cầu đăng ký thất bại
   * @throws InterruptedException nếu luồng chờ bị gián đoạn
   * @throws ExecutionException nếu kết nối đóng trước khi nhận phản hồi
   * @throws TimeoutException nếu server không phản hồi kịp thời
   */
  public void addSessionItemListener(long sessionId, Consumer<AuctionMessage> listener)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    Objects.requireNonNull(sessionId, "sessionId");
    Objects.requireNonNull(listener, "listener");

    boolean[] needsSubscribe = {false};
    synchronized (sessionSubscriptionLock) {
      sessionItemListeners.compute(sessionId, (ignored, listeners) -> {
        if (listeners == null) {
          needsSubscribe[0] = true;
          Set<Consumer<AuctionMessage>> created = new CopyOnWriteArraySet<>();
          created.add(listener);
          return created;
        }
        listeners.add(listener);
        return listeners;
      });

      if (needsSubscribe[0]) {
        try {
          sendSubscribeSession(sessionId);
        } catch (IOException | InterruptedException
            | ExecutionException | TimeoutException | RuntimeException e) {
          // Đăng ký server thất bại: gỡ listener vừa thêm để trạng thái khớp server.
          sessionItemListeners.compute(sessionId, (ignored, listeners) -> {
            if (listeners == null) {
              return null;
            }
            listeners.remove(listener);
            return listeners.isEmpty() ? null : listeners;
          });
          throw e;
        }
      }
    }
  }

  /**
   * Gỡ một listener khỏi đợt đấu giá. Khi listener cục bộ cuối cùng của đợt được gỡ,
   * client gửi {@code UNSUBSCRIBE_SESSION} tới server để ngừng nhận cập nhật.
   * Nếu vẫn còn listener khác cùng theo dõi đợt, đăng ký server được giữ nguyên.
   *
   * @param sessionId mã đợt đấu giá
   * @param listener listener cần gỡ bỏ
   */
  public void removeSessionItemListener(long sessionId, Consumer<AuctionMessage> listener) {
    if (listener == null) {
      return;
    }

    boolean[] shouldUnsubscribe = {false};
    synchronized (sessionSubscriptionLock) {
      sessionItemListeners.compute(sessionId, (ignored, listeners) -> {
        if (listeners == null) {
          return null;
        }
        listeners.remove(listener);
        if (listeners.isEmpty()) {
          shouldUnsubscribe[0] = true;
          return null;
        }
        return listeners;
      });

      if (shouldUnsubscribe[0]) {
        try {
          sendUnsubscribeSession(sessionId);
        } catch (IOException | InterruptedException
            | ExecutionException | TimeoutException | RuntimeException _) {
          // Gỡ đăng ký tốt nhất: server tự dọn đăng ký khi kết nối đóng.
        }
      }
    }
  }

  private void sendSubscribeSession(long sessionId)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    AuctionMessage response = sendAndAwait(
        AuctionMessage.subscribeSession(nextRequestId(), sessionId),
        AUCTION_ACTION_TIMEOUT_SECONDS,
        TimeUnit.SECONDS);

    if (response.getType() != MessageType.SUBSCRIBE_SESSION) {
      throw new IOException("SUBSCRIBE_SESSION failed: "
          + response.getPayload());
    }
  }

  private void sendUnsubscribeSession(long sessionId)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    AuctionMessage response = sendAndAwait(
        AuctionMessage.unsubscribeSession(nextRequestId(), sessionId),
        AUCTION_ACTION_TIMEOUT_SECONDS,
        TimeUnit.SECONDS);

    if (response.getType() != MessageType.UNSUBSCRIBE_SESSION) {
      throw new IOException("UNSUBSCRIBE_SESSION failed: "
          + response.getPayload());
    }
  }

  /**
   * Gửi một tin nhắn tới server mà không chờ phản hồi.
   *
   * @param message tin nhắn cần gửi
   * @throws IOException nếu client chưa kết nối hoặc ghi dữ liệu thất bại
   */
  public void send(AuctionMessage message) throws IOException {
    if (closed.get() || writer == null) {
      throw new IOException("Client is NOT connected.");
    }
    writer.send(message);
  }

  /**
   * Gửi tin nhắn có gắn {@code requestId} và chờ phản hồi tương ứng từ server.
   *
   * @param message tin nhắn yêu cầu cần gửi
   * @param timeout thời gian chờ tối đa
   * @param unit đơn vị thời gian của {@code timeout}
   * @return tin nhắn phản hồi khớp với {@code requestId}
   * @throws IOException nếu gửi thất bại
   * @throws InterruptedException nếu luồng hiện tại bị ngắt trong lúc chờ
   * @throws ExecutionException nếu kết nối đóng trước khi nhận phản hồi
   * @throws TimeoutException nếu quá thời gian chờ phản hồi
   */
  public AuctionMessage sendAndAwait(AuctionMessage message, long timeout, TimeUnit unit)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    String requestId = message.getRequestId();

    if (requestId == null || requestId.isBlank()) {
      throw new IllegalArgumentException("requestId is required for sendAndAwait");
    }

    CompletableFuture<AuctionMessage> future = new CompletableFuture<>();
    pendingRequests.put(requestId, future);
    try {
      send(message);
      return future.get(timeout, unit);
    } finally {
      pendingRequests.remove(requestId);
    }
  }

  /**
   * Retrieves the authenticated seller's complete inventory and auction history.
   *
   * @return owned items, including items without auction records
   * @throws IOException if the request fails or the response is malformed
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the server does not respond
   */
  public List<MySellingItem> listMySelling()
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response =
        sendMediaRequest(
            AuctionMessage.listMySelling(nextRequestId()), MessageType.MY_SELLING_LIST);
    try {
      JsonArray itemArray = response.getPayload().getAsJsonArray("items");
      List<MySellingItem> result = new ArrayList<>(itemArray.size());
      for (JsonElement element : itemArray) {
        JsonObject item = element.getAsJsonObject();
        JsonArray auctionArray = item.getAsJsonArray("auctions");
        List<MySellingAuction> auctions = new ArrayList<>(auctionArray.size());
        for (JsonElement auctionElement : auctionArray) {
          JsonObject auction = auctionElement.getAsJsonObject();
          auctions.add(new MySellingAuction(
              auction.get("auctionId").getAsLong(),
              auction.get("status").getAsString(),
              auction.get("startingPriceVnd").getAsLong(),
              auction.get("startTimeUtc").getAsString(),
              auction.get("endTimeUtc").getAsString(),
              auction.get("sessionId").isJsonNull()
                  ? null
                  : auction.get("sessionId").getAsLong()));
        }
        result.add(new MySellingItem(
            item.get("itemId").getAsLong(),
            item.get("name").getAsString(),
            item.get("description").isJsonNull()
                ? null
                : item.get("description").getAsString(),
            item.get("category").getAsString(),
            item.get("location").isJsonNull()
                ? null
                : item.get("location").getAsString(),
            item.get("isActive").getAsBoolean(),
            item.get("createdAtUtc").getAsString(),
            auctions));
      }
      return List.copyOf(result);
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid seller inventory response.",
          malformedResponse);
    }
  }

  /** Adds an item to the authenticated user's favorites. */
  public boolean addFavorite(long itemId)
      throws IOException, InterruptedException, TimeoutException {
    validateFavoriteItemId(itemId);
    AuctionMessage response = sendFavoriteRequest(
        AuctionMessage.addFavorite(nextRequestId(), itemId), MessageType.FAVORITE_ADDED);
    try {
      if (response.getPayload().get("itemId").getAsLong() != itemId) {
        throw new IOException("Server returned a favorite response for another item.");
      }
      return response.getPayload().get("added").getAsBoolean();
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid add-favorite response.",
          malformedResponse);
    }
  }

  /** Removes an item from the authenticated user's favorites. */
  public boolean removeFavorite(long itemId)
      throws IOException, InterruptedException, TimeoutException {
    validateFavoriteItemId(itemId);
    AuctionMessage response = sendFavoriteRequest(
        AuctionMessage.removeFavorite(nextRequestId(), itemId), MessageType.FAVORITE_REMOVED);
    try {
      if (response.getPayload().get("itemId").getAsLong() != itemId) {
        throw new IOException("Server returned a favorite response for another item.");
      }
      return response.getPayload().get("removed").getAsBoolean();
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid remove-favorite response.",
          malformedResponse);
    }
  }

  /** Lists the authenticated user's saved items in server-defined deterministic order. */
  public List<MyFavoriteItem> listMyFavorites()
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response = sendFavoriteRequest(
        AuctionMessage.listMyFavorites(nextRequestId()), MessageType.MY_FAVORITES_LIST);
    try {
      JsonArray itemArray = response.getPayload().getAsJsonArray("items");
      List<MyFavoriteItem> favorites = new ArrayList<>(itemArray.size());
      for (JsonElement element : itemArray) {
        JsonObject item = element.getAsJsonObject();
        favorites.add(new MyFavoriteItem(
            item.get("itemId").getAsLong(),
            item.get("name").getAsString(),
            item.get("description").isJsonNull() ? null : item.get("description").getAsString(),
            item.get("category").getAsString(),
            item.get("location").isJsonNull() ? null : item.get("location").getAsString(),
            item.get("isActive").getAsBoolean(),
            item.get("createdAtUtc").getAsString(),
            item.get("favoritedAtUtc").getAsString()));
      }
      return List.copyOf(favorites);
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid favorites response.",
          malformedResponse);
    }
  }

  /** Lists the authenticated user's finished auctions won by their bids. */
  public List<MyWonLot> listMyWonLots()
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response = sendWonLotsRequest(
        AuctionMessage.listMyWonLots(nextRequestId()), MessageType.MY_WON_LOTS_LIST);
    try {
      JsonArray lotsArray = response.getPayload().getAsJsonArray("items");
      List<MyWonLot> wonLots = new ArrayList<>(lotsArray.size());
      for (JsonElement element : lotsArray) {
        JsonObject lot = element.getAsJsonObject();
        wonLots.add(new MyWonLot(
            lot.get("auctionId").getAsLong(),
            lot.get("itemId").getAsLong(),
            lot.get("status").getAsString(),
            lot.get("winningAmountVnd").getAsLong(),
            lot.get("winningBidTimeUtc").getAsString(),
            lot.get("startTimeUtc").getAsString(),
            lot.get("endTimeUtc").getAsString(),
            lot.get("sessionId").isJsonNull() ? null : lot.get("sessionId").getAsLong(),
            lot.get("itemName").getAsString(),
            lot.get("description").isJsonNull() ? null : lot.get("description").getAsString(),
            lot.get("category").getAsString(),
            lot.get("location").isJsonNull() ? null : lot.get("location").getAsString(),
            lot.get("isActive").getAsBoolean()));
      }
      return List.copyOf(wonLots);
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid won-lots response.", malformedResponse);
    }
  }

  /**
   * Subscribes this authenticated connection to realtime updates for an auction.
   *
   * @param auctionId auction identifier
   * @return current auction snapshot returned by the server
   * @throws IllegalArgumentException if {@code auctionId} is not positive
   * @throws AuctionActionException if the server rejects the request
   * @throws IOException if the request fails or the response is malformed
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the server does not respond
   */
  public AuctionServiceGateway.AuctionSnapshot joinAuction(long auctionId)
      throws IOException, InterruptedException, TimeoutException {
    validateAuctionId(auctionId);
    AuctionMessage response = sendAuctionActionRequest(
        AuctionMessage.joinAuction(nextRequestId(), auctionId),
        MessageType.JOIN_RESULT,
        "join-auction");
    try {
      JsonObject payload = response.getPayload();
      if (!payload.get("joined").getAsBoolean()
          || payload.get("auctionId").getAsLong() != auctionId) {
        throw new IOException("Server returned an inconsistent join-auction response.");
      }
      AuctionServiceGateway.AuctionSnapshot snapshot =
          parseAuctionSnapshot(payload.getAsJsonObject("auction"));
      if (snapshot.auctionId() != auctionId) {
        throw new IOException("Server returned a join-auction snapshot for another auction.");
      }
      return snapshot;
    } catch (RuntimeException malformedResponse) {
      throw new IOException(
          "Server returned an invalid join-auction response.", malformedResponse);
    }
  }

  /**
   * Unsubscribes this authenticated connection from realtime updates for an auction.
   *
   * @param auctionId auction identifier
   * @return {@code true} when the server confirms the subscription was removed
   * @throws IllegalArgumentException if {@code auctionId} is not positive
   * @throws AuctionActionException if the server rejects the request
   * @throws IOException if the request fails or the response is malformed
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the server does not respond
   */
  public boolean leaveAuction(long auctionId)
      throws IOException, InterruptedException, TimeoutException {
    validateAuctionId(auctionId);
    AuctionMessage response = sendAuctionActionRequest(
        AuctionMessage.leaveAuction(nextRequestId(), auctionId),
        MessageType.LEAVE_RESULT,
        "leave-auction");
    try {
      JsonObject payload = response.getPayload();
      if (payload.get("auctionId").getAsLong() != auctionId) {
        throw new IOException("Server returned a leave-auction response for another auction.");
      }
      return payload.get("left").getAsBoolean();
    } catch (RuntimeException malformedResponse) {
      throw new IOException(
          "Server returned an invalid leave-auction response.", malformedResponse);
    }
  }

  /**
   * Places a bid for a running auction using this authenticated connection.
   *
   * @param auctionId auction identifier
   * @param amount positive bid amount
   * @return accepted or rejected bid result from the server
   * @throws IllegalArgumentException if {@code auctionId} or {@code amount} is not positive
   * @throws AuctionActionException if the server rejects the request with an error response
   * @throws IOException if the request fails or the response is malformed
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the server does not respond
   */
  public AuctionServiceGateway.BidResult placeBid(long auctionId, long amount)
      throws IOException, InterruptedException, TimeoutException {
    validateAuctionId(auctionId);
    if (amount <= 0) {
      throw new IllegalArgumentException("Bid amount must be positive.");
    }
    AuctionMessage response = sendAuctionActionRequest(
        AuctionMessage.placeBid(nextRequestId(), auctionId, amount),
        MessageType.BID_RESULT,
        "place-bid");
    try {
      JsonObject payload = response.getPayload();
      boolean accepted = payload.get("accepted").getAsBoolean();
      long responseAuctionId = payload.get("auctionId").getAsLong();
      Long bidId = nullableLong(payload, "bidId");
      long responseAmount = payload.get("amount").getAsLong();
      long currentPrice = payload.get("currentPrice").getAsLong();
      String reasonCode = nullableString(payload, "reasonCode");
      if (responseAuctionId != auctionId || responseAmount != amount) {
        throw new IOException("Server returned a bid result for another request.");
      }
      if (currentPrice < 0) {
        throw new IOException("Server returned an invalid bid result.");
      }
      if (accepted) {
        if (bidId == null || bidId <= 0 || currentPrice < amount) {
          throw new IOException("Server returned an inconsistent accepted bid result.");
        }
      } else if (bidId != null || reasonCode == null || reasonCode.isBlank()) {
        throw new IOException("Server returned an inconsistent rejected bid result.");
      }
      return new AuctionServiceGateway.BidResult(
          accepted, responseAuctionId, bidId, responseAmount, currentPrice, reasonCode);
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid bid result.", malformedResponse);
    }
  }

  /**
   * Updates editable fields of an item owned by the authenticated seller.
   *
   * @param itemId persisted item ID
   * @param name replacement item display name
   * @param description optional replacement description, or {@code null} to clear
   * @param category replacement category name
   * @param location optional replacement location, or {@code null} to clear
   * @param imagePath optional replacement cover image path, or {@code null} to clear
   * @param ownerName replacement owner display name
   * @param ownerEmail replacement owner email address
   * @param ownerPhone replacement owner phone number
   * @return snapshot of the updated item
   * @throws IllegalArgumentException if {@code itemId} is not positive
   * @throws ItemOperationException if the server rejects the request
   * @throws IOException if the request fails or the response is malformed
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the server does not respond
   */
  public AuctionServiceGateway.ItemSnapshot updateItem(
      long itemId,
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone)
      throws IOException, InterruptedException, TimeoutException {
    validateItemId(itemId);
    AuctionMessage response = sendItemRequest(
        AuctionMessage.updateItem(
            nextRequestId(),
            itemId,
            name,
            description,
            category,
            location,
            imagePath,
            ownerName,
            ownerEmail,
            ownerPhone),
        MessageType.ITEM_UPDATED,
        "update-item");
    try {
      AuctionServiceGateway.ItemSnapshot snapshot =
          parseItemSnapshot(response.getPayload());
      if (snapshot.itemId() != itemId || !snapshot.active()) {
        throw new IOException("Server returned an inconsistent update-item response.");
      }
      return snapshot;
    } catch (IOException inconsistentResponse) {
      throw inconsistentResponse;
    } catch (RuntimeException malformedResponse) {
      throw new IOException(
          "Server returned an invalid update-item response.", malformedResponse);
    }
  }

  /**
   * Safely deactivates an item owned by the authenticated seller.
   *
   * @param itemId persisted item ID
   * @return snapshot of the deactivated item
   * @throws IllegalArgumentException if {@code itemId} is not positive
   * @throws ItemOperationException if the server rejects the request
   * @throws IOException if the request fails or the response is malformed
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the server does not respond
   */
  public AuctionServiceGateway.ItemSnapshot deleteItem(long itemId)
      throws IOException, InterruptedException, TimeoutException {
    validateItemId(itemId);
    AuctionMessage response = sendItemRequest(
        AuctionMessage.deleteItem(nextRequestId(), itemId),
        MessageType.ITEM_DELETED,
        "delete-item");
    try {
      AuctionServiceGateway.ItemSnapshot snapshot =
          parseItemSnapshot(response.getPayload());
      if (snapshot.itemId() != itemId || snapshot.active()) {
        throw new IOException("Server returned an inconsistent delete-item response.");
      }
      return snapshot;
    } catch (IOException inconsistentResponse) {
      throw inconsistentResponse;
    } catch (RuntimeException malformedResponse) {
      throw new IOException(
          "Server returned an invalid delete-item response.", malformedResponse);
    }
  }

  /**
   * Creates an item, its uploaded-media gallery, and its auction atomically.
   *
   * <p>The caller must retain and reuse {@code submissionId} when retrying after a timeout.
   * This key is independent from the per-request TCP correlation ID.</p>
   */
  public AuctionServiceGateway.ListingSnapshot createListing(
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
      Long sessionId)
      throws IOException, InterruptedException, TimeoutException {
    return createListing(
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
        null,
        null);
  }

  /** Creates an item, optional details, media gallery, auction, and seller contact atomically. */
  public AuctionServiceGateway.ListingSnapshot createListing(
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
      ListingContact contact)
      throws IOException, InterruptedException, TimeoutException {
    Objects.requireNonNull(submissionId, "submissionId");
    Objects.requireNonNull(startTimeUtc, "startTimeUtc");
    Objects.requireNonNull(endTimeUtc, "endTimeUtc");
    AuctionMessage response = sendListingRequest(
        AuctionMessage.createListing(
            nextRequestId(),
            submissionId,
            name,
            description,
            category,
            location,
            mediaIds,
            coverMediaId,
            startingPrice,
            startTimeUtc.toString(),
            endTimeUtc.toString(),
            sessionId,
            details,
            contact),
        MessageType.LISTING_CREATED);

    try {
      JsonObject payload = response.getPayload();
      JsonObject itemJson = payload.getAsJsonObject("item");
      JsonObject auctionJson = payload.getAsJsonObject("auction");
      AuctionServiceGateway.ItemSnapshot item = new AuctionServiceGateway.ItemSnapshot(
          itemJson.get("itemId").getAsLong(),
          itemJson.get("ownerId").getAsLong(),
          itemJson.get("name").getAsString(),
          nullableString(itemJson, "description"),
          itemJson.get("category").getAsString(),
          nullableString(itemJson, "location"),
          nullableString(itemJson, "imagePath"),
          nullableString(itemJson, "ownerName"),
          nullableString(itemJson, "ownerEmail"),
          nullableString(itemJson, "ownerPhone"),
          itemJson.get("createdAtUtc").getAsString(),
          itemJson.get("active").getAsBoolean());
      JsonElement highestBidder = auctionJson.get("highestBidderId");
      JsonElement session = auctionJson.get("sessionId");
      AuctionServiceGateway.AuctionSnapshot auction =
          new AuctionServiceGateway.AuctionSnapshot(
              auctionJson.get("auctionId").getAsLong(),
              auctionJson.get("itemId").getAsLong(),
              auctionJson.get("sellerId").getAsLong(),
              auctionJson.get("startingPrice").getAsLong(),
              auctionJson.get("currentPrice").getAsLong(),
              auctionJson.get("status").getAsString(),
              auctionJson.get("startTimeUtc").getAsString(),
              auctionJson.get("endTimeUtc").getAsString(),
              auctionJson.get("bidCount").getAsInt(),
              highestBidder == null || highestBidder.isJsonNull()
                  ? null
                  : highestBidder.getAsLong(),
              session == null || session.isJsonNull() ? null : session.getAsLong());
      String responseSubmissionId = payload.get("submissionId").getAsString();
      if (!submissionId.equalsIgnoreCase(responseSubmissionId)
          || payload.get("itemId").getAsLong() != item.itemId()
          || payload.get("auctionId").getAsLong() != auction.auctionId()) {
        throw new IOException("Server returned inconsistent listing identifiers.");
      }
      return new AuctionServiceGateway.ListingSnapshot(responseSubmissionId, item, auction);
    } catch (RuntimeException malformedResponse) {
      throw new IOException(
          "Server returned an invalid listing-creation response.", malformedResponse);
    }
  }

  private AuctionMessage sendListingRequest(
      AuctionMessage request, MessageType expectedType)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response;
    try {
      response = sendAndAwait(request, MEDIA_REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (ExecutionException failedRequest) {
      Throwable cause = failedRequest.getCause();
      if (cause instanceof IOException ioFailure) {
        throw ioFailure;
      }
      throw new IOException("Listing creation request failed.", cause);
    }
    if (response.getType() == MessageType.ERROR) {
      String code = response.getPayload().has("code")
          ? response.getPayload().get("code").getAsString()
          : AuctionMessage.ERR_INTERNAL_ERROR;
      String message = response.getPayload().has("message")
          ? response.getPayload().get("message").getAsString()
          : "Listing creation failed.";
      throw new ListingCreationException(code, message);
    }
    if (response.getType() != expectedType) {
      throw new IOException("Server returned an unexpected listing response.");
    }
    return response;
  }

  private static String nullableString(JsonObject object, String field) {
    JsonElement value = object.get(field);
    return value == null || value.isJsonNull() ? null : value.getAsString();
  }

  private static Long nullableLong(JsonObject object, String field) {
    JsonElement value = object.get(field);
    return value == null || value.isJsonNull() ? null : value.getAsLong();
  }

  private static AuctionServiceGateway.AuctionSnapshot parseAuctionSnapshot(JsonObject json) {
    return new AuctionServiceGateway.AuctionSnapshot(
        json.get("auctionId").getAsLong(),
        json.get("itemId").getAsLong(),
        json.get("sellerId").getAsLong(),
        json.get("startingPrice").getAsLong(),
        json.get("currentPrice").getAsLong(),
        json.get("status").getAsString(),
        json.get("startTimeUtc").getAsString(),
        json.get("endTimeUtc").getAsString(),
        json.get("bidCount").getAsInt(),
        nullableLong(json, "highestBidderId"),
        nullableLong(json, "sessionId"));
  }

  private static void validateAuctionId(long auctionId) {
    if (auctionId <= 0) {
      throw new IllegalArgumentException("Auction ID must be positive.");
    }
  }

  private static void validateItemId(long itemId) {
    if (itemId <= 0) {
      throw new IllegalArgumentException("Item ID must be positive.");
    }
  }

  private static AuctionServiceGateway.ItemSnapshot parseItemSnapshot(JsonObject json) {
    return new AuctionServiceGateway.ItemSnapshot(
        json.get("itemId").getAsLong(),
        json.get("ownerId").getAsLong(),
        json.get("name").getAsString(),
        nullableString(json, "description"),
        json.get("category").getAsString(),
        nullableString(json, "location"),
        nullableString(json, "imagePath"),
        nullableString(json, "ownerName"),
        nullableString(json, "ownerEmail"),
        nullableString(json, "ownerPhone"),
        json.get("createdAtUtc").getAsString(),
        json.get("active").getAsBoolean());
  }

  private AuctionMessage sendItemRequest(
      AuctionMessage request, MessageType expectedType, String actionName)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response;
    try {
      response = sendAndAwait(request, AUCTION_ACTION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (ExecutionException failedRequest) {
      Throwable cause = failedRequest.getCause();
      if (cause instanceof IOException ioFailure) {
        throw ioFailure;
      }
      throw new IOException("The " + actionName + " request failed.", cause);
    }
    if (response.getType() == MessageType.ERROR) {
      JsonObject payload = response.getPayload();
      String code = payload.has("code") && !payload.get("code").isJsonNull()
          ? payload.get("code").getAsString()
          : AuctionMessage.ERR_INTERNAL_ERROR;
      String message = payload.has("message") && !payload.get("message").isJsonNull()
          ? payload.get("message").getAsString()
          : "The " + actionName + " request failed.";
      throw new ItemOperationException(code, message);
    }
    if (response.getType() != expectedType) {
      throw new IOException(
          "Server returned an unexpected " + actionName + " response.");
    }
    return response;
  }

  private AuctionMessage sendAuctionActionRequest(
      AuctionMessage request, MessageType expectedType, String actionName)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response;
    try {
      response = sendAndAwait(request, AUCTION_ACTION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (ExecutionException failedRequest) {
      Throwable cause = failedRequest.getCause();
      if (cause instanceof IOException ioFailure) {
        throw ioFailure;
      }
      throw new IOException("The " + actionName + " request failed.", cause);
    }
    if (response.getType() == MessageType.ERROR) {
      JsonObject payload = response.getPayload();
      String code = payload.has("code") && !payload.get("code").isJsonNull()
          ? payload.get("code").getAsString()
          : AuctionMessage.ERR_INTERNAL_ERROR;
      String message = payload.has("message") && !payload.get("message").isJsonNull()
          ? payload.get("message").getAsString()
          : "The " + actionName + " request failed.";
      throw new AuctionActionException(code, message);
    }
    if (response.getType() != expectedType) {
      throw new IOException(
          "Server returned an unexpected " + actionName + " response.");
    }
    return response;
  }

  private AuctionMessage sendWonLotsRequest(
      AuctionMessage request, MessageType expectedType)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response;
    try {
      response = sendAndAwait(request, MEDIA_REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (ExecutionException failedRequest) {
      Throwable cause = failedRequest.getCause();
      if (cause instanceof IOException ioFailure) {
        throw ioFailure;
      }
      throw new IOException("Won-lots request failed.", cause);
    }
    if (response.getType() == MessageType.ERROR) {
      String code = response.getPayload().has("code")
          ? response.getPayload().get("code").getAsString()
          : AuctionMessage.ERR_INTERNAL_ERROR;
      String message = response.getPayload().has("message")
          ? response.getPayload().get("message").getAsString()
          : "Won-lots request failed.";
      throw new WonLotsException(code, message);
    }
    if (response.getType() != expectedType) {
      throw new IOException("Server returned an unexpected won-lots response.");
    }
    return response;
  }

  private AuctionMessage sendFavoriteRequest(AuctionMessage request, MessageType expectedType)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response;
    try {
      response = sendAndAwait(request, MEDIA_REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (ExecutionException failedRequest) {
      Throwable cause = failedRequest.getCause();
      if (cause instanceof IOException ioFailure) {
        throw ioFailure;
      }
      throw new IOException("Favorite request failed.", cause);
    }
    if (response.getType() == MessageType.ERROR) {
      String code = response.getPayload().has("code")
          ? response.getPayload().get("code").getAsString()
          : AuctionMessage.ERR_INTERNAL_ERROR;
      String message = response.getPayload().has("message")
          ? response.getPayload().get("message").getAsString()
          : "Favorite request failed.";
      throw new FavoriteException(code, message);
    }
    if (response.getType() != expectedType) {
      throw new IOException("Server returned an unexpected favorite response.");
    }
    return response;
  }

  private static void validateFavoriteItemId(long itemId) {
    if (itemId <= 0) {
      throw new IllegalArgumentException("Item ID must be positive.");
    }
  }

  /**
   * Starts an image upload using this authenticated TCP connection.
   *
   * @param expectedSizeBytes image size in bytes
   * @return server-generated media and upload identifiers with initial offset
   * @throws IOException if the request fails or the server rejects it
   * @throws InterruptedException if interrupted while waiting for the response
   * @throws TimeoutException if the server does not respond in time
   */
  public MediaUploadSession startMediaUpload(long expectedSizeBytes)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response =
        sendMediaRequest(
            AuctionMessage.startMediaUpload(nextRequestId(), expectedSizeBytes),
            MessageType.MEDIA_UPLOAD_STARTED);
    try {
      MediaUploadSession upload = new MediaUploadSession(
          response.getPayload().get("mediaId").getAsLong(),
          response.getPayload().get("uploadId").getAsString(),
          response.getPayload().get("expectedSizeBytes").getAsLong(),
          response.getPayload().get("nextOffset").getAsLong());
      if (upload.expectedSizeBytes() != expectedSizeBytes
          || upload.nextOffset() < 0
          || upload.nextOffset() > upload.expectedSizeBytes()) {
        throw new IOException("Server returned inconsistent media upload progress.");
      }
      return upload;
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid media upload response.", malformedResponse);
    }
  }

  /**
   * Sends one raw chunk and returns the server's committed next offset.
   *
   * @param uploadId opaque server-generated upload ID
   * @param byteOffset exact byte offset
   * @param bytes raw chunk data
   * @return server-acknowledged progress
   * @throws IOException if the request fails or is rejected
   * @throws InterruptedException if interrupted while waiting for the response
   * @throws TimeoutException if the acknowledgement is not received
   */
  public MediaChunkProgress appendMediaChunk(String uploadId, long byteOffset, byte[] bytes)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response =
        sendMediaRequest(
            AuctionMessage.appendMediaChunk(
                nextRequestId(), uploadId, byteOffset, bytes),
            MessageType.MEDIA_CHUNK_APPENDED);
    try {
      return new MediaChunkProgress(
          response.getPayload().get("uploadId").getAsString(),
          response.getPayload().get("nextOffset").getAsLong());
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid media chunk acknowledgement.",
          malformedResponse);
    }
  }

  /**
   * Completes an upload and returns metadata verified by the server.
   *
   * @param uploadId opaque server-generated upload ID
   * @return verified media metadata
   * @throws IOException if the request fails or is rejected
   * @throws InterruptedException if interrupted while waiting for the response
   * @throws TimeoutException if the server does not respond in time
   */
  public CompletedMedia completeMediaUpload(String uploadId)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response =
        sendMediaRequest(
            AuctionMessage.completeMediaUpload(nextRequestId(), uploadId),
            MessageType.MEDIA_UPLOAD_COMPLETED);
    try {
      return new CompletedMedia(
          response.getPayload().get("mediaId").getAsLong(),
          response.getPayload().get("uploadId").getAsString(),
          response.getPayload().get("sizeBytes").getAsLong(),
          response.getPayload().get("contentType").getAsString(),
          response.getPayload().get("sha256").getAsString());
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned invalid completed media metadata.",
          malformedResponse);
    }
  }

  /**
   * Retrieves authorized gallery metadata for an item.
   *
   * @param itemId item identifier
   * @return gallery metadata in position order
   * @throws IOException if the request fails or the response is malformed
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the server does not respond
   */
  public List<MediaMetadata> getItemMediaGallery(long itemId)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response = sendMediaRequest(
        AuctionMessage.getItemMediaGallery(nextRequestId(), itemId),
        MessageType.ITEM_MEDIA_GALLERY);
    try {
      JsonArray media = response.getPayload().getAsJsonArray("media");
      List<MediaMetadata> result = new ArrayList<>(media.size());
      int previousPosition = -1;
      for (JsonElement element : media) {
        JsonObject item = element.getAsJsonObject();
        MediaMetadata metadata = new MediaMetadata(
            item.get("mediaId").getAsLong(),
            item.get("position").getAsInt(),
            item.get("isCover").getAsBoolean(),
            item.get("contentType").getAsString(),
            item.get("sizeBytes").getAsLong(),
            item.get("sha256").getAsString());
        if (metadata.mediaId() <= 0
            || metadata.position() <= previousPosition
            || metadata.sizeBytes() < 1
            || metadata.sizeBytes() > 10L * 1024 * 1024
            || !isSupportedMediaType(metadata.contentType())
            || !metadata.sha256().matches("[0-9a-f]{64}")) {
          throw new IOException("Server returned inconsistent media gallery metadata.");
        }
        previousPosition = metadata.position();
        result.add(metadata);
      }
      return List.copyOf(result);
    } catch (IOException malformedMetadata) {
      throw malformedMetadata;
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid media gallery response.",
          malformedResponse);
    }
  }

  /**
   * Downloads and verifies one image sequentially using server-confirmed byte offsets.
   *
   * @param metadata READY media metadata obtained from the gallery API
   * @return complete verified image bytes and metadata
   * @throws IOException if a response is malformed, incomplete, or fails SHA-256 verification
   * @throws InterruptedException if interrupted while waiting for a chunk
   * @throws TimeoutException if a chunk request times out
   */
  public DownloadedMedia downloadMedia(MediaMetadata metadata)
      throws IOException, InterruptedException, TimeoutException {
    Objects.requireNonNull(metadata, "metadata");
    if (metadata.mediaId() <= 0
        || metadata.sizeBytes() < 1
        || metadata.sizeBytes() > 10L * 1024 * 1024
        || !metadata.sha256().matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("Invalid media metadata.");
    }

    ByteArrayOutputStream output = new ByteArrayOutputStream(
        Math.toIntExact(metadata.sizeBytes()));
    long offset = 0;
    while (offset < metadata.sizeBytes()) {
      MediaChunk chunk = downloadMediaChunk(metadata.mediaId(), offset);
      byte[] chunkBytes = chunk.bytes();
      if (chunkBytes.length == 0
          || chunk.nextOffset() > metadata.sizeBytes()) {
        throw new IOException("Server returned inconsistent media download progress.");
      }
      output.write(chunkBytes);
      offset = chunk.nextOffset();
    }

    byte[] bytes = output.toByteArray();
    if (bytes.length != metadata.sizeBytes()) {
      throw new IOException("Media download ended before the declared size.");
    }
    if (!metadata.sha256().equals(sha256(bytes))) {
      throw new IOException("Downloaded media failed SHA-256 verification.");
    }
    return new DownloadedMedia(metadata, bytes);
  }

  /**
   * Retrieves one fixed-size chunk. Normally callers should use {@link #downloadMedia} to
   * reassemble and verify the complete file.
   *
   * @param mediaId media identifier
   * @param offset exact requested byte offset
   * @return the correlated chunk and progress
   * @throws IOException if the request fails or the response is malformed
   * @throws InterruptedException if interrupted while waiting
   * @throws TimeoutException if the server does not respond
   */
  public MediaChunk downloadMediaChunk(long mediaId, long offset)
      throws IOException, InterruptedException, TimeoutException {
    if (mediaId <= 0 || offset < 0) {
      throw new IllegalArgumentException("Media ID and offset must be valid.");
    }
    AuctionMessage response = sendMediaRequest(
        AuctionMessage.downloadMediaChunk(nextRequestId(), mediaId, offset),
        MessageType.MEDIA_CHUNK_DOWNLOADED);
    try {
      JsonObject payload = response.getPayload();
      long responseMediaId = payload.get("mediaId").getAsLong();
      long responseOffset = payload.get("offset").getAsLong();
      long nextOffset = payload.get("nextOffset").getAsLong();
      String encoded = payload.get("dataBase64").getAsString();
      byte[] bytes = Base64.getDecoder().decode(encoded);
      long expectedNextOffset = Math.addExact(offset, bytes.length);
      if (responseMediaId != mediaId
          || responseOffset != offset
          || bytes.length == 0
          || bytes.length > MEDIA_CHUNK_BYTES
          || !Base64.getEncoder().encodeToString(bytes).equals(encoded)
          || nextOffset != expectedNextOffset) {
        throw new IOException("Server returned inconsistent media download progress.");
      }
      return new MediaChunk(responseMediaId, responseOffset, nextOffset, bytes);
    } catch (IOException malformedChunk) {
      throw malformedChunk;
    } catch (RuntimeException malformedResponse) {
      throw new IOException("Server returned an invalid media chunk response.",
          malformedResponse);
    }
  }

  private static String sha256(byte[] bytes) throws IOException {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IOException("SHA-256 is unavailable.", impossible);
    }
  }

  private static boolean isSupportedMediaType(String contentType) {
    return "image/jpeg".equals(contentType) || "image/png".equals(contentType);
  }

  /**
   * Uploads and completes an image sequentially, retrying one timed-out chunk with the same
   * offset and bytes. Acknowledged offsets, not send completion, drive progress.
   *
   * @param imageBytes complete image contents, at most 10 MiB
   * @return verified completed media metadata
   * @throws IOException if an upload step fails, is rejected, or returned metadata fails
   *     size or SHA-256 verification against the local image
   * @throws InterruptedException if interrupted while waiting for a response
   * @throws TimeoutException if the start, retry, or completion request times out
   */
  public CompletedMedia uploadMedia(byte[] imageBytes)
      throws IOException, InterruptedException, TimeoutException {
    Objects.requireNonNull(imageBytes, "imageBytes");
    if (imageBytes.length == 0 || imageBytes.length > 10 * 1024 * 1024) {
      throw new IllegalArgumentException("Image size must be between 1 byte and 10 MiB");
    }
    String expectedSha256 = sha256(imageBytes);
    MediaUploadSession upload = startMediaUpload(imageBytes.length);
    long acknowledgedOffset = upload.nextOffset();
    while (acknowledgedOffset < upload.expectedSizeBytes()) {
      int chunkLength =
          (int) Math.min(MEDIA_CHUNK_BYTES, upload.expectedSizeBytes() - acknowledgedOffset);
      byte[] chunk =
          Arrays.copyOfRange(
              imageBytes, Math.toIntExact(acknowledgedOffset),
              Math.toIntExact(acknowledgedOffset) + chunkLength);
      MediaChunkProgress progress;
      try {
        progress = appendMediaChunk(upload.uploadId(), acknowledgedOffset, chunk);
      } catch (TimeoutException lostAcknowledgement) {
        progress = appendMediaChunk(upload.uploadId(), acknowledgedOffset, chunk);
      }

      long expectedNextOffset = acknowledgedOffset + chunkLength;
      if (!upload.uploadId().equals(progress.uploadId())
          || progress.nextOffset() != expectedNextOffset) {
        throw new IOException("Server acknowledged an unexpected media upload offset.");
      }
      acknowledgedOffset = progress.nextOffset();
    }
    CompletedMedia completed = completeMediaUpload(upload.uploadId());
    if (completed.sizeBytes() != imageBytes.length) {
      throw new IOException("Uploaded media size does not match server metadata.");
    }
    if (!expectedSha256.equals(completed.sha256())) {
      throw new IOException("Uploaded media failed SHA-256 verification.");
    }
    return completed;
  }

  private AuctionMessage sendMediaRequest(AuctionMessage request, MessageType expectedType)
      throws IOException, InterruptedException, TimeoutException {
    AuctionMessage response;
    try {
      response =
          sendAndAwait(request, MEDIA_REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (ExecutionException failedRequest) {
      Throwable cause = failedRequest.getCause();
      if (cause instanceof IOException ioFailure) {
        throw ioFailure;
      }
      throw new IOException("Media request failed.", cause);
    }
    if (response.getType() == MessageType.ERROR) {
      String code = response.getPayload().has("code")
          ? response.getPayload().get("code").getAsString()
          : AuctionMessage.ERR_INTERNAL_ERROR;
      String message = response.getPayload().has("message")
          ? response.getPayload().get("message").getAsString()
          : "Media request failed.";
      throw new MediaUploadException(code, message);
    }
    if (response.getType() != expectedType) {
      throw new IOException("Server returned an unexpected media response.");
    }
    return response;
  }

  /** Start-upload response returned by the TCP API. */
  public record MediaUploadSession(
      long mediaId, String uploadId, long expectedSizeBytes, long nextOffset) {
  }

  /** Chunk acknowledgement returned by the TCP API. */
  public record MediaChunkProgress(String uploadId, long nextOffset) {
  }

  /** Verified metadata returned by the TCP API after completion. */
  public record CompletedMedia(
      long mediaId, String uploadId, long sizeBytes, String contentType, String sha256) {
  }

  /** Gallery metadata returned by the item-media API. */
  public record MediaMetadata(
      long mediaId,
      int position,
      boolean isCover,
      String contentType,
      long sizeBytes,
      String sha256) {
  }

  /** Complete image bytes verified against their gallery metadata. */
  public record DownloadedMedia(MediaMetadata metadata, byte[] bytes) {
    /** Validates metadata and defensively copies media bytes. */
    public DownloadedMedia {
      Objects.requireNonNull(metadata, "metadata");
      bytes = bytes.clone();
    }

    @Override
    public byte[] bytes() {
      return bytes.clone();
    }
  }

  /** One correlated download response chunk. */
  public record MediaChunk(long mediaId, long offset, long nextOffset, byte[] bytes) {
    /** Defensively copies chunk bytes. */
    public MediaChunk {
      bytes = bytes.clone();
    }

    @Override
    public byte[] bytes() {
      return bytes.clone();
    }
  }

  /** Seller-owned item and its auction history. */
  public record MySellingItem(
      long itemId,
      String name,
      String description,
      String category,
      String location,
      boolean isActive,
      String createdAtUtc,
      List<MySellingAuction> auctions) {
    /** Defensively copies the auction list. */
    public MySellingItem {
      auctions = List.copyOf(auctions);
    }
  }

  /** Auction summary included in seller inventory responses. */
  public record MySellingAuction(
      long auctionId,
      String status,
      long startingPriceVnd,
      String startTimeUtc,
      String endTimeUtc,
      Long sessionId) {
  }

  /** Item data returned by the authenticated favorites API. */
  public record MyFavoriteItem(
      long itemId,
      String name,
      String description,
      String category,
      String location,
      boolean isActive,
      String createdAtUtc,
      String favoritedAtUtc) {
  }

  /** A finished auction won by the authenticated user. */
  public record MyWonLot(
      long auctionId,
      long itemId,
      String status,
      long winningAmountVnd,
      String winningBidTimeUtc,
      String startTimeUtc,
      String endTimeUtc,
      Long sessionId,
      String itemName,
      String description,
      String category,
      String location,
      boolean isActive) {
  }

  /**
   * Represents a server-side rejection of a won-lots request.
   */
  public static final class WonLotsException extends IOException {
    private final String errorCode;

    /** Creates a won-lots rejection exception. */
    public WonLotsException(String errorCode, String message) {
      super(message);
      this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public String getErrorCode() {
      return errorCode;
    }
  }

  /**
   * Represents a server-side rejection of a favorite request.
   */
  public static final class FavoriteException extends IOException {
    private final String errorCode;

    /** Creates a favorites rejection exception. */
    public FavoriteException(String errorCode, String message) {
      super(message);
      this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public String getErrorCode() {
      return errorCode;
    }
  }

  /** Server-side rejection of an atomic listing request. */
  public static final class ListingCreationException extends IOException {
    private final String errorCode;

    /**
     * Creates a listing rejection exception.
     *
     * @param errorCode protocol error code
     * @param message human-readable error message
     */
    public ListingCreationException(String errorCode, String message) {
      super(message);
      this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public String getErrorCode() {
      return errorCode;
    }
  }

  /**
   * Represents a server-side rejection of a media request.
   */
  public static final class MediaUploadException extends IOException {
    private final String errorCode;

    /** Creates a media upload rejection exception. */
    public MediaUploadException(String errorCode, String message) {
      super(message);
      this.errorCode = errorCode;
    }

    public String getErrorCode() {
      return errorCode;
    }
  }

  /** Server-side rejection of an auction join, leave, or bid request. */
  public static final class AuctionActionException extends IOException {
    private final String errorCode;

    /**
     * Creates an auction-action rejection exception.
     *
     * @param errorCode protocol error code
     * @param message human-readable error message
     */
    public AuctionActionException(String errorCode, String message) {
      super(message);
      this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public String getErrorCode() {
      return errorCode;
    }
  }

  /** Server-side rejection of a seller item update or delete request. */
  public static final class ItemOperationException extends IOException {
    private final String errorCode;

    /**
     * Creates an item-operation rejection exception.
     *
     * @param errorCode protocol error code
     * @param message human-readable error message
     */
    public ItemOperationException(String errorCode, String message) {
      super(message);
      this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public String getErrorCode() {
      return errorCode;
    }
  }

  /**
   * Phát sự kiện {@code ITEM_LIST_UPDATED} tới các listener của đúng đợt đấu giá
   * trong payload. Một listener bị lỗi không làm gián đoạn các listener khác.
   *
   * @param message bản tin sự kiện chứa {@code sessionId}
   */
  private void dispatchSessionItemListeners(AuctionMessage message) {
    Long sessionId = null;
    try {
      if (message.getPayload().has("sessionId")) {
        sessionId = message.getPayload().get("sessionId").getAsLong();
      }
    } catch (RuntimeException _) {
      sessionId = null;
    }
    if (sessionId == null) {
      return;
    }

    Set<Consumer<AuctionMessage>> listeners = sessionItemListeners.get(sessionId);
    if (listeners == null || listeners.isEmpty()) {
      return;
    }
    for (Consumer<AuctionMessage> listener : listeners) {
      try {
        listener.accept(message);
      } catch (Exception _) {
        // Bỏ qua lỗi từ callback để không làm dừng luồng đọc
      }
    }
  }

  private void readerLoop() {
    try (InputStream in = new BufferedInputStream(socket.getInputStream())) {
      while (!closed.get()) {
        AuctionMessage message;
        try {
          message = codec.readMessage(in);
        } catch (MessageCodec.ProtocolException e) {
          continue;
        }
        if (message == null) {
          break;
        }

        String requestId = message.getRequestId();
        if (requestId != null) {
          CompletableFuture<AuctionMessage> future = pendingRequests.remove(requestId);
          if (future != null) {
            future.complete(message);
          }
        }

<<<<<<< HEAD
        // Phát sự kiện đến tất cả listener đăng ký cho loại bản tin này.
        // Một listener bị lỗi không làm gián đoạn các listener khác.
        Set<Consumer<AuctionMessage>> listeners = eventListeners.get(message.getType());
        if (listeners != null && !listeners.isEmpty()) {
          for (Consumer<AuctionMessage> listener : listeners) {
            try {
              listener.accept(message);
            } catch (Exception _) {
              // Bỏ qua lỗi từ callback để không làm dừng luồng đọc
              // và không chặn các listener khác nhận sự kiện.
            }
          }
        }

        // Listener kiểu wildcard (nhiều bản tin) luôn nhận mọi bản tin.
        for (Consumer<AuctionMessage> listener : wildcardListeners) {
          try {
            listener.accept(message);
          } catch (Exception _) {
            // Bỏ qua lỗi từ callback để không làm dừng luồng đọc
=======
        for (Consumer<AuctionMessage> listener : messageListeners) {
          try {
            listener.accept(message);
          } catch (Exception _) {
            // Ignore callback failures so the reader thread can continue.
>>>>>>> origin/fix/media-authorization-tests
          }
        }

        // Sự kiện cập nhật lot theo đợt: chỉ phát cho các listener của đúng đợt đó.
        if (message.getType() == MessageType.ITEM_LIST_UPDATED) {
          dispatchSessionItemListeners(message);
        }
      }
    } catch (IOException _) {
      // Đóng kết nối bình thường hoặc mất mạng
    } finally {
      close();
    }
  }

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }

    IOException closeEx = new IOException("Connection closed.");

    for (CompletableFuture<AuctionMessage> future : pendingRequests.values()) {
      future.completeExceptionally(closeEx);
    }
    pendingRequests.clear();
    eventListeners.clear();
    sessionItemListeners.clear();

    if (writer != null) {
      try {
        writer.close();
      } catch (IOException _) {
        // Bỏ qua lỗi dọn dẹp khi đóng luồng ghi
      }
    }

    if (socket != null) {
      try {
        socket.close();
      } catch (IOException _) {
        // Bỏ qua lỗi dọn dẹp khi đóng socket
      }
    }
  }
}