package com.auction.pattern;

import com.auction.model.Bid;

public interface BidObserver {
    void update(Bid bid);
}
