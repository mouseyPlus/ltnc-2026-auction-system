package com.auction.network;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

public class NetworkClient implements AutoCloseable {
    private Socket socket;
    private PrintWriter out;
    private BufferedReader in;
    private Consumer<NetworkMessage> onMessage;

    public void connect(String host, int port, Consumer<NetworkMessage> onMessage) throws IOException {
        this.onMessage = onMessage;
        this.socket = new Socket(host, port);
        this.out = new PrintWriter(new OutputStreamWriter(
                socket.getOutputStream(), StandardCharsets.UTF_8), true);
        this.in = new BufferedReader(new InputStreamReader(
                socket.getInputStream(), StandardCharsets.UTF_8));

        Thread reader = new Thread(() -> {
           try {
               String line;
               while ((line = in.readLine()) != null) {
                   if (line.isBlank()) continue;
                   NetworkMessage msg = MessageCodec.fromJsonLine(line, NetworkMessage.class);
                   if (this.onMessage != null && msg != null) {
                       this.onMessage.accept(msg);
                   }
               }
           } catch (IOException _) {}
        }, "ndjson-client-reader");
        reader.setDaemon(true);
        reader.start();
    }

    public void send(NetworkMessage msg) {
        if (out != null) {
            out.println(MessageCodec.toJsonLine(msg));
        }
    }
    @Override
    public void close() throws IOException{
        if (out != null) {
            send(new NetworkMessage());
        }
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
    }
}