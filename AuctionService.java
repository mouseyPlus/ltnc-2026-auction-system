package com.auction.service;

import com.auction.model.Auction;
import com.auction.model.Bid;


public interface AuctionService {

  boolean placeBid(Auction auction, Bid bid);

  void startAuction(Auction auction);

  void finishAuction(Auction auction);

  void createAuction(Auction auction);

  Auction findAuction(Long auctionId);

  void recordPersistedBid(Auction auction, Bid bid);

  void publishBidAccepted(Auction auction, Bid bid);

  long calculateMinimumIncrement(Auction auction);

  Long getCurrentPrice(Auction auction);

  Bid getHighestBid(Auction auction);

  @FunctionalInterface
  interface BidCommitListener {
    void onBidCommitted(Auction auction, Bid bid, long committedPrice);
  }

  default boolean registerBidCommitListener(BidCommitListener listener) {
    return false;
  }
}