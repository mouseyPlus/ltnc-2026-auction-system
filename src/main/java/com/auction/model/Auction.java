package com.auction.model;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.InvalidBidException;
import com.auction.pattern.Observer;
import com.auction.enums.AuctionStatus;

import java.util.Collections;
import java.util.concurrent.locks.ReentrantLock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
/*
 * AUCTIONS
 * -----------------------------
 * id              -> auction_id
 * item            -> item_id
 * sellerId        -> seller_id
 * startingPrice   -> starting_price_vnd
 * startTimeUtc    -> start_time_utc
 * endTimeUtc      -> end_time_utc
 * status          -> status
 */
public class Auction {
    private Long id;
    private Long itemId;
    private Long startingPrice;
    private Long sellerId;
    private Instant startTimeUtc;
    private Instant endTimeUtc;
    private List<Bid> bids;
    private AuctionStatus status;
    private List<Observer> observers;
    public Auction(Long id, Long itemId,Long sellerId, Long startingPrice, Instant startTimeUtc, Instant endTimeUtc, AuctionStatus status) {
        if (startingPrice <= 0) {
            throw new IllegalArgumentException("Must be higher than 0" );
        }
        this.id = id;
        this.itemId = itemId;
        this.sellerId = sellerId;
        this.startingPrice = startingPrice;
        this.bids = new ArrayList<>();
        this.observers = new ArrayList<>();
        this.status = status;
        this.startTimeUtc = startTimeUtc;
        this.endTimeUtc = endTimeUtc;
    }

    public void addObserver(Observer observer) {
        observers.add(observer);
    }
    public void removeObserver(Observer observer) {
        observers.remove(observer);
    }
    public void notifyObservers(Bid bid) {
        for (Observer observer : observers) {
            observer.update(bid);
        }
    }

    public AuctionStatus getStatus() {
        return status;
    }

    public void setStatus(AuctionStatus status) {
        this.status = status;
    }

    public Instant getStartTimeUtc() {
        return startTimeUtc;
    }

    public void setStartTimeUtc(Instant startTimeUtc) {
        this.startTimeUtc = startTimeUtc;
    }

    public Instant getEndTimeUtc() {
        return endTimeUtc;
    }

    public void setEndTimeUtc(Instant endTimeUtc) {
        this.endTimeUtc = endTimeUtc;
    }

    public Long getItemId() {
        return itemId;
    }

    public void setItemId(Long itemId) {
        this.itemId = itemId;
    }

    public Long getStartingPrice() {
        return startingPrice;
    }

    public void setStartingPrice(Long startingPrice) {
        this.startingPrice = startingPrice;
    }

    public Long getSellerId() {
        return sellerId;
    }

    public void setSellerId(Long sellerId) {
        this.sellerId = sellerId;
    }

    public List<Bid> getBids() {
        return Collections.unmodifiableList(bids);
    }
    public Long getId() {
        return id;
    }
}
