package com.auction.model;

import com.auction.pattern.BidObserver;

public class BidNotification implements BidObserver {
    private String observerName;
    public BidNotification(String observerName) {
        this.observerName = observerName;
    }
    @Override
    public void update(Bid bid) {
        System.out.println(observerName + " New bid found: " + bid.getAmount());
    }
}
