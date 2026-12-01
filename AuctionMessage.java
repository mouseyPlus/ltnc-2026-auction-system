package com.auction.network;

import com.google.gson.JsonObject;

public final class AuctionMessage {
    public static final int PROTOCOL_VERSION = 1;

    // Mã lỗi chuẩn theo [CONTRACT 3.6]
    public static final String ERR_INVALID_REQUEST = "INVALID_REQUEST";
    public static final String ERR_UNSUPPORTED_VERSION = "UNSUPPORTED_VERSION";
    public static final String ERR_UNAUTHENTICATED = "UNAUTHENTICATED";
    public static final String ERR_FORBIDDEN = "FORBIDDEN";
    public static final String ERR_NOT_FOUND = "NOT_FOUND";
    public static final String ERR_AUCTION_NOT_OPEN = "AUCTION_NOT_OPEN";
    public static final String ERR_AUCTION_NOT_RUNNING = "AUCTION_NOT_RUNNING";
    public static final String ERR_AUCTION_EXPIRED = "AUCTION_EXPIRED";
    public static final String ERR_INVALID_BID = "INVALID_BID";
    public static final String ERR_MINIMUM_INCREMENT_NOT_MET = "MINIMUM_INCREMENT_NOT_MET";
    public static final String ERR_SERVER_BUSY = " SERVER_BUSY";
    public static final String ERR_INTERNAL_ERROR = "INTERNAL_ERROR";

    // Khung Envelope thống nhất theo [CONTRACT 3.2]
    private final int version;
    private final MessageType type;
    private String requestId;
    private final JsonObject payload;

    public AuctionMessage(int version, MessageType type, String requestId, JsonObject payload) {
        this.version = version;
        this.type = type;
        this.requestId = requestId;
        this.payload = payload != null ? payload : new JsonObject();
    }

    // Getters
    public int getVersion() { return version; }
    public MessageType getType() { return type; }
    public String getRequestId() { return requestId; }
    public JsonObject getPayload() { return payload; }

    // Factory Method dùng chung
    public static AuctionMessage request(MessageType type, String requestId, JsonObject payload) {
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId is required for Client requests.");
        }
        return new AuctionMessage(PROTOCOL_VERSION, type, requestId, payload);
    }

    public static AuctionMessage response(MessageType type, String requestId, JsonObject payload) {
        return new AuctionMessage(PROTOCOL_VERSION, type, requestId, payload);
    }

    public static AuctionMessage event(MessageType type, JsonObject payload) {
        return new AuctionMessage(PROTOCOL_VERSION, type, null, payload);
    }

    public static AuctionMessage error(String requestId, String code, String message) {
        JsonObject payload = new JsonObject();
        payload.addProperty("code", code);
        payload.addProperty("message", message);
        return new AuctionMessage(PROTOCOL_VERSION, MessageType.ERROR, requestId, payload);
    }

    // Factory tạo request phía Client
    public static AuctionMessage authenticate(String requestId, String username, String password) {
        JsonObject payload = new JsonObject();
        payload.addProperty("username", username);
        payload.addProperty("password", password);
        return request(MessageType.AUTHENTICATE, requestId, payload);
    }

    public static AuctionMessage createAuction(
            String requestId,
            long itemId,
            long startingPrice,
            String startTimeUtc,
            String endTimeUtc) {

        JsonObject payload = new JsonObject();
        payload.addProperty("itemId", itemId);
        payload.addProperty("startingPrice", startingPrice);
        payload.addProperty("startTimeUtc", startTimeUtc);
        payload.addProperty("endTimeUtc", endTimeUtc);
        return request(MessageType.CREATE_AUCTION, requestId, payload);
    }

    public static AuctionMessage getAuction(String requestId, long auctionId) {
        JsonObject payload = new JsonObject();
        payload.addProperty("auctionId", auctionId);
        return request(MessageType.GET_AUCTION, requestId, payload);
    }

    public static AuctionMessage joinAuction(String requestId, long auctionId) {
        JsonObject payload = new JsonObject();
        payload.addProperty("auctionId", auctionId);
        return request(MessageType.JOIN_AUCTION, requestId, payload);
    }

    public static AuctionMessage leaveAuction(String requestId, long auctionId) {
        JsonObject payload = new JsonObject();
        payload.addProperty("auctionId", auctionId);
        return request(MessageType.LEAVE_AUCTION, requestId, payload);
    }

    public static AuctionMessage placeBid(String requestId, long auctionId, long amount) {
        JsonObject payload = new JsonObject();
        payload.addProperty("auctionId", auctionId);
        payload.addProperty("amount", amount);
        return request(MessageType.PLACE_BID, requestId, payload);
    }

    public static AuctionMessage disconnect(String requestId) {
        return request(MessageType.DISCONNECT, requestId, new JsonObject());
    }
}