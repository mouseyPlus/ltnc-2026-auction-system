package com.auction.service;
import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.enums.AuctionStatus;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.InvalidBidException;
import com.auction.model.Auction;
import com.auction.model.Bid;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Comparator;
import java.util.concurrent.locks.ReentrantLock;

public class AuctionServiceImplement implements AuctionService {
    private final ReentrantLock bidLock = new ReentrantLock();

    private final AuctionDAO auctionDAO;

    private final BidDAO bidDAO;

    public AuctionServiceImplement(
            AuctionDAO auctionDAO,
            BidDAO bidDAO) {

        this.auctionDAO = auctionDAO;
        this.bidDAO = bidDAO;
    }
    public AuctionServiceImplement() {
        this(null,null);
    }
    public void startAuction(Auction auction) {
        if (Instant.now().isBefore(auction.getStartTimeUtc())) {
            throw new IllegalStateException(
                    "Auction cannot start yet"
            );
        }
        if (auction.getStatus() != AuctionStatus.OPEN) {
            throw new IllegalStateException("Auction should be OPEN first");
        }
        auction.setStatus(AuctionStatus.RUNNING);
    }
    public void finishAuction(Auction auction) {
        if (auction.getStatus() != AuctionStatus.RUNNING) {
            throw new IllegalStateException("Auction isn't RUNNING");
        }
        auction.setStatus(AuctionStatus.FINISHED);
    }
    public Bid determineWinner(Auction auction) {
        return auction.getBids().stream().max(Comparator.comparing(Bid::getAmount)).orElse(null);
    }
    public void cancelAuction(Auction auction) {
        if (auction.getStatus() == AuctionStatus.FINISHED) {
            throw new IllegalStateException("Cannot cancel completed auction");
        }
        auction.setStatus(AuctionStatus.CANCELED);
    }
    public Long getCurrentPrice(Auction auction) {
        if (auction.getBids().isEmpty()) {
            return auction.getStartingPrice();
        }
        return auction.getBids().get(auction.getBids().size() - 1).getAmount();
    }
    @Override
    public Bid getHighestBid(
            Auction auction) {
        if (auction.getBids().isEmpty()) {
            return null;
        }
        return auction.getBids().get(auction.getBids().size() - 1);
    }
    public long calculateMinimumIncrement(Auction auction) {
        long currentPrice = getCurrentPrice(auction);
        long increment = (currentPrice + 99) / 100;
        return Math.max(1L, increment);
    }
    private boolean isValidBid(Bid bid, Auction auction ) {
        long currentPrice = getCurrentPrice(auction);
        long minimumBid = Math.addExact(currentPrice,calculateMinimumIncrement(auction));
        return (bid.getAmount() >= minimumBid);
    }
    private void validateStatus(Auction auction)
            throws AuctionClosedException {
        AuctionStatus status =
                auction.getStatus();
        if (status != AuctionStatus.RUNNING) {

            throw new AuctionClosedException(
                    "Auction is not running"
            );
        }
    }
    private void validateAuctionTime(
            Auction auction)
            throws AuctionClosedException {
        Instant now =
                Instant.now();
        if (now.isBefore(
                auction.getStartTimeUtc()
        )) {
            throw new AuctionClosedException(
                    "Auction has not started"
            );
        }
        if (!now.isBefore(
                auction.getEndTimeUtc()
        )) {
            throw new AuctionClosedException(
                    "Auction has expired"
            );
        }
    }
    private void validateBidAuction(
            Auction auction,
            Bid bid)
            throws InvalidBidException {
        if (!bid.getAuctionId()
                .equals(
                        auction.getId()
                )) {
            throw new InvalidBidException(
                    "Bid does not belong to this auction"
            );
        }
    }
    private void validateSellerBid(
            Auction auction,
            Bid bid)
            throws InvalidBidException {
        if (bid.getBidderId()
                .equals(auction.getSellerId())) {
            throw new InvalidBidException(
                    "Seller cannot bid on own auction"
            );
        }
    }
    private void validateBidIncrement(
            Auction auction,
            Bid bid)
            throws InvalidBidException {
        if (!isValidBid(bid, auction)) {
            throw new InvalidBidException(
                    "Bid amount must satisfy minimum increment rule"
            );
        }
    }
    public void validateBid(
            Auction auction,
            Bid bid)
            throws InvalidBidException,
            AuctionClosedException {
        validateStatus(auction);

        validateAuctionTime(auction);

        validateBidAuction(auction, bid);

        validateSellerBid(auction, bid);

        validateBidIncrement(auction, bid);
        Bid winner = determineWinner(auction);
    }
    public boolean placeBid(Auction auction, Bid bid)
            throws InvalidBidException,
            AuctionClosedException {
        bidLock.lock();
        try {
            validateBid(auction, bid);
            return true;
        } finally {
            bidLock.unlock();
        }
    }
    public void recordPersistedBid(
            Auction auction,
            Bid bid) {
        auction.addBid(bid);
    }
    public void publishBidAccepted(
            Auction auction,
            Bid bid) {
        auction.notifyObservers(bid);
    }
    @Override
    public Auction createAuction(
            Auction auction) {

        if (auction == null) {
            throw new IllegalArgumentException(
                    "Auction must not be null"
            );
        }
        try {
            auctionDAO.createAuction(
                    auction
            );
            return auction;
        } catch (SQLException e) {
            throw new RuntimeException(
                    "Failed to create auction",
                    e
            );
        }
    }
    @Override
    public Auction findAuction(
            Long auctionId) {
        try {
            Auction auction =
                    auctionDAO
                            .findById(
                                    auctionId
                            )
                            .orElse(null);
            if (auction == null) {
                return null;
            }
            auction.loadBidHistory(
                    bidDAO.findByAuctionId(
                            auctionId
                    )
            );
            return auction;

        } catch (SQLException e) {

            throw new RuntimeException(
                    "Failed to load auction",
                    e
            );
        }
    }


}
