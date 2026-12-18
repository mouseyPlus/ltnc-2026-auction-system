package com.auction.ui.service;

import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import java.io.IOException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javafx.application.Platform;

/** Manages the shared socket connection and realtime event listeners. */
public final class SocketClientManager {
  private static volatile AuctionClient client;
  private static final CopyOnWriteArrayList<Consumer<AuctionMessage>> LISTENERS =
      new CopyOnWriteArrayList<>();

  private SocketClientManager() {}

  /** Establishes a connection to the auction server. */
  public static synchronized void connect(String host, int port) throws IOException {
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
