package com.auction.ui.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.auction.network.DiscoveryProtocol;
import com.auction.network.DiscoveryResponder;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Kiểm tra thứ tự ưu tiên endpoint của {@link ServerConfig}:
 * override JVM rõ ràng → UDP discovery → cấu hình/mặc định (fallback).
 */
@Timeout(value = 30)
class ServerConfigEndpointTest {

  private static final String PREVIOUS_HOST =
      System.getProperty("auction.server.host");
  private static final String PREVIOUS_PORT =
      System.getProperty("auction.server.port");
  private static final String PREVIOUS_DISCOVERY =
      System.getProperty("auction.server.discovery");
  private static final String PREVIOUS_DISCOVERY_PORT =
      System.getProperty("auction.discovery.port");

  private static int discoveryPort;
  private static DiscoveryResponder responder;

  @BeforeAll
  static void startResponder() throws IOException {
    discoveryPort = freeUdpPort();
    responder = new DiscoveryResponder(9099, discoveryPort);
    responder.start();
  }

  @AfterAll
  static void stopResponderAndRestoreProperties() {
    if (responder != null) {
      responder.close();
    }
    restore("auction.server.host", PREVIOUS_HOST);
    restore("auction.server.port", PREVIOUS_PORT);
    restore("auction.server.discovery", PREVIOUS_DISCOVERY);
    restore("auction.discovery.port", PREVIOUS_DISCOVERY_PORT);
    ServerConfig.resetCachedEndpoint();
  }

  @AfterEach
  void resetCachedEndpoint() {
    ServerConfig.resetCachedEndpoint();
  }

  @Test
  void explicitHostOverrideBypassesDiscovery() {
    System.setProperty("auction.server.host", "192.168.50.7");
    System.setProperty("auction.server.port", "9090");
    System.setProperty("auction.server.discovery", "true");
    // Cổng discovery trỏ tới responder thật: nếu override bị bỏ qua,
    // discovery sẽ thắng và endpoint khác giá trị mong đợi.
    System.setProperty("auction.discovery.port", String.valueOf(discoveryPort));

    ServerConfig.Endpoint endpoint = ServerConfig.endpoint();

    assertEquals("192.168.50.7", endpoint.host(),
        "Explicit JVM host property must override discovery");
    assertEquals(9090, endpoint.port());
  }

  @Test
  void defaultLoopbackHostIsNotTreatedAsExplicitOverride() {
    System.setProperty("auction.server.host", ServerConfig.DEFAULT_HOST);
    System.setProperty("auction.server.port", String.valueOf(freeTcpPort()));
    System.setProperty("auction.server.discovery", "true");
    System.setProperty("auction.discovery.port", String.valueOf(discoveryPort));

    ServerConfig.Endpoint endpoint = ServerConfig.endpoint();

    // Giá trị mặc định do POM tiêm vào không chặn discovery.
    assertEquals(9099, endpoint.port(),
        "Discovered TCP port must win over the injected default");
  }

  @Test
  void discoveryFailureFallsBackToConfiguredHostAndPort() {
    System.clearProperty("auction.server.host");
    System.setProperty("auction.server.port", "8080");
    System.setProperty("auction.server.discovery", "true");
    // Cổng discovery trỏ tới port không có listener → hết thời gian chờ.
    System.setProperty("auction.discovery.port", String.valueOf(freeUdpPort()));

    ServerConfig.Endpoint endpoint = ServerConfig.endpoint();

    assertEquals(ServerConfig.DEFAULT_HOST, endpoint.host());
    assertEquals(8080, endpoint.port());
  }

  @Test
  void discoveryKillSwitchSkipsDiscovery() {
    System.setProperty("auction.server.host", ServerConfig.DEFAULT_HOST);
    System.setProperty("auction.server.port", "8080");
    System.setProperty("auction.server.discovery", "false");
    // Cổng discovery có responder thật nhưng discovery bị tắt.
    System.setProperty("auction.discovery.port", String.valueOf(discoveryPort));

    ServerConfig.Endpoint endpoint = ServerConfig.endpoint();

    assertEquals(ServerConfig.DEFAULT_HOST, endpoint.host());
    assertEquals(8080, endpoint.port());
  }

  private static void restore(String key, String previousValue) {
    if (previousValue == null) {
      System.clearProperty(key);
    } else {
      System.setProperty(key, previousValue);
    }
  }

  private static int freeTcpPort() {
    return freeUdpPort();
  }

  private static int freeUdpPort() {
    try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(0))) {
      return socket.getLocalPort();
    } catch (SocketException e) {
      throw new IllegalStateException("Cannot allocate ephemeral port", e);
    }
  }
}
