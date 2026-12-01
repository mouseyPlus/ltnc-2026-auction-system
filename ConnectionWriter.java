package com.auction.network;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

public class ConnectionWriter implements AutoCloseable {
    private final BufferedWriter writer;
    private final MessageCodec codec;
    private final Object writeLock = new Object();
    private volatile boolean closed = false;

    public ConnectionWriter(OutputStream outputStream, MessageCodec codec) {
        Objects.requireNonNull(outputStream, "outputStream must be non-null.");
        this.codec = Objects.requireNonNull(codec, "codec must be non-null.");
        this.writer = new BufferedWriter(new OutputStreamWriter(outputStream, StandardCharsets.UTF_8));
    }

    public void send(AuctionMessage message) throws IOException {
        String json = codec.encode(message);
        synchronized (writeLock) {
            if (closed) {
                throw new IOException("ConnectionWriter is closed!");
            }
            writer.write(json);
            writer.write('\n');
            writer.flush();
        }
    }

    public boolean isClosed() { return closed; }

    @Override
    public void close() throws IOException {
        synchronized (writeLock) {
            if (closed) {
                return;
            }
            closed = true;
            writer.close();
        }
    }
}