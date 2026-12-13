package com.auction.model;
import com.auction.pattern.BidObserver;
import com.auction.enums.AuctionStatus;

import java.util.Collections;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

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
    private List<BidObserver> bidObservers;
    public Auction(Long id, Long itemId,Long sellerId, Long startingPrice, Instant startTimeUtc, Instant endTimeUtc, AuctionStatus status) {
        if (startingPrice == null
                || startingPrice < 0) {

            throw new IllegalArgumentException(
                    "Starting price cannot be negative"
            );
        }
        if (itemId == null || itemId <= 0) {
            throw new IllegalArgumentException(
                    "Item id must be positive"
            );
        }

        if (sellerId == null || sellerId <= 0) {
            throw new IllegalArgumentException(
                    "Seller id must be positive"
            );
        }

        Objects.requireNonNull(
                startTimeUtc,
                "startTimeUtc"
        );

        Objects.requireNonNull(
                endTimeUtc,
                "endTimeUtc"
        );

        Objects.requireNonNull(
                status,
                "status"
        );
        this.id = id;
        this.itemId = itemId;
        this.sellerId = sellerId;
        this.startingPrice = startingPrice;
        this.bids = new ArrayList<>();
        this.bidObservers = new ArrayList<>();
        this.status = status;
        this.startTimeUtc = startTimeUtc;
        this.endTimeUtc = endTimeUtc;
    }
    public Auction(Long itemId, Long sellerId, Long startingPrice, Instant startTimeUtc, Instant endTimeUtc, AuctionStatus status) {
      this(null, itemId, sellerId,startingPrice,startTimeUtc,endTimeUtc,status);
    }
    public void addObserver(BidObserver observer) {
        bidObservers.add(observer);
    }
    public void removeObserver(BidObserver observer) {
        bidObservers.remove(observer);
    }
    public void notifyObservers(Bid bid) {
        for (BidObserver observer : bidObservers) {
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
    public void loadBidHistory(
            List<Bid> bidHistory) {
        bids.clear();
        bids.addAll(
                bidHistory
        );
    }
    public Long getId() {
        return id;
    }
  public void assignGeneratedId(Long id) {

    if (this.id != null) {
      throw new IllegalStateException(
              "Auction ID already assigned");
    }

    this.id = id;
  }
    public void addBid(
            Bid bid) {

        bids.add(bid);
    }

}
