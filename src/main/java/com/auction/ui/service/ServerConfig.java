package com.auction.ui.service;

import java.net.InetSocketAddress;
import java.util.Optional;

/**
 * Điểm cấu hình duy nhất cho host/port của máy chủ mà client kết nối tới.
 * Giá trị đọc từ system properties {@code auction.server.host} và
 * {@code auction.server.port}; khi không có, dùng mặc định tương thích
 * ngược {@code 127.0.0.1:8080}.
 *
 * <p>Mọi controller phải dùng lớp này thay vì tự đọc system properties,
 * để tránh các cấu hình kết nối lệch nhau giữa các màn hình. Khi chạy qua
 * Maven, hai thuộc tính này được truyền từ POM:
 * {@code mvn javafx:run -Dauction.server.host=<LAN-IP>}.</p>
 *
 * <p>Ước lượng endpoint khi kết nối (xem {@link #endpoint()}):
 * <ol>
 *   <li>Host được chỉ định rõ ràng (property khác giá trị mặc định
 *       {@code 127.0.0.1}) → dùng trực tiếp, bỏ qua discovery.</li>
 *   <li>Ngược lại → thử UDP broadcast discovery trên LAN; khi thành công,
 *       dùng địa chỉ IP của máy chủ và cổng TCP mà máy chủ quảng bá.</li>
 *   <li>Discovery thất bại → dùng lại host/port từ cấu hình hoặc mặc định
 *       {@code 127.0.0.1:8080}.</li>
 * </ol>
 * Discovery có thể tắt bằng {@code -Dauction.server.discovery=false}
 * (ví dụ khi chạy client trên chính máy chủ và muốn giữ loopback).</p>
 */
public final class ServerConfig {

  /** Default server host when {@code auction.server.host} is not set. */
  public static final String DEFAULT_HOST = "127.0.0.1";

  /** Default server port when {@code auction.server.port} is not set. */
  public static final int DEFAULT_PORT = 8080;

  /** Property tắt UDP discovery khi đặt thành {@code false}. */
  static final String DISCOVERY_ENABLED_PROPERTY = "auction.server.discovery";

  private static volatile Endpoint cachedEndpoint;

  /** Host và port TCP của máy chủ đã được ước lượng cho phiên làm việc. */
  public record Endpoint(String host, int port) {}

  private ServerConfig() {}

  /**
   * Returns the configured server host.
   *
   * @return value of {@code auction.server.host}, or {@code 127.0.0.1} when unset or blank
   */
  public static String host() {
    String host = System.getProperty("auction.server.host");
    if (host == null || host.isBlank()) {
      return DEFAULT_HOST;
    }
    return host.trim();
  }

  /**
   * Returns the configured server port.
   *
   * @return value of {@code auction.server.port}, or {@code 8080} when unset or invalid
   */
  public static int port() {
    String raw = System.getProperty("auction.server.port");
    if (raw == null || raw.isBlank()) {
      return DEFAULT_PORT;
    }
    try {
      int port = Integer.parseInt(raw.trim());
      if (port < 1 || port > 65535) {
        return DEFAULT_PORT;
      }
      return port;
    } catch (NumberFormatException _) {
      return DEFAULT_PORT;
    }
  }

  /**
   * Returns {@code true} when {@code auction.server.host} explicitly overrides
   * the default loopback host. Giá trị mặc định được POM tiêm vào
   * ({@code 127.0.0.1}) không được coi là chỉ định rõ ràng, để discovery
   * vẫn được ưu tiên khi chạy qua {@code mvn javafx:run}.
   *
   * @return whether an explicit host override is present
   */
  public static boolean hasExplicitHostOverride() {
    String host = host();
    return !DEFAULT_HOST.equals(host);
  }

  /**
   * Returns whether UDP LAN discovery is enabled
   * ({@code auction.server.discovery} defaults to enabled).
   *
   * @return whether discovery may run
   */
  public static boolean discoveryEnabled() {
    String raw = System.getProperty(DISCOVERY_ENABLED_PROPERTY);
    return raw == null || !raw.isBlank() && !"false".equalsIgnoreCase(raw.trim());
  }

  /**
   * Resolves the TCP endpoint to connect to, theo thứ tự ưu tiên:
   * override rõ ràng → UDP discovery → cấu hình/mặc định. Kết quả được
   * cache cho toàn bộ phiên làm việc; gọi {@link #resetCachedEndpoint()}
   * khi cần ước lượng lại (chủ yếu dùng trong test).
   *
   * <p>Có thể blocking tối đa khoảng {@code LanServerDiscovery.DEFAULT_TIMEOUT_MS}
   * khi lần đầu được gọi và discovery được bật; các caller hiện tại đều chạy
   * trên background thread, không trên JavaFX Application Thread.</p>
   *
   * @return resolved server endpoint
   */
  public static Endpoint endpoint() {
    Endpoint cached = cachedEndpoint;
    if (cached != null) {
      return cached;
    }

    synchronized (ServerConfig.class) {
      if (cachedEndpoint != null) {
        return cachedEndpoint;
      }
      cachedEndpoint = resolveEndpoint();
      return cachedEndpoint;
    }
  }

  /** Clears the cached endpoint so the next {@link #endpoint()} re-resolves. */
  public static void resetCachedEndpoint() {
    cachedEndpoint = null;
  }

  private static Endpoint resolveEndpoint() {
    String configuredHost = host();
    int configuredPort = port();

    if (!discoveryEnabled() || hasExplicitHostOverride()) {
      return new Endpoint(configuredHost, configuredPort);
    }

    try {
      Optional<InetSocketAddress> discovered = LanServerDiscovery.discover();
      if (discovered.isPresent()) {
        InetSocketAddress address = discovered.get();
        return new Endpoint(
            address.getAddress().getHostAddress(),
            address.getPort());
      }
    } catch (RuntimeException e) {
      System.err.println("LAN discovery crashed, falling back: " + e.getMessage());
    }

    System.out.println("LAN discovery unavailable; using configured server "
        + configuredHost + ":" + configuredPort);
    return new Endpoint(configuredHost, configuredPort);
  }
}
