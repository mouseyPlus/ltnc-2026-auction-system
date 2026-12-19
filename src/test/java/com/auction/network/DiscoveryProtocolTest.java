package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;

/** Unit tests cho giao thức UDP discovery (request, response, validation). */
class DiscoveryProtocolTest {

  @Test
  void requestContainsApplicationIdAndProtocolVersion() {
    String request = DiscoveryProtocol.encodeRequest();

    assertTrue(request.contains(DiscoveryProtocol.APPLICATION_ID));
    assertTrue(request.contains("\"protocol\":"
        + DiscoveryProtocol.PROTOCOL_VERSION));
  }

  @Test
  void validRequestYieldsResponseWithTcpPort()
      throws UnknownHostException {
    String response = DiscoveryProtocol.responseFor(
        DiscoveryProtocol.encodeRequest(), 8080).orElseThrow();

    assertTrue(response.contains(DiscoveryProtocol.APPLICATION_ID));
    assertTrue(response.contains("\"protocol\":"
        + DiscoveryProtocol.PROTOCOL_VERSION));
    assertTrue(response.contains("\"tcpPort\":8080"));

    InetSocketAddress endpoint = DiscoveryProtocol.parseResponse(
        response, InetAddress.getByName("192.168.1.10"));

    assertEquals("192.168.1.10", endpoint.getAddress().getHostAddress());
    assertEquals(8080, endpoint.getPort());
  }

  @Test
  void requestWithInvalidApplicationIdGetsNoResponse() {
    String request = DiscoveryProtocol.encodeRequest()
        .replace(DiscoveryProtocol.APPLICATION_ID, "other-application");

    assertTrue(DiscoveryProtocol.responseFor(request, 8080).isEmpty());
  }

  @Test
  void requestWithInvalidProtocolVersionGetsNoResponse() {
    String request = DiscoveryProtocol.encodeRequest()
        .replace("\"protocol\":" + DiscoveryProtocol.PROTOCOL_VERSION,
            "\"protocol\":999");

    assertTrue(DiscoveryProtocol.responseFor(request, 8080).isEmpty());
  }

  @Test
  void malformedRequestGetsNoResponse() {
    assertTrue(DiscoveryProtocol.responseFor("not-json", 8080).isEmpty());
    assertTrue(DiscoveryProtocol.responseFor("", 8080).isEmpty());
    assertTrue(DiscoveryProtocol.responseFor(null, 8080).isEmpty());
  }

  @Test
  void invalidTcpPortIsRejected() {
    assertTrue(DiscoveryProtocol.responseFor(
        DiscoveryProtocol.encodeRequest(), 0).isEmpty());
    assertTrue(DiscoveryProtocol.responseFor(
        DiscoveryProtocol.encodeRequest(), 70_000).isEmpty());
  }

  @Test
  void responseWithWrongApplicationIdIsRejected() throws UnknownHostException {
    String response = DiscoveryProtocol.responseFor(
        DiscoveryProtocol.encodeRequest(), 8080).orElseThrow()
        .replace(DiscoveryProtocol.APPLICATION_ID, "other-application");

    assertThrows(IllegalArgumentException.class,
        () -> DiscoveryProtocol.parseResponse(
            response, InetAddress.getByName("127.0.0.1")));
  }

  @Test
  void responseWithWrongProtocolVersionIsRejected() throws UnknownHostException {
    String response = DiscoveryProtocol.responseFor(
        DiscoveryProtocol.encodeRequest(), 8080).orElseThrow()
        .replace("\"protocol\":" + DiscoveryProtocol.PROTOCOL_VERSION,
            "\"protocol\":999");

    assertThrows(IllegalArgumentException.class,
        () -> DiscoveryProtocol.parseResponse(
            response, InetAddress.getByName("127.0.0.1")));
  }

  @Test
  void responseWithMissingOrInvalidTcpPortIsRejected() throws UnknownHostException {
    String noPort = "{\"app\":\"" + DiscoveryProtocol.APPLICATION_ID
        + "\",\"protocol\":" + DiscoveryProtocol.PROTOCOL_VERSION + "}";

    assertThrows(IllegalArgumentException.class,
        () -> DiscoveryProtocol.parseResponse(
            noPort, InetAddress.getByName("127.0.0.1")));
    assertThrows(IllegalArgumentException.class,
        () -> DiscoveryProtocol.parseResponse(
            "garbage", InetAddress.getByName("127.0.0.1")));
  }
}
