package com.auction.network;

import com.google.gson.JsonSyntaxException;

import java.io.*;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;

public class ClientHandler implements Runnable {
    private final Socket client;
    private final AuctionServer server;
    private final AuctionService service;
    private PrintWriter out;
    private Long authenticatedUserId;

    public ClientHandler(Socket client, AuctionServer server, AuctionService service) {
        this.client = client;
        this.server = server;
        this.service = service;
    }

    @Override
    public void run() {
        try (
                client;
                BufferedReader in = new BufferedReader(new InputStreamReader(
                        client.getInputStream(), StandardCharsets.UTF_8));
                PrintWriter writer = new PrintWriter(new OutputStreamWriter(
                        client.getOutputStream(), StandardCharsets.UTF_8), true);
        ) {
            this.out = writer;
            server.registerClient(this);

            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) continue;

                NetworkMessage request;
                try {
                    request = MessageCodec.fromJsonLine(line, NetworkMessage.class);
                } catch (JsonSyntaxException e) {
                    send(NetworkMessage.error("Invalid JSON format!"));
                    continue;
                }

                if (request == null || request.getType() == null) {
                    send(NetworkMessage.error("Missing message type!"));
                    continue;
                }

                if (request.getType() == NetworkMessage.Type.QUIT) break;

                handleRequest(request);
            }
        } catch (SocketException e) {
            System.out.println("[NETWORK]: Client disconnected abruptly.");
        } catch (IOException e) {
            System.err.println("[NETWORK]: I/O error with client: " + e.getMessage());
        } finally {
            server.unregisterClient(this);
        }
    }

    private void handleRequest(NetworkMessage req) {
        try {
            switch (req.getType()) {
                case LOGIN_REQUEST -> {
                    Long userId = service.authenticate(req.getUsername(), req.getPassword());
                    if (userId != null) {
                        this.authenticatedUserId = userId;
                        send(NetworkMessage.loginSuccess(userId, req.getUsername()));
                    } else {
                        send(NetworkMessage.error("Invalid username or password!"));
                    }
                }

                case PLACE_BID -> {
                    Long bidderId = (authenticatedUserId != null) ? authenticatedUserId : req.getBidderId();
                    if (bidderId == null || req.getAuctionId() == null || req.getAmount() == null) {
                        send(NetworkMessage.bidRejected(req.getAuctionId(), "Missing auctionID, bidderID, or amount"));
                        return;
                    }
                    service.placeBid(req.getAuctionId(), bidderId, req.getAmount());
                }

                default -> send(NetworkMessage.error("Unsupported message type: " + req.getType()));
            }
        } catch (Exception e) {
            send(NetworkMessage.bidRejected(req.getAuctionId(), e.getMessage()));
        }
    }

    public void send(NetworkMessage msg) {
        if (out != null) {
            synchronized (out) {
                out.println(MessageCodec.toJsonLine(msg));
            }
        }
    }
}