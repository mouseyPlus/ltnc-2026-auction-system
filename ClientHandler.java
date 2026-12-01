package com.auction.network;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public class ClientHandler implements Runnable, AutoCloseable {
    private final Socket socket;
    private final AuctionServer server;
    private final AuctionServiceGateway gateway;
    private final MessageCodec codec;
    private final ConnectionWriter writer;
    private final ClientSession session;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile boolean running = true;

    public ClientHandler(
            Socket socket,
            AuctionServer server,
            AuctionServiceGateway gateway,
            MessageCodec codec) throws IOException {
        this.socket = Objects.requireNonNull(socket, "socket must be non-null");
        this.server = Objects.requireNonNull(server, "server must be non-null");
        this.gateway = Objects.requireNonNull(gateway, "gateway must be non-null");
        this.codec = Objects.requireNonNull(codec, "codec must be non-null");
        this.writer = new ConnectionWriter(socket.getOutputStream(), codec);
        this.session = new ClientSession(UUID.randomUUID().toString());
    }

    public ClientSession getSession() { return session; }

    @Override
    public void run() {
        try (InputStream in = new BufferedInputStream(socket.getInputStream())) {
            while (running && !closed.get()) {
                AuctionMessage message;

                try {
                    message = codec.readMessage(in);
                } catch (MessageCodec.MessageTooLargeException e) {
                    sendSafe(AuctionMessage.error(null, e.getErrorCode(), e.getMessage()));
                    break; // Quá 64 KiB -> đóng kết nối ngay theo [CONTRACT 3.1]
                } catch (MessageCodec.ProtocolException e) {
                    sendSafe(AuctionMessage.error(null, e.getErrorCode(), e.getMessage()));
                    continue;
                }

                if (message == null) break; // Client EOF sạch

                handleMessage(message);
            }
        } catch (IOException _) {
        } finally {
            close();
        }
    }

    private void handleMessage(AuctionMessage message) {
        String requestId = message.getRequestId();

        if (requestId == null || requestId.isBlank()) {
            sendSafe(AuctionMessage.error(
                    null,
                    AuctionMessage.ERR_INVALID_REQUEST,
                    "requestId is required."));
            return;
        }

        MessageType type = message.getType();
        JsonObject payload = message.getPayload();

        if (type == MessageType.DISCONNECT) {
            running = false;
            return;
        }

        try {
            if (type == MessageType.AUTHENTICATE) {
                handleAuthenticate(requestId, payload);
                return;
            }

            if (!session.isAuthenticated()) {
                sendSafe(AuctionMessage.error(
                        requestId,
                        AuctionMessage.ERR_UNAUTHENTICATED,
                        "Authentication required."));
                return;
            }

            switch (type) {
                case CREATE_AUCTION:
                    handleCreateAuction(requestId, payload);
                    break;
                case GET_AUCTION:
                    handleGetAuction(requestId, payload);
                    break;
                case JOIN_AUCTION:
                    handleJoinAuction(requestId, payload);
                    break;
                case LEAVE_AUCTION:
                    handleLeaveAuction(requestId, payload);
                    break;
                case PLACE_BID:
                    handlePlaceBid(requestId, payload);
                    break;
                default:
                    sendSafe(AuctionMessage.error(
                            requestId,
                            AuctionMessage.ERR_INVALID_REQUEST,
                            "Unsupported message type: " + type + "."));
                    break;
            }
        } catch (MessageCodec.ProtocolException e) {
            sendSafe(AuctionMessage.error(requestId, e.getErrorCode(), e.getMessage()));
        } catch (AuctionServiceGateway.ServiceException e) {
            sendSafe(AuctionMessage.error(requestId, e.getErrorCode(), e.getMessage()));
        } catch (Exception e) {
            sendSafe(AuctionMessage.error(
                    requestId,
                    AuctionMessage.ERR_INTERNAL_ERROR,
                    "Internal server error."));
        }
    }

    private void handleAuthenticate(String requestId, JsonObject payload)
            throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
        String username = requireNonBlankString(payload, "username");
        String password = requireNonBlankString(payload, "password");

        AuctionServiceGateway.AuthResult result = gateway.authenticate(username, password);

        if (result.isAuthenticated()) {
            session.authenticate(result.getUserId(), result.getRole(), result.getDisplayName());
        }

        sendSafe(AuctionMessage.response(MessageType.AUTH_RESULT, requestId, result.toJson()));
    }

    private void handleCreateAuction(String requestId, JsonObject payload)
            throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
        long itemId = requireLong(payload, "itemId");
        long startingPrice = requireLong(payload, "startingPrice");
        String startTimeUtc = requireNonBlankString(payload, "startTimeUtc");
        String endTimeUtc = requireNonBlankString(payload, "endTimeUtc");

        AuctionServiceGateway.AuctionSnapshot snapshot = gateway.createAuction(
                session.getUserId(),
                itemId,
                startingPrice,
                startTimeUtc,
                endTimeUtc);
        sendSafe(AuctionMessage.response(MessageType.AUCTION_CREATED, requestId, snapshot.toJson()));
    }

    private void handleGetAuction(String requestId, JsonObject payload)
            throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
        long auctionId = requireLong(payload, "auctionId");

        AuctionServiceGateway.AuctionSnapshot snapshot = gateway.getAuction(auctionId);
        sendSafe(AuctionMessage.response(MessageType.AUCTION_STATE, requestId, snapshot.toJson()));
    }

    private void handleJoinAuction(String requestId, JsonObject payload)
            throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
        long auctionId = requireLong(payload, "auctionId");

        AuctionServiceGateway.AuctionSnapshot snapshot = gateway.getAuction(auctionId);

        session.addSubscription(auctionId);
        server.subscribe(auctionId, this);

        JsonObject responsePayload = new JsonObject();
        responsePayload.addProperty("joined", true);
        responsePayload.addProperty("auctionId", auctionId);
        responsePayload.add("auction", snapshot.toJson());

        sendSafe(AuctionMessage.response(MessageType.JOIN_RESULT, requestId, responsePayload));
    }

    private void handleLeaveAuction(String requestId, JsonObject payload) throws MessageCodec.ProtocolException {
        long auctionId = requireLong(payload, "auctionId");

        session.removeSubscription(auctionId);
        server.unsubscribe(auctionId, this);

        JsonObject responsePayload = new JsonObject();
        responsePayload.addProperty("left", true);
        responsePayload.addProperty("auctionId", auctionId);

        sendSafe(AuctionMessage.response(MessageType.LEAVE_RESULT, requestId, responsePayload));
    }

    private void handlePlaceBid(String requestId, JsonObject payload)
            throws MessageCodec.ProtocolException, AuctionServiceGateway.ServiceException {
        long auctionId = requireLong(payload, "auctionId");
        long amount = requireLong(payload, "amount");

        AuctionServiceGateway.BidResult result = gateway.placeBid(auctionId, session.getUserId(), amount);
        sendSafe(AuctionMessage.response(MessageType.BID_RESULT, requestId, result.toJson()));
    }

    public boolean sendEvent(AuctionMessage event) { return sendSafe(event); }

    private boolean sendSafe(AuctionMessage message) {
        if (closed.get()) return false;
        try {
            writer.send(message);
            return true;
        } catch (IOException e) {
            close();
            return false;
        }
    }

    private long requireLong(JsonObject payload, String field) throws MessageCodec.ProtocolException {
        JsonElement el = payload.get(field);
        if (el == null || !el.isJsonPrimitive()) {
            throw new MessageCodec.ProtocolException(
                    AuctionMessage.ERR_INVALID_REQUEST, "Missing required integer field: " + field + ".");
        }

        JsonPrimitive prim = el.getAsJsonPrimitive();
        if (!prim.isNumber()) {
            throw new MessageCodec.ProtocolException(
                    AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must be an INTEGER.");
        }

        try {
            return prim.getAsBigDecimal().longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw new MessageCodec.ProtocolException(
                    AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must be an EXACT integer.");
        }
    }

    private String requireNonBlankString(JsonObject payload, String field) throws MessageCodec.ProtocolException {
        JsonElement el = payload.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new MessageCodec.ProtocolException(
                    AuctionMessage.ERR_INVALID_REQUEST, "Missing required String field: " + field + ".");
        }

        String value = el.getAsString();
        if (value.isBlank()) {
            throw new MessageCodec.ProtocolException(
                    AuctionMessage.ERR_INVALID_REQUEST, "Field " + field + " must NOT be blank.");
        }

        return value;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;

        for (Long auctionId : session.getSubscribedAuctionIds()) {
            server.unsubscribe(auctionId, this);
        }
        session.clearSubscriptions();
        server.unregisterHandler(this);

        try {
            writer.close();
        } catch (IOException _) {}

        try {
            socket.close();
        } catch (IOException _) {}
    }
}