package com.auction;

import com.auction.database.AuctionDAO;
import com.auction.database.BidDAO;
import com.auction.database.ConnectionProvider;
import com.auction.database.DatabaseConnection;
import com.auction.database.DatabaseInitializer;
import com.auction.database.ItemDAO;
import com.auction.database.UserDAO;
import com.auction.network.AuctionServer;
import com.auction.network.AuctionServiceGateway;
import com.auction.network.AuctionServiceGatewayImpl;
import com.auction.service.AuctionScheduler;
import com.auction.service.AuctionService;
import com.auction.service.AuctionServiceImplement;
import com.auction.service.AuthenticationService;
import com.auction.service.AuthenticationServiceImpl;
import java.io.IOException;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/** Điểm khởi chạy khởi tạo tầng lưu trữ SQLite và vận hành máy chủ đấu giá TCP. */
public final class ServerMain {
  private static final int DEFAULT_PORT = 8080;

  private ServerMain() {}

  /**
   * Khởi động máy chủ đấu giá và giữ tiến trình sống tới khi nhận tín hiệu tắt (SIGINT/SIGTERM).
   *
   * @param args tùy chọn {@code args[0]} là cổng TCP lắng nghe (mặc định 8080)
   */
  public static void main(String[] args) {
    int port = resolvePort(args);
    try {
      // 1. Khởi tạo và xác thực schema SQLite tại data/auction.db
      DatabaseInitializer.initialize();

      // 2. Nối tầng Database (DAO)
      ConnectionProvider provider = DatabaseConnection::getConnection;
      UserDAO userDao = new UserDAO(provider);
      ItemDAO itemDao = new ItemDAO(provider);
      AuctionDAO auctionDao = new AuctionDAO(provider);
      BidDAO bidDao = new BidDAO(provider);

      // 3. Nối tầng Service, Scheduler và Gateway
      AuthenticationService authService = new AuthenticationServiceImpl(userDao);
      AuctionService auctionService = new AuctionServiceImplement(auctionDao, bidDao, itemDao);
      AuctionScheduler scheduler = new AuctionScheduler(auctionService, auctionDao);
      AuctionServiceGateway gateway
          = new AuctionServiceGatewayImpl(auctionService, authService, scheduler);

      // 4. Khởi tạo AuctionServer và đăng ký shutdown hook giải phóng tài nguyên
      AuctionServer server = new AuctionServer(port, gateway);
      CountDownLatch shutdownLatch = new CountDownLatch(1);
      AtomicBoolean stopped = new AtomicBoolean(false);

      Runnable shutdownTask = () -> {
        if (!stopped.compareAndSet(false, true)) {
          return;
        }

        System.out.println("Shutting down AuctionServer...");

        try {
          scheduler.close();
        } finally {
          server.stop();
          shutdownLatch.countDown();
        }

        System.out.println("AuctionServer stopped cleanly!");
      };

      Runtime.getRuntime().addShutdownHook(new Thread(shutdownTask, "auction-server-shutdown"));

      // 5. Khởi chạy bộ lập lịch và mở cổng TCP lắng nghe client
      scheduler.start();
      server.start();

      System.out.println("AuctionServer is listening on port "
          + server.getLocalPort()
          + " (SQLite: data/auction.db)");

      shutdownLatch.await();
    } catch (SQLException e) {
      System.err.println("Failed to initialize SQLite database: " + e.getMessage());
      System.exit(1);
    } catch (IOException e) {
      System.err.println(
          "Failed to start AuctionServer on port: " + port + ": " + e.getMessage());
      System.exit(1);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static int resolvePort(String[] args) {
    String rawPort
        = (args != null && args.length > 0 && args[0] != null && !args[0].isBlank())
        ? args[0].trim()
        : System.getenv("AUCTION_PORT");
    if (rawPort == null || rawPort.isBlank()) {
      return DEFAULT_PORT;
    }

    try {
      int parsed = Integer.parseInt(rawPort.trim());
      if (parsed < 1 || parsed > 65535) {
        throw new IllegalArgumentException("Port out of range: " + parsed);
      }

      return parsed;

    } catch (IllegalArgumentException e) {
      System.err.println(
          "Invalid port: " + rawPort + ". Falling back to default port " + DEFAULT_PORT);
      return DEFAULT_PORT;
    }
  }
}