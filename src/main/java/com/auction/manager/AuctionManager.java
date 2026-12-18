package com.auction.manager;

import com.auction.model.Auction;
import java.util.ArrayList;
import java.util.List;

/** Maintains the in-memory collection of auctions. */
public class AuctionManager {
  private static AuctionManager instance;
  private List<Auction> auctions;

  private AuctionManager() {
    auctions = new ArrayList<>();
  }

  /** Returns the shared manager instance. */
  public static AuctionManager getInstance() {
    if (instance == null) {
      instance = new AuctionManager();
    }
    return instance;
  }

  /**
   * Adds an auction to the in-memory collection.
   *
   * @param auction auction to add
   */
  public void addAuction(Auction auction) {
    auctions.add(auction);
  }
}