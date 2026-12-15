package com.auction.ui.service;

import com.auction.network.AuctionClient;
import java.io.IOException;

/** Manages the shared socket connection for the user interface. */
public final class SocketClientManager {

  private static AuctionClient client;

  private SocketClientManager() {
  }

  /**
   * Connects the client to the auction server.
   *
   * @param host the server address
   * @param port the server port
   * @throws IOException if the connection fails
   */
  public static synchronized void connect(String host, int port)
      throws IOException {
    // nếu đang kết nối rồi thì giữ nguyên, chưa kết nối (hoặc đã đứt) thì mới mở mới.
    if (client != null && client.isConnected()) {
      return;
    }
    disconnect();

    AuctionClient newClient = new AuctionClient();

    try {
      newClient.connect(host, port, null);
      client = newClient;
    } catch (IOException e) {
      newClient.close();
      throw e;
    }
  }

  /**
   * Returns the shared auction client.
   *
   * @return the auction client
   */
  public static synchronized AuctionClient getClient() {
    if (client == null || !client.isConnected()) {
      throw new IllegalStateException("Client is not connected.");
    }

    return client;
  }

  /** Closes the current socket connection. */
  public static synchronized void disconnect() {
    if (client != null) {
      client.close();
      client = null;
    }
  }
}