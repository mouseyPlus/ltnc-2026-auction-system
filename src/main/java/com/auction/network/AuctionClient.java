package com.auction.network;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Client kết nối TCP tới server đấu giá, hỗ trợ gửi tin và nhận sự kiện bất đồng bộ. */
public class AuctionClient implements AutoCloseable {
  private final MessageCodec codec = new MessageCodec();
  private final AtomicLong requestCounter = new AtomicLong(0);
  private final Map<String, CompletableFuture<AuctionMessage>> pendingRequests
      = new ConcurrentHashMap<>();
  private final AtomicBoolean closed = new AtomicBoolean(false);

  private volatile Socket socket;
  private ConnectionWriter writer;
  private Consumer<AuctionMessage> messageListener;
  private Thread readerThread;

  /**
   * Mở kết nối TCP tới server đấu giá và khởi chạy luồng đọc tin nhắn nền.
   *
   * @param host địa chỉ máy chủ
   * @param port cổng kết nối của máy chủ
   * @param messageListener hàm xử lý mỗi khi nhận được tin nhắn từ server (có thể là {@code null})
   * @throws IOException nếu không thể kết nối tới máy chủ
   */
  public void connect(
      String host, int port, Consumer<AuctionMessage> messageListener) throws IOException {
    Objects.requireNonNull(host, "host must be non-null.");
    this.messageListener = messageListener;
    this.socket = new Socket(host, port);
    this.writer = new ConnectionWriter(socket.getOutputStream(), codec);

    this.readerThread = new Thread(this::readerLoop, "auction-client-reader");
    this.readerThread.setDaemon(true);
    this.readerThread.start();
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

        Consumer<AuctionMessage> listener = this.messageListener;
        if (listener != null) {
          try {
            listener.accept(message);
          } catch (Exception _) {
            // Bỏ qua lỗi từ callback phía ngoài để không làm dừng luồng đọc
          }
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