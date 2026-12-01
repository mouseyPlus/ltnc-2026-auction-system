package com.auction.network;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class AuctionServer implements AuctionServiceGateway.AuctionEventListener, AutoCloseable {
    private final int port;
    private final AuctionServiceGateway gateway;
    private final MessageCodec codec;
    private final Set<ClientHandler> activeHandlers = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, Set<ClientHandler>> subscriptions = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile ServerSocket serverSocket;
    private ExecutorService clientExecutor;
    private Thread acceptThread;

    public AuctionServer(int port, AuctionServiceGateway gateway) {
        this.port = port;
        this.gateway = gateway;
        this.codec = new MessageCodec();
    }

    public void start() throws IOException {
        if (running.get()) return;

        serverSocket = new ServerSocket(port);
        running.set(true);

        clientExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "auction-client-handler");
            t.setDaemon(true);
            return t;
        });

        gateway.addEventListener(this);

        acceptThread = new Thread(this::acceptLoop, "auction-server-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }


    public int getLocalPort() {
        ServerSocket ss = this.serverSocket;
        return (ss != null) ? ss.getLocalPort() : -1;
    }

    public boolean isRunning() { return running.get(); }

    private void acceptLoop() {
        while (running.get()) {
            try {
                Socket clientSocket = serverSocket.accept();
                ClientHandler handler = new ClientHandler(clientSocket, this, gateway, codec);
                activeHandlers.add(handler);
                clientExecutor.submit(handler);
            } catch (SocketException e) {
                if (!running.get()) break;  // Đóng bình thường khi gọi stop()
            } catch (IOException _) {
                if (!running.get()) break;
            }
        }
    }

    public void subscribe(long auctionId, ClientHandler handler) {
        subscriptions.computeIfAbsent(auctionId, id -> ConcurrentHashMap.newKeySet()).add(handler);
    }

    public void unsubscribe(long auctionId, ClientHandler handler) {
        subscriptions.computeIfPresent(auctionId, (id, set) -> {
            set.remove(handler);
            return (set.isEmpty()) ? null : set;
        });
    }

    public void unregisterHandler(ClientHandler handler) {
        activeHandlers.remove(handler);
    }

    @Override
    public void onBidUpdate(AuctionServiceGateway.BidUpdateEvent event) {
        broadcast(
                event.getAuctionId(),
                AuctionMessage.event(MessageType.BID_UPDATE, event.toJson()));
    }

    @Override
    public void onAuctionStarted(AuctionServiceGateway.AuctionStartedEvent event) {
        broadcast(
                event.getAuctionId(),
                AuctionMessage.event(MessageType.AUCTION_STARTED, event.toJson()));
    }

    @Override
    public void onAuctionClosed(AuctionServiceGateway.AuctionClosedEvent event) {
        broadcast(
                event.getAuctionId(),
                AuctionMessage.event(MessageType.AUCTION_CLOSED, event.toJson()));
    }

    private void broadcast(long auctionId, AuctionMessage event) {
        Set<ClientHandler> subscribers = subscriptions.get(auctionId);
        if (subscribers == null || subscribers.isEmpty()) return;

        for (ClientHandler handler : subscribers) {
            if (!handler.sendEvent(event)) {
                handler.close();
            }
        }
    }

    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) return;
        gateway.removeEventListener(this);

        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException _) {}

            for (ClientHandler handler : activeHandlers) handler.close();
        }

        activeHandlers.clear();
        subscriptions.clear();

        if (clientExecutor != null) clientExecutor.shutdownNow();
    }

    @Override
    public void close() { stop(); }
}