import java.io.IOException;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class ServerTest {
    public static final int PORT = 8888;
    private long currentPrice = 100;
    private ServerSocket server;

    private String highestBidder = "Unknown";
    private final List<ObjectOutputStream> clientOutputs = new CopyOnWriteArrayList<>();

    public void start() throws IOException {
            server = new ServerSocket(PORT);
            System.out.println("AUCTION SERVER STARTED ON PORT [" + PORT + "].");
            System.out.println("========================");

            try {
                while (true) {
                    Socket client = server.accept();
                    ServerThreadTest serverThread = new ServerThreadTest(client, this);
                    System.out.println(serverThread.getThreadName() + " has entered the Auction!");
                    serverThread.start();
                }
            } finally {
                stopServer();
            }
    }

    public void addClient(ObjectOutputStream out) {
        if (!clientOutputs.contains(out)) {
            clientOutputs.add(out);
        }
    }

    public void removeClient(ObjectOutputStream out) {
        clientOutputs.remove(out);
    }

    public synchronized AuctionMessageTest getStartMessage() {
        return AuctionMessageTest.start(currentPrice, highestBidder);
    }

    public synchronized AuctionMessageTest placeBid(String bidderName, long newPrice) {
        if (newPrice > currentPrice) {
            currentPrice = newPrice;
            highestBidder = bidderName;
            return AuctionMessageTest.bidSuccessful(currentPrice, highestBidder);
        }
        if (newPrice <= 0) {
            return AuctionMessageTest.bidRejected(currentPrice, highestBidder,
                    "[STUPIDITY_ALERT]: ARE YOU STUPID, USER?");
        }
        return AuctionMessageTest.bidRejected(currentPrice, highestBidder,
                "New price must be HIGHER than " + currentPrice + ".");
    }

    public void send(ObjectOutputStream out, AuctionMessageTest msg) throws IOException {
        synchronized (out) {
            out.writeObject(msg);
            out.flush();
            out.reset(); // tránh cache object cũ
        }
    }

    public void broadcast(AuctionMessageTest msg) {
        for (ObjectOutputStream out : clientOutputs) {
            try {
                send(out, msg);
            } catch (IOException e) {
                clientOutputs.remove(out);
            }
        }
    }

    public void stopServer() throws IOException {
        if (server != null) {
            server.close();
        }
    }

    public static void main(String[] args) throws IOException {
        new ServerTest().start();
    }
}