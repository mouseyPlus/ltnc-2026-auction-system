package com.auction.ui.service;

import com.auction.network.DiscoveryProtocol;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Khám phá máy chủ auction trên cùng LAN bằng UDP broadcast.
 *
 * <p>Client gửi request discovery tới địa chỉ broadcast của các giao diện
 * mạng khả dụng (không gồm loopback) và cổng UDP discovery mặc định. Phản
 * hồi hợp lệ đầu tiên (đúng định danh ứng dụng và phiên bản giao thức) xác
 * định địa chỉ máy chủ: IP lấy từ địa chỉ nguồn của gói phản hồi, cổng TCP
 * lấy từ nội dung phản hồi.</p>
 *
 * <p>Không bao giờ ném lỗi ra ngoài: khi discovery thất bại hoặc hết thời
 * gian chờ, {@link #discover(int)} trả về {@link Optional#empty()} để caller
 * dùng cấu hình dự phòng.</p>
 */
public final class LanServerDiscovery {

  /** Thời gian chờ mặc định cho một vòng discovery (ms). */
  public static final int DEFAULT_TIMEOUT_MS = 1500;

  private LanServerDiscovery() {}

  /**
   * Attempts LAN discovery with the default timeout.
   *
   * @return TCP endpoint (server address + TCP port), or empty on failure
   */
  public static Optional<InetSocketAddress> discover() {
    return discover(DEFAULT_TIMEOUT_MS);
  }

  /**
   * Attempts LAN discovery with a custom timeout.
   *
   * @param timeoutMs total time budget in milliseconds
   * @return TCP endpoint (server address + TCP port), or empty on failure
   */
  public static Optional<InetSocketAddress> discover(int timeoutMs) {
    List<InetAddress> targets = new ArrayList<>();
    targets.add(wildcardBroadcast());
    targets.addAll(broadcastAddresses());
    return discover(timeoutMs, targets);
  }

  /**
   * Attempts discovery towards an explicit list of target addresses.
   * Package-private seam for deterministic tests (loopback, etc.).
   *
   * @param timeoutMs total time budget in milliseconds
   * @param targets addresses to send the discovery request to
   * @return TCP endpoint (server address + TCP port), or empty on failure
   */
  static Optional<InetSocketAddress> discover(int timeoutMs, List<InetAddress> targets) {
    try (DatagramSocket socket = new DatagramSocket(null)) {
      socket.setReuseAddress(true);
      socket.setBroadcast(true);
      socket.bind(new InetSocketAddress(0));
      socket.setSoTimeout(timeoutMs);

      byte[] request = DiscoveryProtocol.encodeRequest()
          .getBytes(StandardCharsets.UTF_8);
      int discoveryPort = DiscoveryProtocol.configuredPort();
      for (InetAddress target : targets) {
        try {
          socket.send(new DatagramPacket(
              request, request.length, target, discoveryPort));
        } catch (IOException | RuntimeException sendFailure) {
          // Một giao diện gửi thất bại không ảnh hưởng các địa chỉ còn lại.
          System.err.println("Discovery send to " + target + " failed: "
              + sendFailure.getMessage());
        }
      }

      return awaitValidResponse(socket, timeoutMs);
    } catch (IOException | RuntimeException e) {
      System.err.println("LAN discovery failed: " + e.getMessage());
      return Optional.empty();
    }
  }

  private static Optional<InetSocketAddress> awaitValidResponse(
      DatagramSocket socket, long timeoutMs) throws IOException {
    byte[] buffer = new byte[DiscoveryProtocol.MAX_PACKET_BYTES];
    long deadline = System.currentTimeMillis() + timeoutMs;

    while (true) {
      long remaining = deadline - System.currentTimeMillis();
      if (remaining <= 0) {
        return Optional.empty();
      }
      socket.setSoTimeout((int) remaining);

      DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
      try {
        socket.receive(packet);
      } catch (SocketTimeoutException _) {
        return Optional.empty();
      }

      InetAddress source = packet.getAddress();
      String payload = new String(
          packet.getData(), packet.getOffset(), packet.getLength(),
          StandardCharsets.UTF_8);
      try {
        InetSocketAddress endpoint =
            DiscoveryProtocol.parseResponse(payload, source);
        System.out.println("Discovered auction server at "
            + endpoint.getAddress().getHostAddress() + ":" + endpoint.getPort());
        return Optional.of(endpoint);
      } catch (RuntimeException invalidResponse) {
        // Phản hồi sai định danh/phiên bản: bỏ qua và tiếp tục lắng nghe.
        System.err.println("Ignored invalid discovery response from "
            + source + ": " + invalidResponse.getMessage());
      }
    }
  }

  private static InetAddress wildcardBroadcast() {
    try {
      return InetAddress.getByName("255.255.255.255");
    } catch (IOException e) {
      throw new IllegalStateException("Cannot resolve broadcast address", e);
    }
  }

  private static List<InetAddress> broadcastAddresses() {
    Set<InetAddress> addresses = new LinkedHashSet<>();
    try {
      for (NetworkInterface nif : Collections.list(
          NetworkInterface.getNetworkInterfaces())) {
        if (!nif.isUp() || nif.isLoopback()) {
          continue;
        }
        for (InterfaceAddress address : nif.getInterfaceAddresses()) {
          InetAddress broadcast = address.getBroadcast();
          if (broadcast != null) {
            addresses.add(broadcast);
          }
        }
      }
    } catch (IOException | RuntimeException e) {
      System.err.println("Enumerating broadcast interfaces failed: "
          + e.getMessage());
    }
    return List.copyOf(addresses);
  }
}
