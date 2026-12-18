package com.auction.ui.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.network.DiscoveryProtocol;
import com.auction.network.DiscoveryResponder;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Integration test cho {@link LanServerDiscovery}: nhận phản hồi hợp lệ qua
 * UDP thật, bỏ qua phản hồi sai định danh, và trả về empty khi hết thời gian
 * chờ. Dùng loopback làm target để test chạy ổn định không phụ thuộc LAN.
 */
@Timeout(value = 30)
class LanServerDiscoveryTest {

  private static final int TCP_PORT = 8080;
  private static final String PREVIOUS_DISCOVERY_PORT =
      System.getProperty("auction.discovery.port");

  private static int discoveryPort;
  private static DiscoveryResponder responder;

  @BeforeAll
  static void startResponder() throws IOException {
    discoveryPort = freeUdpPort();
    System.setProperty("auction.discovery.port", String.valueOf(discoveryPort));
    responder = new DiscoveryResponder(TCP_PORT, discoveryPort);
    responder.start();
  }

  @AfterAll
  static void stopResponder() {
    if (responder != null) {
      responder.close();
    }
    if (PREVIOUS_DISCOVERY_PORT == null) {
      System.clearProperty("auction.discovery.port");
    } else {
      System.setProperty("auction.discovery.port", PREVIOUS_DISCOVERY_PORT);
    }
  }

  @AfterEach
  void resetDiscoveryPortProperty() {
    // Các test tự quản lý property này khi cần mô phỏng server sai/fail.
    System.setProperty("auction.discovery.port", String.valueOf(discoveryPort));
  }

  @Test
  void validResponseIsAcceptedAndContainsServerTcpPort() throws Exception {
    Optional<InetSocketAddress> discovered = LanServerDiscovery.discover(
        3000, List.of(InetAddress.getByName("127.0.0.1")));

    assertTrue(discovered.isPresent(), "Discovery should find the local responder");
    assertEquals(TCP_PORT, discovered.get().getPort());
  }

  @Test
  void invalidApplicationIdResponseIsIgnoredAndTimeoutReturnsEmpty()
      throws Exception {
    int fakePort = fakeResponderPort(
        DiscoveryProtocol.encodeRequest().replace(
            DiscoveryProtocol.APPLICATION_ID, "other-application"));
    System.setProperty("auction.discovery.port", String.valueOf(fakePort));

    long start = System.currentTimeMillis();
    Optional<InetSocketAddress> discovered = LanServerDiscovery.discover(
        700, List.of(InetAddress.getByName("127.0.0.1")));

    assertTrue(discovered.isEmpty(),
        "A response with a wrong application id must not be trusted");
    assertTrue(System.currentTimeMillis() - start >= 600,
        "Discovery should wait for a valid response until the timeout");
  }

  @Test
  void noResponseWithinTimeoutReturnsEmpty() throws Exception {
    int deadPort = freeUdpPort();
    System.setProperty("auction.discovery.port", String.valueOf(deadPort));

    long start = System.currentTimeMillis();
    Optional<InetSocketAddress> discovered = LanServerDiscovery.discover(
        500, List.of(InetAddress.getByName("127.0.0.1")));

    assertTrue(discovered.isEmpty(), "Discovery without a server must not fail");
    assertTrue(System.currentTimeMillis() - start >= 400,
        "Discovery should respect its timeout budget");
  }

  /** Mở một UDP socket trả lời mọi request bằng payload sai định danh. */
  private static int fakeResponderPort(String responsePayload) throws IOException {
    DatagramSocket fake = new DatagramSocket(new InetSocketAddress(0));
    int port = fake.getLocalPort();
    Thread fakeResponder = new Thread(() -> {
      byte[] buffer = new byte[DiscoveryProtocol.MAX_PACKET_BYTES];
      byte[] response = responsePayload.getBytes(StandardCharsets.UTF_8);
      while (!fake.isClosed()) {
        try {
          DatagramPacket request = new DatagramPacket(buffer, buffer.length);
          fake.receive(request);
          fake.send(new DatagramPacket(
              response, response.length, request.getSocketAddress()));
        } catch (IOException | RuntimeException e) {
          return;
        }
      }
    }, "fake-discovery-responder");
    fakeResponder.setDaemon(true);
    fakeResponder.start();
    return port;
  }

  private static int freeUdpPort() throws IOException {
    try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(0))) {
      return socket.getLocalPort();
    } catch (SocketException e) {
      throw new IOException("Cannot allocate ephemeral UDP port", e);
    }
  }
}
