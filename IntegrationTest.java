package com.auction.network;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseConnection;
import com.auction.database.DatabaseInitializer;
import com.auction.database.UserDAO;
import com.auction.service.AuctionScheduler;
import com.auction.service.AuctionService;
import com.auction.service.AuctionServiceImplement;
import com.auction.service.AuthService;
import com.auction.service.AuthServiceImplement;

/** Điểm khởi chạy tích hợp toàn bộ Database, Service, Scheduler và TCP Server. */
public class IntegrationTest {

  public static void main(String[] args) throws Exception {
    DatabaseInitializer.initialize();
    ConnectionProvider connectionProvider = DatabaseConnection::getConnection;

    UserDAO userDao = new UserDAO(connectionProvider);
    AuctionDAO auctionDao = new AuctionDAO(connectionProvider);
    BidDAO bidDao = new BidDAO(connectionProvider);

    AuthService authService = new AuthServiceImplement(userDao);
    AuctionService auctionService = new AuctionServiceImplement(auctionDao, bidDao);
    AuctionScheduler scheduler = new AuctionScheduler(auctionService, auctionDao);

    AuctionServiceGatewayImpl gateway =
        new AuctionServiceGatewayImpl(auctionService, authService, scheduler);
    scheduler.start();

    AuctionServer server = new AuctionServer(8080, gateway);
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  scheduler.close();
                  server.stop();
                }));

    server.start();
    System.out.println("AuctionServer is running on port 8080...");
  }
}