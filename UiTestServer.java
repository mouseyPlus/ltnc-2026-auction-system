package com.auction.network;

/** Temporary server for manual UI integration testing. */
public class UiTestServer {

  /**
   * Starts the temporary test server.
   *
   * @param args command-line arguments
   * @throws Exception if the server fails
   */
  public static void main(String[] args) throws Exception {
    var gateway = new AuctionNetworkTest.FakeAuctionServiceGateway();

    try (AuctionServer server = new AuctionServer(8080, gateway)) {
      server.start();

      System.out.println("Test server started on port 8080.");
      System.out.println("Press Enter to stop the server.");

      System.in.read();
    }
  }
}