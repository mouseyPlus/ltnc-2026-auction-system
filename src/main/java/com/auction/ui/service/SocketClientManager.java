
package com.auction.ui.service;

import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Manages the shared socket connection for the user interface. */
public final class SocketClientManager {

  private static AuctionClient client;

  /**
   * Listeners registered by UI services that need to receive server messages.
   */
  private static final CopyOnWriteArrayList<Consumer<AuctionMessage>> messageListeners =
      new CopyOnWriteArrayList<>();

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

    // Keep the existing connection if it is still active.
    if (client != null && client.isConnected()) {
      return;
    }

    disconnect();

    AuctionClient newClient = new AuctionClient();

    try {
<<<<<<< HEAD
      newClient.connect(host, port);
=======
      newClient.connect(host, port, null);

      // Register all listeners that were added before connecting.
      for (Consumer<AuctionMessage> listener : messageListeners) {
        newClient.addMessageListener(listener);
      }

>>>>>>> origin/fix/media-authorization-tests
      client = newClient;

    } catch (IOException | RuntimeException e) {
      newClient.close();
      throw e;
    }
  }

  /**
   * Registers a listener for messages received from the server.
   *
   * @param listener callback that handles an incoming message
   */
  public static synchronized void addMessageListener(
      Consumer<AuctionMessage> listener) {

    Objects.requireNonNull(listener, "listener must be non-null.");

    messageListeners.addIfAbsent(listener);

    // If the socket is already connected, register immediately.
    if (client != null && client.isConnected()) {
      client.addMessageListener(listener);
    }
  }

  /**
   * Removes a previously registered message listener.
   *
   * @param listener callback to remove
   */
  public static synchronized void removeMessageListener(
      Consumer<AuctionMessage> listener) {

    if (listener == null) {
      return;
    }

    messageListeners.remove(listener);

    if (client != null && client.isConnected()) {
      client.removeMessageListener(listener);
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