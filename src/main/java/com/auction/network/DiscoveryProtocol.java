package com.auction.network;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/**
 * Giao thức UDP discovery tối giản cho phép client tìm máy chủ trên cùng LAN.
 *
 * <p>Request và response là các gói UDP chứa một JSON object duy nhất:
 * request gồm {@code app} (định danh ứng dụng) và {@code protocol} (phiên bản
 * giao thức); response bổ sung thêm {@code tcpPort} của máy chủ TCP đang chạy.
 * Không có thông tin nào khác (dữ liệu database, cấu hình nội bộ) được trả về.</p>
 */
public final class DiscoveryProtocol {

  /** Định danh ứng dụng dùng để lọc phản hồi từ ứng dụng khác trên cùng LAN. */
  public static final String APPLICATION_ID = "online-auction-system";

  /** Phiên bản giao thức discovery; phản hồi sai phiên bản sẽ bị bỏ qua. */
  public static final int PROTOCOL_VERSION = 1;

  /** Cổng UDP mặc định cho discovery, chạy alongside cổng TCP 8080. */
  public static final int DEFAULT_DISCOVERY_PORT = 8888;

  /** Kích thước buffer tối đa cho một gói discovery. */
  public static final int MAX_PACKET_BYTES = 512;

  private DiscoveryProtocol() {}

  /**
   * Builds the UDP discovery request sent by clients as a broadcast.
   *
   * @return JSON request payload
   */
  public static String encodeRequest() {
    JsonObject request = new JsonObject();
    request.addProperty("app", APPLICATION_ID);
    request.addProperty("protocol", PROTOCOL_VERSION);
    return request.toString();
  }

  /**
   * Validates an incoming request and builds the unicast response payload.
   *
   * @param requestJson raw request payload received over UDP
   * @param tcpPort TCP port of the local auction server
   * @return JSON response payload, or empty when the request is invalid
   */
  public static java.util.Optional<String> responseFor(String requestJson, int tcpPort) {
    JsonObject request = parse(requestJson);
    if (request == null
        || !matches(request)
        || tcpPort < 1
        || tcpPort > 65535) {
      return java.util.Optional.empty();
    }

    JsonObject response = new JsonObject();
    response.addProperty("app", APPLICATION_ID);
    response.addProperty("protocol", PROTOCOL_VERSION);
    response.addProperty("tcpPort", tcpPort);
    return java.util.Optional.of(response.toString());
  }

  /**
   * Parses and validates a discovery response received from the given source.
   *
   * @param responseJson raw response payload received over UDP
   * @param source address the response was received from
   * @return TCP endpoint (source address + advertised TCP port)
   * @throws IllegalArgumentException when the payload is invalid or mismatched
   */
  public static InetSocketAddress parseResponse(String responseJson, InetAddress source) {
    JsonObject response = parse(responseJson);
    if (response == null || !matches(response)) {
      throw new IllegalArgumentException(
          "Invalid discovery response: " + responseJson);
    }

    int tcpPort;
    try {
      tcpPort = response.get("tcpPort").getAsInt();
    } catch (RuntimeException e) {
      throw new IllegalArgumentException(
          "Invalid discovery response (tcpPort): " + responseJson, e);
    }
    if (tcpPort < 1 || tcpPort > 65535 || source == null) {
      throw new IllegalArgumentException(
          "Invalid discovery response: " + responseJson);
    }

    return new InetSocketAddress(source, tcpPort);
  }

  /**
   * Returns the UDP discovery port, overridable via the
   * {@code auction.discovery.port} system property.
   *
   * @return discovery UDP port
   */
  public static int configuredPort() {
    String raw = System.getProperty("auction.discovery.port");
    if (raw == null || raw.isBlank()) {
      return DEFAULT_DISCOVERY_PORT;
    }
    try {
      int port = Integer.parseInt(raw.trim());
      if (port < 1 || port > 65535) {
        return DEFAULT_DISCOVERY_PORT;
      }
      return port;
    } catch (NumberFormatException _) {
      return DEFAULT_DISCOVERY_PORT;
    }
  }

  private static JsonObject parse(String json) {
    if (json == null || json.isBlank()) {
      return null;
    }
    try {
      JsonObject parsed = JsonParser.parseString(json).getAsJsonObject();
      return (parsed == null) ? null : parsed;
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static boolean matches(JsonObject payload) {
    try {
      return APPLICATION_ID.equals(payload.get("app").getAsString())
          && payload.get("protocol").getAsInt() == PROTOCOL_VERSION;
    } catch (RuntimeException e) {
      return false;
    }
  }
}
