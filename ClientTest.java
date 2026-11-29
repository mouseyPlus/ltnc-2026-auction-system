import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.ObjectInputStream;
import java.io.InputStreamReader;
import java.io.BufferedReader;
import java.net.Socket;

public class ClientTest {
    public static void main(String[] args) throws IOException, ClassNotFoundException, InterruptedException {
        String host = "127.0.0.1";
        int port = ServerTest.PORT;

        Socket client = new Socket(host, port);
        ObjectOutputStream out = new ObjectOutputStream(client.getOutputStream());
        out.flush();
        ObjectInputStream in = new ObjectInputStream(client.getInputStream());
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));

        // OUTPUTS initial information
        System.out.println("[CLIENT]: SUCCESSFULLY CONNECTED TO " + host + ":" + port + ".");
        System.out.println("============================");
        System.out.println("Use numbers to bid. Press '.' to quit bidding.");
        System.out.println("============================");

        // Client INPUTS name & SENDS join message
        System.out.print("-- Enter your name: ");
        String bidderName = reader.readLine();
        if (bidderName == null) {
            reader.close();
            in.close();
            out.close();
            client.close();
            return;
        }
        bidderName = bidderName.trim();
        out.writeObject(AuctionMessageTest.join(bidderName));
        out.flush();

        // Client RECEIVES first message (initial price) from Server
        Object initialPrice = in.readObject();
        if (initialPrice != null) System.out.println(initialPrice);

        // Background thread RECEIVES real-time updates from Server
        Runnable runnable = () -> {
            try {
                while (true) {
                    Object obj = in.readObject();
                    if (obj instanceof AuctionMessageTest message) {
                        System.out.println("\n[SERVER]: " + message);
                        if (message.getType() == AuctionMessageTest.Type.QUIT) break;
                    } else if (obj != null) {
                        System.out.println("\n[SERVER]: " + obj);
                    }
                    System.out.print(">> Quick! Insert higher price >> ");
                }
            } catch (IOException | ClassNotFoundException e) {
                // Socket closed or disconnected
            }
        };

        Thread readerThread = new Thread(runnable);
        readerThread.setDaemon(true);
        readerThread.start();

        System.out.print(">> Quick! Insert higher price >> ");
        while (true) {
            // Client INPUTS a price
            String clientLine = reader.readLine();
            if (clientLine == null) break;
            clientLine = clientLine.trim();

            // Client SENDS quit message
            if (".".equals(clientLine)) {
                out.writeObject(AuctionMessageTest.quit(bidderName));
                out.flush();
                readerThread.join(1000);
                break;
            }

            // Client SENDS bid message
            try {
                long price = Long.parseLong(clientLine);
                out.writeObject(AuctionMessageTest.bid(bidderName, price));
                out.flush();
            } catch (NumberFormatException e) {
                System.out.println("[ERROR]: fill in A NUMBER.");
                System.out.print(">> Quick! Insert higher price >> ");
            }
        }

        reader.close();
        in.close();
        out.close();
        client.close();
    }
}