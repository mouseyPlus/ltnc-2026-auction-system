package com.auction.service;
import com.auction.model.Auction;
import com.auction.model.Bid;
public interface AuctionService {

    boolean placeBid(
            Auction auction,
            Bid bid);

    void startAuction(
            Auction auction);

    void finishAuction(
            Auction auction);
}
