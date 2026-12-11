package com.auction.network;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Máy chủ TCP xử lý kết nối client, quản lý đăng ký theo dõi và phát sự kiện đấu giá realtime.
 */
public class AuctionServer implements AuctionServiceGateway.AuctionEventListener, AutoCloseable {
  private final int port;
  private final AuctionServiceGateway gateway;
  private final MessageCodec codec;
  private final Set<ClientHandler> activeHandlers = ConcurrentHashMap.newKeySet();
  private final ConcurrentHashMap<Long, Set<ClientHandler>> subscriptions =
      new ConcurrentHashMap<>();
  private final AtomicBoolean running = new AtomicBoolean(false);

  private volatile ServerSocket serverSocket;
  private ExecutorService clientExecutor;
  private ExecutorService eventExecutor;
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
  public void start() throws IOException {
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

    eventExecutor = Executors.newSingleThreadExecutor(r -> {
      Thread t = new Thread(r, "auction-event-broadcaster");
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
        ClientHandler handler = new ClientHandler(clientSocket, this, gateway, codec);
        activeHandlers.add(handler);
        clientExecutor.submit(handler);
      } catch (SocketException e) {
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
   * Chỉ đăng ký listener với {@code gateway} khi phòng có client đầu tiên (0 -> 1).
   *
   * @param auctionId mã phiên đấu giá cần theo dõi
   * @param handler bộ xử lý kết nối của client đăng ký
   */
  public void subscribe(long auctionId, ClientHandler handler) {
    subscriptions.compute(auctionId, (id, set) -> {
      if (set == null) {
        set = ConcurrentHashMap.newKeySet();
        set.add(handler);

        gateway.addEventListener(id, this);

      } else {
        set.add(handler);
      }
      return set;
    });
  }

  /**
   * Hủy đăng ký theo dõi phiên đấu giá của một client handler.
   * Chỉ gỡ listener khỏi {@code gateway} khi client cuối cùng rời phòng (1 -> 0).
   *
   * @param auctionId mã phiên đấu giá cần hủy theo dõi
   * @param handler bộ xử lý kết nối của client cần gỡ bỏ
   */
  public void unsubscribe(long auctionId, ClientHandler handler) {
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
   * Gỡ bỏ client handler khỏi danh sách kết nối đang hoạt động của máy chủ.
   * Phạm vi: 1 kết nối client.
   * Dùng khi: Client ngắt kết nối (gửi {@code DISCONNECT}, tắt app, rớt mạng).
   * Nhiệm vụ của Server: Gỡ {@code handler} khỏi {@code activeHandlers}
   * để tránh giữ tham chiếu gây memory leak;
   * các client khác & server vẫn chạy bình thường.
   *
   * @param handler bộ xử lý kết nối đã đóng
   */
  public void unregisterHandler(ClientHandler handler) {
    activeHandlers.remove(handler);
  }

  @Override
  public void onBidUpdate(AuctionServiceGateway.BidUpdateEvent event) {
    dispatchBroadcast(
        event.getAuctionId(), AuctionMessage.event(MessageType.BID_UPDATE, event.toJson()));
  }

  @Override
  public void onAuctionStarted(AuctionServiceGateway.AuctionStartedEvent event) {
    dispatchBroadcast(
        event.getAuctionId(), AuctionMessage.event(MessageType.AUCTION_STARTED, event.toJson()));
  }

  @Override
  public void onAuctionClosed(AuctionServiceGateway.AuctionClosedEvent event) {
    dispatchBroadcast(
        event.getAuctionId(), AuctionMessage.event(MessageType.AUCTION_CLOSED, event.toJson()));
  }

  private void dispatchBroadcast(long auctionId, AuctionMessage event) {
    ExecutorService executor = this.eventExecutor;
    if (!running.get() || executor == null || executor.isShutdown()) {
      return;
    }

    try {
      executor.submit(() -> broadcast(auctionId, event));
    } catch (RejectedExecutionException _) {
      // Bỏ qua nếu server đang trong quá trình dừng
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
   * Dừng máy chủ, đóng socket lắng nghe và ngắt toàn bộ kết nối client đang mở.
   * Phạm vi: Toàn bộ server.
   * Dùng khi: Tắt ứng dụng hoặc teardown sau khi chạy test.
   * Nhiệm vụ của Server: Ngừng {@code ServerSocket}, gỡ {@code listener} khỏi {@code gateway},
   * đóng toàn bộ {@code activeHandlers}, xóa sạch {@code subscriptions},
   * và tắt {@code clientExecutor}.
   */
  public synchronized void stop() {
    if (!running.compareAndSet(true, false)) {
      return;
    }

    if (serverSocket != null) {
      try {
        serverSocket.close();
      } catch (IOException _) {
        // Bỏ qua lỗi khi đóng socket trong quá trình dừng server
      }

      for (ClientHandler handler : activeHandlers) {
        handler.close();
      }
    }

    // gateway.removeEventListener(id, this) trong stop() được giữ lại
    // với vai trò là lưới an toàn khi tắt server

    for (Long auctionId : subscriptions.keySet()) {
      subscriptions.computeIfPresent(auctionId, (id, set) -> {
        gateway.removeEventListener(id, this);
        return null;
      });
    }

    activeHandlers.clear();
    subscriptions.clear();

    if (clientExecutor != null) {
      clientExecutor.shutdownNow();
    }
  }

  @Override
  public void close() {
    stop();
  }
}