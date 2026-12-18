package com.auction.network;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Máy chủ TCP xử lý kết nối client, quản lý đăng ký theo dõi và phát sự kiện đấu giá realtime.
 */
public class AuctionServer implements AuctionServiceGateway.AuctionEventListener, AutoCloseable {
  private final int port;
  private final AuctionServiceGateway gateway;
  private final MessageCodec codec;
  private final Set<ClientHandler> activeHandlers = ConcurrentHashMap.newKeySet();
  private final ConcurrentHashMap<Long, Set<ClientHandler>> subscriptions
      = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<Long, Set<ClientHandler>> sessionSubscriptions
      = new ConcurrentHashMap<>();
  private final AtomicBoolean running = new AtomicBoolean(false);

  private volatile ServerSocket serverSocket;
  private volatile ExecutorService clientExecutor;
  private Thread acceptThread;

  /**
   * Khởi tạo máy chủ đấu giá với cổng lắng nghe và gateway kết nối tầng dịch vụ.
   *
   * @param port cổng TCP để máy chủ lắng nghe (truyền {@code 0} để tự chọn cổng trống)
   * @param gateway lớp trung gian giao tiếp với tầng nghiệp vụ đấu giá
   */
  public AuctionServer(int port, AuctionServiceGateway gateway) {
    this.port = port;
    this.gateway = gateway;
    this.codec = new MessageCodec();
  }

  /**
   * Khởi động máy chủ TCP và bắt đầu chấp nhận kết nối từ các client.
   *
   * @throws IOException nếu không thể mở socket lắng nghe trên cổng đã cấu hình
   */
  public synchronized void start() throws IOException {
    if (running.get()) {
      return;
    }

    serverSocket = new ServerSocket(port);
    running.set(true);

    clientExecutor = Executors.newCachedThreadPool(r -> {
      Thread t = new Thread(r, "auction-client-handler");
      t.setDaemon(true);
      return t;
    });

    acceptThread = new Thread(this::acceptLoop, "auction-server-accept");
    acceptThread.setDaemon(true);
    acceptThread.start();
  }

  // Getters
  /**
   * Trả về cổng cục bộ thực tế mà máy chủ đang lắng nghe.
   *
   * @return số hiệu cổng cục bộ, hoặc {@code -1} nếu máy chủ chưa khởi động
   */
  public int getLocalPort() {
    ServerSocket ss = this.serverSocket;
    return (ss != null) ? ss.getLocalPort() : -1;
  }

  public boolean isRunning() {
    return running.get();
  }

  private void acceptLoop() {
    while (running.get()) {
      try {
        Socket clientSocket = serverSocket.accept();
        ExecutorService executor = this.clientExecutor;
        if (!running.get() || executor == null || executor.isShutdown()) {
          closeQuietly(clientSocket);
          break;
        }

        ClientHandler handler = new ClientHandler(clientSocket, this, gateway, codec);
        activeHandlers.add(handler);

        if (!running.get() || executor.isShutdown()) {
          activeHandlers.remove(handler);
          handler.close();
          break;
        }

        try {
          clientExecutor.submit(handler);
        } catch (RejectedExecutionException e) {
          activeHandlers.remove(handler);
          handler.close();
          break;
        }

      } catch (SocketException _) {
        if (!running.get()) {
          break;  // Đóng bình thường khi gọi stop()
        }
      } catch (IOException _) {
        if (!running.get()) {
          break;
        }
      }
    }
  }

  /**
   * Đăng ký một client handler nhận sự kiện realtime của phiên đấu giá.
   *
   * @param auctionId mã phiên đấu giá cần theo dõi
   * @param handler bộ xử lý kết nối của client đăng ký
   */
  public void subscribe(long auctionId, ClientHandler handler) {
    if (auctionId <= 0) {
      throw new IllegalArgumentException("Invalid auctionId: " + auctionId);
    }
    Objects.requireNonNull(handler, "handler");

    subscriptions.compute(auctionId, (id, set) -> {
      Set<ClientHandler> target = (set == null) ? ConcurrentHashMap.newKeySet() : set;
      boolean empty = target.isEmpty();
      target.add(handler);
      if (empty) {
        gateway.addEventListener(id, this);
      }
      return target;
    });
  }

  /**
   * Hủy đăng ký theo dõi phiên đấu giá của một client handler.
   *
   * @param auctionId mã phiên đấu giá cần hủy theo dõi
   * @param handler bộ xử lý kết nối của client cần gỡ bỏ
   */
  public void unsubscribe(long auctionId, ClientHandler handler) {
    if (handler == null) {
      return;
    }
    subscriptions.computeIfPresent(auctionId, (id, set) -> {
      set.remove(handler);
      if (set.isEmpty()) {
        gateway.removeEventListener(id, this);
        return null;
      }
      return set;
    });
  }

  /**
   * Đăng ký một client handler nhận sự kiện cập nhật danh sách lot của một đợt đấu giá.
   *
   * @param sessionId mã đợt đấu giá cần theo dõi
   * @param handler   bộ xử lý kết nối của client đăng ký
   */
  public void subscribeSession(long sessionId, ClientHandler handler) {
    if (sessionId <= 0) {
      throw new IllegalArgumentException("Invalid sessionId: " + sessionId);
    }
    Objects.requireNonNull(handler, "handler");

    sessionSubscriptions.compute(sessionId, (id, set) -> {
      Set<ClientHandler> target = (set == null) ? ConcurrentHashMap.newKeySet() : set;
      target.add(handler);
      return target;
    });
  }

  /**
   * Hủy đăng ký theo dõi cập nhật danh sách lot của một đợt đấu giá.
   *
   * @param sessionId mã đợt đấu giá cần hủy theo dõi
   * @param handler   bộ xử lý kết nối của client cần gỡ bỏ
   */
  public void unsubscribeSession(long sessionId, ClientHandler handler) {
    if (handler == null) {
      return;
    }
    sessionSubscriptions.computeIfPresent(sessionId, (id, set) -> {
      set.remove(handler);
      if (set.isEmpty()) {
        return null;
      }
      return set;
    });
  }

  /**
   * Unregisters a client handler from the server's active connections.
   * Removes the handler from all auction subscriptions to prevent memory leaks.
   *
   * @param handler the client handler that has been closed
   */
  public void unregisterHandler(ClientHandler handler) {
    if (handler == null) {
      return;
    }

    activeHandlers.remove(handler);

    for (Long auctionId : subscriptions.keySet()) {
      unsubscribe(auctionId, handler);
    }
<<<<<<< HEAD
=======

    // Gỡ client khỏi tất cả Auction Session đang theo dõi.
>>>>>>> origin/fix/media-authorization-tests
    for (Long sessionId : sessionSubscriptions.keySet()) {
      unsubscribeSession(sessionId, handler);
    }
  }

  @Override
  public void onBidUpdate(AuctionServiceGateway.BidUpdateEvent event) {
    broadcast(
        event.auctionId(), AuctionMessage.event(MessageType.BID_UPDATE, event.toJson()));
  }

  @Override
  public void onAuctionStarted(AuctionServiceGateway.AuctionStartedEvent event) {
    broadcast(
        event.auctionId(), AuctionMessage.event(MessageType.AUCTION_STARTED, event.toJson()));
  }

  @Override
  public void onAuctionClosed(AuctionServiceGateway.AuctionClosedEvent event) {
    broadcast(
        event.auctionId(), AuctionMessage.event(MessageType.AUCTION_CLOSED, event.toJson()));
  }

  /**
   * Broadcasts an event to all clients currently connected to the server.
   *
   * <p>It is intended for server-wide notifications, such as updates to the
   * auction session list displayed on the Home page.</p>
   *
   * @param event the event message to send to all connected clients
   * @throws NullPointerException if the event is null
   */
  public void broadcastSessions(AuctionMessage event) {
    Objects.requireNonNull(event, "event");

    for (ClientHandler handler : activeHandlers) {
      if (!handler.sendEvent(event)) {
        handler.close();
      }
    }
  }

  /**
   * Đăng ký một client nhận cập nhật danh sách item của Auction Session.
   *
   * @param sessionId mã Auction Session cần theo dõi
   * @param handler client đăng ký theo dõi
   */
  public void subscribeSession(long sessionId, ClientHandler handler) {
    if (sessionId <= 0) {
      throw new IllegalArgumentException("Invalid sessionId: " + sessionId);
    }
    Objects.requireNonNull(handler, "handler");

    sessionSubscriptions.compute(sessionId, (id, set) -> {
      Set<ClientHandler> target =
          (set == null) ? ConcurrentHashMap.newKeySet() : set;
      target.add(handler);
      return target;
    });
  }

  /**
   * Hủy đăng ký nhận cập nhật danh sách item của Auction Session.
   *
   * @param sessionId mã Auction Session cần hủy theo dõi
   * @param handler client cần gỡ đăng ký
   */
  public void unsubscribeSession(long sessionId, ClientHandler handler) {
    if (handler == null) {
      return;
    }

    sessionSubscriptions.computeIfPresent(sessionId, (id, set) -> {
      set.remove(handler);
      return set.isEmpty() ? null : set;
    });
  }

  /**
   * Phát cập nhật danh sách item đến các client đang xem đúng Auction Session.
   *
   * @param sessionId mã Auction Session nhận cập nhật
   * @param event bản tin cập nhật danh sách item
   */
  public void broadcastItems(long sessionId, AuctionMessage event) {
    Set<ClientHandler> subscribers = sessionSubscriptions.get(sessionId);
    if (subscribers == null || subscribers.isEmpty()) {
      return;
    }

    for (ClientHandler handler : subscribers) {
      if (!handler.sendEvent(event)) {
        handler.close();
      }
    }
  }

  private void broadcast(long auctionId, AuctionMessage event) {
    Set<ClientHandler> subscribers = subscriptions.get(auctionId);
    if (subscribers == null || subscribers.isEmpty()) {
      return;
    }

    for (ClientHandler handler : subscribers) {
      if (!handler.sendEvent(event)) {
        handler.close();
      }
    }
  }

  /**
   * Phát sự kiện {@code SESSION_LIST_UPDATED} đến toàn bộ các client đang kết nối.
   * Dùng khi danh sách đợt đấu giá thay đổi (tạo mới, cập nhật, đổi trạng thái).
   *
   * @param event bản tin sự kiện cần phát
   */
  public void broadcastSessionListUpdated(AuctionMessage event) {
    Objects.requireNonNull(event, "event");
    for (ClientHandler handler : activeHandlers) {
      if (!handler.sendEvent(event)) {
        handler.close();
      }
    }
  }

  /**
   * Phát sự kiện {@code ITEM_LIST_UPDATED} đến các client đang đăng ký theo dõi
   * đợt đấu giá bị ảnh hưởng.
   *
   * @param sessionId mã đợt đấu giá có danh sách lot thay đổi
   * @param event     bản tin sự kiện cần phát
   */
  public void broadcastItemListUpdated(long sessionId, AuctionMessage event) {
    Objects.requireNonNull(event, "event");
    Set<ClientHandler> subscribers = sessionSubscriptions.get(sessionId);
    if (subscribers == null || subscribers.isEmpty()) {
      return;
    }
    for (ClientHandler handler : subscribers) {
      if (!handler.sendEvent(event)) {
        handler.close();
      }
    }
  }

  /**
   * Dừng máy chủ, đóng socket lắng nghe và ngắt toàn bộ kết nối client đang mở.
   * Phạm vi: Toàn bộ server.
   * Dùng khi: Tắt ứng dụng hoặc teardown sau khi chạy test.
   * Nhiệm vụ của Server: Ngừng {@code ServerSocket}, gỡ {@code listener} khỏi {@code gateway},
   * đóng toàn bộ {@code activeHandlers}, xóa sạch {@code subscriptions},
   * và tắt {@code clientExecutor}.
   */
  public synchronized void stop() {
    running.set(false);
    boolean interrupted = Thread.interrupted();

    try {
      // 1. Đóng ServerSocket để ngừng nhận kết nối mới
      if (serverSocket != null) {
        try {
          serverSocket.close();
        } catch (IOException _) {
          // Bỏ qua lỗi khi đóng socket
        }
      }

      // 2. Chờ acceptThread kết thúc
      Thread acceptThreadToJoin = acceptThread;
      if (acceptThreadToJoin != null && acceptThreadToJoin != Thread.currentThread()) {
        while (acceptThreadToJoin.isAlive()) {
          try {
            acceptThreadToJoin.join();
          } catch (InterruptedException interruption) {
            interrupted = true;
          }
        }
      }

      // 3. Gỡ listener khỏi Gateway
      for (Long auctionId : subscriptions.keySet()) {
        gateway.removeEventListener(auctionId, this);
      }

      subscriptions.clear();
      sessionSubscriptions.clear();
      // 4. Đóng tất cả ClientHandler
      for (ClientHandler handler : activeHandlers) {
        handler.close();
      }
      activeHandlers.clear();
      // 5. Dừng ExecutorService và chờ các handler kết thúc
      ExecutorService executor = clientExecutor;
      if (executor != null) {
        executor.shutdownNow();
        while (!executor.isTerminated()) {
          try {
            executor.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
          } catch (InterruptedException interruption) {
            interrupted = true;
          }
        }
        clientExecutor = null;
      }
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  @Override
  public void close() {
    stop();
  }

  private static void closeQuietly(Socket socket) {
    if (socket == null) {
      return;
    }
    try {
      socket.close();
    } catch (IOException _) {
      // Bỏ qua lỗi khi đóng socket
    }
  }
}