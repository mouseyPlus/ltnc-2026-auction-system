
package com.auction.ui.service;

import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import java.io.IOException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javafx.application.Platform;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Manages the shared socket connection and realtime event listeners. */
public final class SocketClientManager {
  private static volatile AuctionClient client;
  private static final CopyOnWriteArrayList<Consumer<AuctionMessage>> LISTENERS =
      new CopyOnWriteArrayList<>();

  private SocketClientManager() {}

  /** Establishes a connection to the auction server. */
  public static synchronized void connect(String host, int port) throws IOException {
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
    AuctionClient next = new AuctionClient();
    try {
      next.connect(host, port, message -> dispatch(next, message));
      client = next;
    } catch (IOException e) {
      next.close();
      newClient.connect(host, port, null);

      // Register all listeners that were added before connecting.
      for (Consumer<AuctionMessage> listener : messageListeners) {
        newClient.addMessageListener(listener);
      }

      client = newClient;

    } catch (IOException | RuntimeException e) {
      newClient.close();
      throw e;
    }
  }

  /** Registers a listener for incoming auction messages. */
  public static void addListener(Consumer<AuctionMessage> listener) {
    LISTENERS.addIfAbsent(listener);
  }

  /** Registers a listener for incoming auction messages. */
  public static void removeListener(Consumer<AuctionMessage> listener) {
    LISTENERS.remove(listener);
  }

  private static void dispatch(AuctionClient source, AuctionMessage message) {
    switch (message.getType()) {
      case AUCTION_STARTED, BID_UPDATE, AUCTION_CLOSED -> Platform.runLater(() -> {
        if (client == source) {
          for (Consumer<AuctionMessage> listener : LISTENERS) {
            listener.accept(message);
          }
        }
      });
      default -> {
      }
    }
  }

  /** Returns the currently connected auction client. */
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

  /** Closes the current connection to the auction server. */
  public static synchronized void disconnect() {
    if (client != null) {
      client.close();
      client = null;
    }
    LISTENERS.clear();
  }
}