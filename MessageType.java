package com.auction.network;

public enum MessageType {
    // Client -> Server [CONTRACT 3.3]
    AUTHENTICATE,
    CREATE_AUCTION,
    GET_AUCTION,
    JOIN_AUCTION,
    LEAVE_AUCTION,
    PLACE_BID,
    DISCONNECT,

    // Server -> Client [CONTRACT 3.4]
    AUTH_RESULT,
    AUCTION_CREATED,
    AUCTION_STATE,
    JOIN_RESULT,
    LEAVE_RESULT,
    BID_RESULT,
    BID_UPDATE,
    AUCTION_STARTED,
    AUCTION_CLOSED,
    ERROR
}