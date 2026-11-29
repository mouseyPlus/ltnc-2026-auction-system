import java.io.EOFException;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.Socket;

public class ServerThreadTest extends Thread {
    private final Socket client;
    private final ServerTest server;
    private Thread t;

    public ServerThreadTest(Socket client, ServerTest server) {
        this.client = client;
        this.server = server;
        this.t = new Thread(() -> {

            ObjectOutputStream out = null;
            ObjectInputStream in = null;

            try {
                out = new ObjectOutputStream(client.getOutputStream());
                out.flush();
                in = new ObjectInputStream(client.getInputStream());
                String bidderName = "Anonymous";

                while (true) {
                    Object obj = in.readObject();
                    if (!(obj instanceof AuctionMessageTest msg)) continue;

                    if (msg.getSender() != null && !msg.getSender().isBlank()) {
                        bidderName = msg.getSender().trim();
                    }

                    switch (msg.getType()) {
                        case JOIN -> {
                            System.out.println(bidderName + " joined the auction.");
                            server.send(out, server.getStartMessage());
                            server.addClient(out);
                        }
                        case BID -> {
                            if (msg.getBidAmount() == null) {
                                server.send(out, AuctionMessageTest.error("fill in A NUMBER."));
                                break;
                            }

                            long price = msg.getBidAmount();
                            System.out.println(bidderName + " bid " + price);

                            AuctionMessageTest result = server.placeBid(bidderName, price);
                            if (result.getType() == AuctionMessageTest.Type.BID_SUCCESSFUL) {
                                server.broadcast(result);
                            } else {
                                server.send(out, result);
                            }
                        }
                        case QUIT -> {
                            System.out.println(bidderName + " quit bidding.");
                            server.send(out, AuctionMessageTest.quit(bidderName));
                            return;
                        }
                        default ->
                                server.send(out, AuctionMessageTest.error("Unhandled message type: " + msg.getType()));
                    }
                }
            } catch (EOFException e) {
                System.out.println("Client disconnected unexpectedly.");
            } catch (IOException | ClassNotFoundException e) {
                System.out.println("Connection error: " + e.getMessage());
            } finally {
                if (out != null) {
                    server.removeClient(out);
                }
            }
        }, "Bidder#" + client.getPort());
    }

    public String getThreadName() { return t.getName(); }

    public void start() { t.start(); }
}