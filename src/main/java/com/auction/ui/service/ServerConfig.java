package com.auction.ui.service;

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
 */
public final class ServerConfig {

  /** Default server host when {@code auction.server.host} is not set. */
  public static final String DEFAULT_HOST = "127.0.0.1";

  /** Default server port when {@code auction.server.port} is not set. */
  public static final int DEFAULT_PORT = 8080;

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
}
