package com.auction.network;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Trình lắng nghe UDP discovery chạy alongside máy chủ TCP auction.
 *
 * <p>Liên kết tới {@code 0.0.0.0:<discoveryPort>} để các máy khác trên LAN
 * có thể broadcast tới. Chỉ trả lời các request hợp lệ (đúng định danh ứng
 * dụng và phiên bản giao thức) bằng unicast tới địa chỉ và cổng nguồn của
 * request. Cổng TCP được quảng bá là cổng của {@link AuctionServer}.</p>
 *
 * <p>Vòng đời: {@link #start()} mở socket và khởi chạy một daemon thread;
 * {@link #close()} dừng vòng lặp và giải phóng socket, không rò rỉ tài nguyên.</p>
 */
public final class DiscoveryResponder implements AutoCloseable {

  private final int tcpPort;
  private final int discoveryPort;
  private volatile boolean running;
  private DatagramSocket socket;
  private Thread listenerThread;

  /**
   * Creates a responder advertising the given TCP port on the default
   * discovery UDP port.
   *
   * @param tcpPort TCP port of the local auction server
   */
  public DiscoveryResponder(int tcpPort) {
    this(tcpPort, DiscoveryProtocol.configuredPort());
  }

  /**
   * Creates a responder advertising the given TCP port on a specific UDP port.
   *
   * @param tcpPort TCP port of the local auction server
   * @param discoveryPort UDP port to listen for discovery requests on
   */
  public DiscoveryResponder(int tcpPort, int discoveryPort) {
    this.tcpPort = tcpPort;
    this.discoveryPort = discoveryPort;
  }

  /**
   * Starts the UDP listener. Safe to call once; further calls are ignored.
   *
   * @throws IOException when the discovery port cannot be bound
   */
  public synchronized void start() throws IOException {
    if (running) {
      return;
    }

    socket = new DatagramSocket(
        new InetSocketAddress(InetAddress.getByName("0.0.0.0"), discoveryPort));
    socket.setBroadcast(true);
    running = true;

    listenerThread = new Thread(this::listenLoop, "udp-discovery-responder");
    listenerThread.setDaemon(true);
    listenerThread.start();
  }

  /**
   * Stops the listener and releases the socket. Safe to call multiple times.
   */
  @Override
  public synchronized void close() {
    running = false;
    if (socket != null) {
      socket.close();
      socket = null;
    }
  }

  private void listenLoop() {
    byte[] buffer = new byte[DiscoveryProtocol.MAX_PACKET_BYTES];

    while (running) {
      DatagramPacket request = new DatagramPacket(buffer, buffer.length);
      try {
        socket.receive(request);
      } catch (SocketException e) {
        // Socket đã bị đóng bởi close(): thoát vòng lặp bình thường.
        return;
      } catch (IOException e) {
        if (running) {
          System.err.println("UDP discovery receive failed: " + e.getMessage());
        }
        continue;
      }

      respond(request);
    }
  }

  private void respond(DatagramPacket request) {
    String requestText = new String(
        request.getData(),
        request.getOffset(),
        request.getLength(),
        StandardCharsets.UTF_8);

    Optional<String> response =
        DiscoveryProtocol.responseFor(requestText, tcpPort);
    if (response.isEmpty()) {
      return;
    }

    byte[] payload = response.get().getBytes(StandardCharsets.UTF_8);
    try {
      socket.send(new DatagramPacket(
          payload, payload.length, request.getSocketAddress()));
    } catch (IOException | RuntimeException e) {
      System.err.println("UDP discovery respond failed: " + e.getMessage());
    }
  }
}
