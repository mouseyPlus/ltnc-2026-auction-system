package com.auction.network;

import java.io.*;
import java.net.Socket;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public class AuctionClient implements AutoCloseable {
    private final MessageCodec codec = new MessageCodec();
    private final AtomicLong requestCounter = new AtomicLong(0);
    private final Map<String, CompletableFuture<AuctionMessage>> pendingRequests = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private Socket socket;
    private ConnectionWriter writer;
    private Consumer<AuctionMessage> messageListener;
    private Thread readerThread;

    public void connect(String host, int port, Consumer<AuctionMessage> messageListener) throws IOException {
        Objects.requireNonNull(host, "host must be non-null.");
        this.messageListener = messageListener;
        this.socket = new Socket(host, port);
        this.writer = new ConnectionWriter(socket.getOutputStream(), codec);

        this.readerThread = new Thread(this::readerLoop, "auction-client-reader");
        this.readerThread.setDaemon(true);
        this.readerThread.start();
    }

    public String nextRequestId() {
        return "req-" + requestCounter.incrementAndGet();
    }

    public void send(AuctionMessage message) throws IOException {
        if (closed.get() || writer == null) {
            throw new IOException("Client is NOT connected.");
        }
        writer.send(message);
    }

    public AuctionMessage sendAndAwait(AuctionMessage message, long timeout, TimeUnit unit)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        String requestId = message.getRequestId();

        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId is required for sendAndAwait");
        }

        CompletableFuture<AuctionMessage> future = new CompletableFuture<>();
        pendingRequests.put(requestId, future);
        try {
            send(message);
            return future.get(timeout, unit);
        } finally {
            pendingRequests.remove(requestId);
        }
    }

    private void readerLoop() {
        try (InputStream in = new BufferedInputStream(socket.getInputStream())) {
            while (!closed.get()) {
                AuctionMessage message;
                try {
                    message = codec.readMessage(in);
                } catch (MessageCodec.ProtocolException e) {
                    continue;
                }

                if (message == null) break;

                String requestId = message.getRequestId();
                if (requestId != null) {
                    CompletableFuture<AuctionMessage> future = pendingRequests.remove(requestId);
                    if (future != null) future.complete(message);
                }

                Consumer<AuctionMessage> listener = this.messageListener;
                if (listener != null) {
                    try {
                        listener.accept(message);
                    } catch (Exception _) {
                    }
                }
            }
        } catch (IOException _) { // Đóng kết nối bình thường hoặc mất mạng
        } finally {
            close();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        IOException closeEx = new IOException("Connection closed.");

        for (CompletableFuture<AuctionMessage> future : pendingRequests.values()) {
            future.completeExceptionally(closeEx);
        }
        pendingRequests.clear();

        if (writer != null) {
            try {
                writer.close();
            } catch (IOException _) {}
        }

        if (socket != null) {
            try {
                socket.close();
            } catch (IOException _) {}
        }
    }
}