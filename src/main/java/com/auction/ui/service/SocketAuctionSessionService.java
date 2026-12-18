package com.auction.ui.service;

import com.auction.ui.model.AuctionSession;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/**
 * Provides auction session data from the socket server.
 */
public class SocketAuctionSessionService implements AuctionSessionService {

  @Override
  public List<AuctionSession> listSessions() throws IOException {
    try {
      return SocketAuctionService.listAuctionSessions();
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IOException("Loading auction sessions was interrupted.", exception);
    } catch (ExecutionException | TimeoutException exception) {
      throw new IOException("Unable to load auction sessions from server.", exception);
    }
  }
}