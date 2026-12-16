package com.auction.ui.service;

import com.auction.ui.model.AuctionSession;
import java.io.IOException;
import java.util.List;

/**
 * Provides auction session data for the seller interface.
 */
public interface AuctionSessionService {

  /**
   * Returns the available auction session data.
   *
   * @return auction sessions
   * @throws IOException if session data cannot be retrieved
   */
  List<AuctionSession> listSessions() throws IOException;
}
