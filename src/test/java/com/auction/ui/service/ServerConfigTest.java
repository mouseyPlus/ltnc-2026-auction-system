package com.auction.ui.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Kiểm thử cấu hình host/port mặc định và khả năng ghi đè qua system properties. */
class ServerConfigTest {

  private static final String HOST_PROPERTY = "auction.server.host";
  private static final String PORT_PROPERTY = "auction.server.port";

  private String savedHost;
  private String savedPort;
  private boolean savedHostSet;
  private boolean savedPortSet;

  @AfterEach
  void restoreProperties() {
    if (savedHostSet) {
      System.setProperty(HOST_PROPERTY, savedHost);
    } else {
      System.clearProperty(HOST_PROPERTY);
    }
    if (savedPortSet) {
      System.setProperty(PORT_PROPERTY, savedPort);
    } else {
      System.clearProperty(PORT_PROPERTY);
    }
  }

  @Test
  void defaultsAreBackwardCompatibleLoopbackOn8080() {
    clearProperties();

    assertEquals("127.0.0.1", ServerConfig.host());
    assertEquals(8080, ServerConfig.port());
    assertEquals("127.0.0.1", ServerConfig.DEFAULT_HOST);
    assertEquals(8080, ServerConfig.DEFAULT_PORT);
  }

  @Test
  void customHostAndPortAreUsedWhenProvided() {
    clearProperties();
    System.setProperty(HOST_PROPERTY, "192.168.1.10");
    System.setProperty(PORT_PROPERTY, "9090");

    assertEquals("192.168.1.10", ServerConfig.host());
    assertEquals(9090, ServerConfig.port());
  }

  @Test
  void invalidPortFallsBackToDefault() {
    clearProperties();
    System.setProperty(PORT_PROPERTY, "not-a-number");
    assertEquals(8080, ServerConfig.port());

    System.setProperty(PORT_PROPERTY, "70000");
    assertEquals(8080, ServerConfig.port());

    System.setProperty(PORT_PROPERTY, "0");
    assertEquals(8080, ServerConfig.port());
  }

  @Test
  void blankHostFallsBackToDefault() {
    clearProperties();
    System.setProperty(HOST_PROPERTY, "   ");
    assertEquals("127.0.0.1", ServerConfig.host());
  }

  private void clearProperties() {
    savedHost = System.getProperty(HOST_PROPERTY);
    savedPort = System.getProperty(PORT_PROPERTY);
    savedHostSet = savedHost != null;
    savedPortSet = savedPort != null;
    System.clearProperty(HOST_PROPERTY);
    System.clearProperty(PORT_PROPERTY);
  }
}
