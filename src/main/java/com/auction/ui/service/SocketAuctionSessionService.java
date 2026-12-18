package com.auction.ui.service;

import com.auction.ui.model.AuctionSession;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/** Loads auction sessions from the auction server through the shared socket connection. */
public class SocketAuctionSessionService implements AuctionSessionService {

  /**
   * Returns the auction sessions provided by the server.
   *
   * @return auction sessions returned by the server
   * @throws IOException if communication fails or the client is not connected
   */
  @Override
  public List<AuctionSession> listSessions() throws IOException {
    try {
      return SocketAuctionService.listAuctionSessions();
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while loading auction sessions.", exception);
    } catch (ExecutionException | TimeoutException exception) {
      throw new IOException("Unable to load auction sessions.", exception);
    } catch (IllegalStateException exception) {
      throw new IOException("Client is not connected.", exception);
    }
  }
}
