package com.auction.network;

import com.auction.observer.AuctionObserver;
import com.auction.service.AuctionService;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AuctionServer implements AuctionObserver {
    private final int port;
    private final AuctionService auctionService;
    private final AuctionScheduler scheduler;
    private final List<ClientHandler> clients = new CopyOnWriteArrayList<>();
    private final ExecutorService clientPool = Executors.newCachedThreadPool();

    private ServerSocket serverSocket;
    private volatile boolean running = false;

    public AuctionServer(int port, AuctionService auctionService) {
        this.port = port;
        this.auctionService = auctionService;
        this.scheduler = new AuctionScheduler(auctionService);
        // Đăng ký Server làm Observer của AuctionService
        this.auctionService.addObserver(this);
    }

    public void start() throws IOException {
        serverSocket = new ServerSocket(port);
        running = true;
        scheduler.start(1); // Quét phiên hết hạn mỗi 1 giây
        System.out.println("[SERVER]: NDJSON Auction Server listening on port " + getLocalPort());

        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                ClientHandler handler = new ClientHandler(clientSocket, this, auctionService);
                clientPool.submit(handler);
            } catch (SocketException e) {
                if (running) {
                    System.err.println("[SERVER]: Socket error: " + e.getMessage());
                }
            }
        }
    }

    public int getLocalPort() { return (serverSocket != null) ? serverSocket.getLocalPort() : port; }
    public void registerClient(ClientHandler handler) { clients.add(handler); }
    public void unregisterClient(ClientHandler handler) { clients.remove(handler); }

    public void broadcast(NetworkMessage msg) {
        for (ClientHandler client : clients) {
            client.send(msg);
        }
    }

    // --- Callback từ AuctionObserver ---
    @Override
    public void onNewBid(Long auctionId, Long bidderId, String bidderName, Long amount, Instant timestamp) {
        broadcast(NetworkMessage.newBidEvent(auctionId, bidderId, bidderName, amount, timestamp));
    }

    @Override
    public void onAuctionClosed(Long auctionId, Long winnerId, Long finalPrice) {
        broadcast(NetworkMessage.auctionClosedEvent(auctionId, winnerId, finalPrice));
    }

    public void stop() {
        running = false;
        scheduler.stop();
        try {
            if (serverSocket != null && !serverSocket.isClosed()) {
                serverSocket.close();
            }
        } catch (IOException _) {}
        clientPool.shutdownNow();
    }
}