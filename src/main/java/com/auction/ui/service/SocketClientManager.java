package com.auction.ui.service;

import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import com.auction.network.MessageType;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javafx.application.Platform;

/**
 * Manages the application's shared socket connection and dispatches server messages
 * to UI services and realtime auction listeners.
 */
public final class SocketClientManager {

  private static volatile AuctionClient client;

  /**
   * General message listeners. These receive every message from the server and are
   * used by services such as SocketAuctionService.
   */
  private static final CopyOnWriteArrayList<Consumer<AuctionMessage>> messageListeners =
      new CopyOnWriteArrayList<>();

  /**
   * Legacy auction-event listeners. These receive only lifecycle and bid events
   * and are invoked on the JavaFX Application Thread.
   */
  private static final CopyOnWriteArrayList<Consumer<AuctionMessage>> LISTENERS =
      new CopyOnWriteArrayList<>();

  private SocketClientManager() {
    // Utility class.
  }

  /**
   * Establishes the shared TCP connection.
   *
   * <p>If a connection is already active, it is reused. Registered listeners are
   * retained when reconnecting.</p>
   *
   * @param host server host name or IP address
   * @param port server TCP port
   * @throws IOException if the connection cannot be established
   */
  public static synchronized void connect(String host, int port) throws IOException {
    Objects.requireNonNull(host, "host must be non-null.");

    if (client != null && client.isConnected()) {
      return;
    }

    closeCurrentClient();

    AuctionClient nextClient = new AuctionClient();
    try {
      nextClient.connect(host, port, message -> dispatch(nextClient, message));
      client = nextClient;
    } catch (IOException | RuntimeException e) {
      nextClient.close();
      client = null;
      throw e;
    }
  }

  /**
   * Registers a listener for auction lifecycle and bid events.
   *
   * @param listener callback for AUCTION_STARTED, BID_UPDATE, and AUCTION_CLOSED
   */
  public static void addListener(Consumer<AuctionMessage> listener) {
    Objects.requireNonNull(listener, "listener must be non-null.");
    LISTENERS.addIfAbsent(listener);
  }

  /**
   * Removes a previously registered auction-event listener.
   *
   * @param listener callback to remove
   */
  public static void removeListener(Consumer<AuctionMessage> listener) {
    if (listener != null) {
      LISTENERS.remove(listener);
    }
  }

  /**
   * Registers a listener for all messages received from the server.
   *
   * <p>The listener is kept by the manager, so it remains registered across
   * disconnect/reconnect cycles.</p>
   *
   * @param listener callback that handles an incoming message
   */
  public static void addMessageListener(Consumer<AuctionMessage> listener) {
    Objects.requireNonNull(listener, "listener must be non-null.");
    messageListeners.addIfAbsent(listener);
  }

  /**
   * Removes a previously registered general message listener.
   *
   * @param listener callback to remove
   */
  public static void removeMessageListener(Consumer<AuctionMessage> listener) {
    if (listener != null) {
      messageListeners.remove(listener);
    }
  }

  /**
   * Dispatches an incoming message from the currently active client.
   *
   * <p>General listeners run on the socket reader thread. The legacy auction
   * listeners are scheduled on the JavaFX Application Thread.</p>
   */
  private static void dispatch(AuctionClient source, AuctionMessage message) {
    if (source == null || message == null || client != source) {
      return;
    }

    for (Consumer<AuctionMessage> listener : messageListeners) {
      try {
        listener.accept(message);
      } catch (RuntimeException e) {
        // One UI listener must not prevent other listeners from receiving the event.
        e.printStackTrace();
      }
    }

    MessageType type = message.getType();
    if (type == MessageType.AUCTION_STARTED
        || type == MessageType.BID_UPDATE
        || type == MessageType.AUCTION_CLOSED) {
      Runnable notifyAuctionListeners = () -> {
        if (client != source) {
          return;
        }
        for (Consumer<AuctionMessage> listener : LISTENERS) {
          try {
            listener.accept(message);
          } catch (RuntimeException e) {
            // Keep dispatching to the remaining listeners.
            e.printStackTrace();
          }
        }
      };

      if (Platform.isFxApplicationThread()) {
        notifyAuctionListeners.run();
      } else {
        Platform.runLater(notifyAuctionListeners);
      }
    }
  }

  /**
   * Returns the currently connected shared client.
   *
   * @return active auction client
   * @throws IllegalStateException if no active connection exists
   */
  public static synchronized AuctionClient getClient() {
    if (client == null || !client.isConnected()) {
      throw new IllegalStateException("Client is not connected.");
    }
    return client;
  }

  /**
   * Closes the shared connection. Registered message listeners are retained so
   * the manager can reconnect without requiring every service to register again.
   */
  public static synchronized void disconnect() {
    closeCurrentClient();
    LISTENERS.clear();
  }

  /** Closes and clears only the current client; does not modify listener lists. */
  private static void closeCurrentClient() {
    AuctionClient current = client;
    client = null;
    if (current != null) {
      current.close();
    }
  }
}