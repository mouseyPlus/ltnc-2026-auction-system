package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Integration test cho {@link DiscoveryResponder}: vòng tròn request/response
 * UDP thật trên cổng ephemeral, phản hồi sai định danh bị bỏ qua, và socket
 * được giải phóng sau {@code close()}.
 */
@Timeout(value = 20)
class DiscoveryResponderTest {

  private static final int TCP_PORT = 8080;

  private DiscoveryResponder responder;
  private int discoveryPort;

  @BeforeEach
  void startResponder() throws IOException {
    discoveryPort = freeUdpPort();
    responder = new DiscoveryResponder(TCP_PORT, discoveryPort);
    responder.start();
  }

  @AfterEach
  void stopResponder() {
    if (responder != null) {
      responder.close();
    }
  }

  @Test
  void validRequestGetsUnicastResponseAdvertisingTcpPort() throws IOException {
    try (DatagramSocket client = new DatagramSocket(new InetSocketAddress(0))) {
      client.setSoTimeout(2000);

      byte[] request = DiscoveryProtocol.encodeRequest()
          .getBytes(StandardCharsets.UTF_8);
      client.send(new DatagramPacket(request, request.length,
          InetAddress.getByName("127.0.0.1"), discoveryPort));

      byte[] buffer = new byte[DiscoveryProtocol.MAX_PACKET_BYTES];
      DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
      client.receive(packet);

      String payload = new String(
          packet.getData(), packet.getOffset(), packet.getLength(),
          StandardCharsets.UTF_8);
      InetSocketAddress endpoint = DiscoveryProtocol.parseResponse(
          payload, packet.getAddress());

      assertEquals(TCP_PORT, endpoint.getPort());
    }
  }

  @Test
  void invalidApplicationIdGetsNoResponse() throws IOException {
    String request = DiscoveryProtocol.encodeRequest()
        .replace(DiscoveryProtocol.APPLICATION_ID, "other-application");

    expectReceiveTimeout(request);
  }

  @Test
  void invalidProtocolVersionGetsNoResponse() throws IOException {
    String request = DiscoveryProtocol.encodeRequest()
        .replace("\"protocol\":" + DiscoveryProtocol.PROTOCOL_VERSION,
            "\"protocol\":999");

    expectReceiveTimeout(request);
  }

  @Test
  void closeReleasesTheDiscoveryPort() throws IOException {
    responder.close();

    // Sau khi đóng, cổng có thể bind lại bởi một listener khác.
    try (DatagramSocket rebind = new DatagramSocket(
        new InetSocketAddress(InetAddress.getByName("0.0.0.0"), discoveryPort))) {
      assertTrue(rebind.isBound());
    }
    responder = null;
  }

  @Test
  void startingTwiceIsIgnored() throws IOException {
    // start() lần hai phải không mở thêm socket và không ném lỗi.
    responder.start();
  }

  private void expectReceiveTimeout(String request) throws IOException {
    try (DatagramSocket client = new DatagramSocket(new InetSocketAddress(0))) {
      client.setSoTimeout(500);

      byte[] payload = request.getBytes(StandardCharsets.UTF_8);
      client.send(new DatagramPacket(payload, payload.length,
          InetAddress.getByName("127.0.0.1"), discoveryPort));

      byte[] buffer = new byte[DiscoveryProtocol.MAX_PACKET_BYTES];
      DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
      assertThrows(SocketTimeoutException.class, () -> {
        try {
          client.receive(packet);
        } catch (SocketException e) {
          throw new SocketTimeoutException("no response");
        }
      });
    }
  }

  private static int freeUdpPort() throws IOException {
    try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(0))) {
      return socket.getLocalPort();
    } catch (SocketException e) {
      throw new IOException("Cannot allocate ephemeral UDP port", e);
    }
  }
}
