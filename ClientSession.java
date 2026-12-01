package com.auction.network;

import java.io.ObjectStreamClass;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class ClientSession {
    private final String sessionId;
    private volatile boolean authenticated = false;
    private volatile Long userId;
    private volatile String role;
    private volatile String displayName;
    private final Set<Long> subscribedAuctionIds = ConcurrentHashMap.newKeySet();

    public ClientSession(String sessionId) {
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId must be non-null.");
    }

    public synchronized void authenticate(long userId, String role, String displayName) {
        this.userId = userId;
        this.role = role;
        this.displayName = displayName;
        this.authenticated = true;
    }

    public String getSessionId() { return sessionId; }

    public boolean isAuthenticated() { return authenticated; }
    public Long getUserId() { return userId; }
    public String getRole() { return role; }
    public String getDisplayName() { return displayName; }

    public boolean addSubscription(long auctionId) {
        return subscribedAuctionIds.add(auctionId);
    }

    public boolean removeSubscription(long auctionId) {
        return subscribedAuctionIds.remove(auctionId);
    }

    public Set<Long> getSubscribedAuctionIds() {
        return Collections.unmodifiableSet(subscribedAuctionIds);
    }

    public void clearSubscriptions() {
        subscribedAuctionIds.clear();
    }
}