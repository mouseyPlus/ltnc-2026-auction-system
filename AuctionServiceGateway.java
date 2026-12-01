package com.auction.network;

import com.google.gson.JsonObject;

public interface AuctionServiceGateway {
    AuthResult authenticate(String username, String password) throws ServiceException;

    AuctionSnapshot createAuction(
            long sellerId,
            long itemId,
            long startingPrice,
            String startTimeUtc,
            String endTimeUtc)
        throws ServiceException;

    AuctionSnapshot getAuction(long auctionId) throws ServiceException;

    BidResult placeBid(long auctionId, long bidderId, long amount) throws ServiceException;

    void addEventListener(AuctionEventListener listener);

    void removeEventListener(AuctionEventListener listener);

    interface AuctionEventListener {
        void onBidUpdate(BidUpdateEvent event);
        void onAuctionStarted(AuctionStartedEvent event);
        void onAuctionClosed(AuctionClosedEvent event);
    }

    final class ServiceException extends Exception {
        private final String errorCode;

        public ServiceException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public String getErrorCode() { return errorCode; }
    }

    final class AuthResult {
        private final boolean authenticated;
        private final Long userId;
        private final String role;
        private final String displayName;
        private final String reasonCode;
        private final String message;

        private AuthResult(
                boolean authenticated,
                Long userId,
                String role,
                String displayName,
                String reasonCode,
                String message) {
            this.authenticated = authenticated;
            this.userId = userId;
            this.role = role;
            this.displayName = displayName;
            this.reasonCode = reasonCode;
            this.message = message;
        }

        public static AuthResult success(long userId, String role, String displayName) {
            return new AuthResult(
                    true,
                    userId,
                    role,
                    displayName,
                    null,
                    "Authenticated");
        }

        public static AuthResult failure(String reasonCode, String message) {
            return new AuthResult(
                    false,
                    null,
                    null,
                    null,
                    reasonCode,
                    message);
        }

        public boolean isAuthenticated() { return authenticated; }
        public Long getUserId() { return userId; }
        public String getRole() { return role; }
        public String getDisplayName() { return displayName; }

        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("authenticated", authenticated);
            obj.addProperty("userId", userId);
            obj.addProperty("role", role);
            obj.addProperty("displayName", displayName);
            obj.addProperty("reasonCode", reasonCode);
            obj.addProperty("message", message);
            return obj;
        }
    }

    final class AuctionSnapshot {
        // gồm các field DTO như trong [CONTRACT 2.2]
        private final long auctionId;

        private final long itemId;
        private final String itemName;

        private final long sellerId;
        private final long startingPrice;

        private final long currentHighestBid;
        private final Long highestBidderId;
        private final String highestBidderName;

        private final long minimumIncrement;
        private final String status;

        private final String startTimeUtc;
        private final String endTimeUtc;

        public AuctionSnapshot(
                long auctionId,
                long itemId,
                String itemName,
                long sellerId,
                long startingPrice,
                long currentHighestBid,
                Long highestBidderId,
                String highestBidderName,
                long minimumIncrement,
                String status,
                String startTimeUtc,
                String endTimeUtc) {
            this.auctionId = auctionId;
            this.itemId = itemId;
            this.itemName = itemName;
            this.sellerId = sellerId;
            this.startingPrice = startingPrice;
            this.currentHighestBid = currentHighestBid;
            this.highestBidderId = highestBidderId;
            this.highestBidderName = highestBidderName;
            this.minimumIncrement = minimumIncrement;
            this.status = status;
            this.startTimeUtc = startTimeUtc;
            this.endTimeUtc = endTimeUtc;
        }

        public long getAuctionId() { return auctionId; }

        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("auctionId", auctionId);
            obj.addProperty("itemId", itemId);
            obj.addProperty("itemName", itemName);
            obj.addProperty("sellerId", sellerId);
            obj.addProperty("startingPrice", startingPrice);
            obj.addProperty("currentHighestBid", currentHighestBid);
            obj.addProperty("highestBidderId", highestBidderId);
            obj.addProperty("highestBidderName", highestBidderName);
            obj.addProperty("minimumIncrement", minimumIncrement);
            obj.addProperty("status", status);
            obj.addProperty("startTimeUtc", startTimeUtc);
            obj.addProperty("endTimeUtc", endTimeUtc);
            return obj;
        }
    }

    final class BidResult {
        private final boolean accepted;
        private final long auctionId;
        private final Long bidId;
        private final long currentHighestBid;
        private final Long highestBidderId;
        private final String highestBidderName;
        private final String reasonCode;
        private final String message;

        public BidResult(
                boolean accepted,
                long auctionId,
                Long bidId,
                long currentHighestBid,
                Long highestBidderId,
                String highestBidderName,
                String reasonCode,
                String message) {
            this.accepted = accepted;
            this.auctionId = auctionId;
            this.bidId = bidId;
            this.currentHighestBid = currentHighestBid;
            this.highestBidderId = highestBidderId;
            this.highestBidderName = highestBidderName;
            this.reasonCode = reasonCode;
            this.message = message;
        }

        public static BidResult accepted(
                long auctionId,
                long bidId,
                long amount,
                long bidderId,
                String bidderName) {
            return new BidResult(
                    true,
                    auctionId,
                    bidId,
                    amount,
                    bidderId,
                    bidderName,
                    null,
                    "Bid accepted.");
        }

        public static BidResult rejected(
                long auctionId,
                long currentHighestBid,
                Long highestBidderId,
                String highestBidderName,
                String reasonCode,
                String message) {
            return new BidResult(
                    false,
                    auctionId,
                    null,
                    currentHighestBid,
                    highestBidderId,
                    highestBidderName,
                    reasonCode,
                    message);
        }

        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("accepted", accepted);
            obj.addProperty("auctionId", auctionId);
            obj.addProperty("bidId", bidId);
            obj.addProperty("currentHighestBid", currentHighestBid);
            obj.addProperty("highestBidderId", highestBidderId);
            obj.addProperty("highestBidderName", highestBidderName);
            obj.addProperty("reasonCode", reasonCode);
            obj.addProperty("message", message);
            return obj;
        }
    }

    final class BidUpdateEvent {
        private final long auctionId;
        private final long bidId;
        private final long bidderId;
        private final String bidderName;
        private final long amount;
        private final String timestampUtc;

        public BidUpdateEvent(
                long auctionId,
                long bidId,
                long bidderId,
                String bidderName,
                long amount,
                String timestampUtc) {
            this.auctionId = auctionId;
            this.bidId = bidId;
            this.bidderId = bidderId;
            this.bidderName = bidderName;
            this.amount = amount;
            this.timestampUtc = timestampUtc;
        }

        public long getAuctionId() { return auctionId; }

        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("auctionId", auctionId);
            obj.addProperty("bidId", bidId);
            obj.addProperty("bidderId", bidderId);
            obj.addProperty("bidderName", bidderName);
            obj.addProperty("amount", amount);
            obj.addProperty("timestampUtc", timestampUtc);
            return obj;
        }
    }

    final class AuctionStartedEvent {
        private final long auctionId;
        private final String startedAtUtc;

        public AuctionStartedEvent(
                long auctionId,
                String startedAtUtc) {
            this.auctionId = auctionId;
            this.startedAtUtc = startedAtUtc;
        }

        public long getAuctionId() { return auctionId; }

        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("auctionId", auctionId);
            obj.addProperty("startedAtUtc", startedAtUtc);
            return obj;
        }
    }

    final class AuctionClosedEvent {
        private final long auctionId;
        private final Long winnerId;
        private final String winnerName;
        private final long finalPrice;
        private final String closedAtUtc;

        public AuctionClosedEvent(
                long auctionId,
                Long winnerId,
                String winnerName,
                long finalPrice,
                String closedAtUtc) {
            this.auctionId = auctionId;
            this.winnerId = winnerId;
            this.winnerName = winnerName;
            this.finalPrice = finalPrice;
            this.closedAtUtc = closedAtUtc;
        }

        public long getAuctionId() { return auctionId; }

        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("auctionId", auctionId);
            obj.addProperty("winnerId", winnerId);
            obj.addProperty("winnerName", winnerName);
            obj.addProperty("finalPrice", finalPrice);
            obj.addProperty("closedAtUtc", closedAtUtc);
            return obj;
        }
    }
}