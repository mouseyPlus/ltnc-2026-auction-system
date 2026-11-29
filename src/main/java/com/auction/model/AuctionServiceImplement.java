package com.auction.model;
import com.auction.enums.AuctionStatus;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.InvalidBidException;
import com.auction.pattern.AuctionService;
import com.auction.model.Auction;
import com.auction.model.Bid;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;

public class AuctionServiceImplement implements AuctionService {
    private ReentrantLock bidlock = new ReentrantLock();
    public void startAuction(Auction auction) {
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
    public void markAsPaid(Auction auction) {
        if (auction.getStatus() != AuctionStatus.FINISHED) {
            throw new IllegalStateException("Only FINISHED auctions can be paid");
        }
        auction.setStatus(AuctionStatus.PAID);
    }
    public void cancelAuction(Auction auction) {
        if (auction.getStatus() == AuctionStatus.PAID || auction.getStatus() == AuctionStatus.FINISHED) {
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
    private long calculateMinimumIncrement(Auction auction) {
        long increment = (long) Math.ceil(getCurrentPrice(auction) * 0.01);
        return Math.max(1L, increment);
    }
    private boolean isValidBid(Bid bid, Auction auction ) {
        long currentPrice = getCurrentPrice(auction);
        long minimumBid = currentPrice + calculateMinimumIncrement(auction);
        return (bid.getAmount() >= minimumBid);
    }
    @Override
    public boolean placeBid(Auction auction, Bid bid) throws InvalidBidException, AuctionClosedException {
        bidlock.lock();
        try {
            if (auction.getStatus() != AuctionStatus.OPEN
                    && auction.getStatus() != AuctionStatus.RUNNING) {
                throw new AuctionClosedException("Auction is not running");
            }
            if (bid.getBidderId().equals(auction.getSellerId())) {
                throw new InvalidBidException("Seller cannot bid on own auction");
            }
            if (!bid.getAuctionId().equals(auction.getId())) {
                throw new InvalidBidException("Bid does not belong to this auction");
            }
            if (Instant.now().isAfter(auction.getEndTimeUtc())) {
                throw new AuctionClosedException("Auction has expired");
            }
            if (!isValidBid(bid, auction)) {
                throw new InvalidBidException("Bid amount must be greater than current price");
            }
            auction.getBids().add(bid);
            auction.notifyObservers(bid);
            return true;
        }
        finally {
            bidlock.unlock();
        }
    }
}
