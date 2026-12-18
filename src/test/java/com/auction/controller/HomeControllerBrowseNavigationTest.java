package com.auction.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.network.AuctionMessage;
import com.auction.network.AuctionServer;
import com.auction.network.AuctionServiceGateway;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.ServerConfig;
import com.auction.ui.model.AuctionSession;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Behavioral test proving Home session cards receive a working Browse callback:
 * the Browse button is enabled, clicking it pushes {@code auction-session-detail.fxml}
 * through {@code NavigationManager}, and the detail controller receives the exact
 * session selected on the Home card.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class HomeControllerBrowseNavigationTest {

  private static final long SESSION_ID = 42L;
  private static final String SESSION_NAME = "Winter Fine Art Sale";

  private static AuctionServer server;
  private static String previousHost;
  private static String previousPort;
  private static String previousDiscovery;

  @BeforeAll
  static void startServerAndToolkit() throws Exception {
    previousHost = System.getProperty("auction.server.host");
    previousPort = System.getProperty("auction.server.port");
    previousDiscovery = System.getProperty("auction.server.discovery");
    // Tắt discovery để test kết nối trực tiếp tới server test, không phụ thuộc LAN.
    System.setProperty("auction.server.discovery", "false");
    ServerConfig.resetCachedEndpoint();

    // Gateway cần cho luồng này: danh sách session cho Home và danh sách
    // auction rỗng cho màn hình chi tiết session.
    AuctionServiceGateway gateway = (AuctionServiceGateway) Proxy.newProxyInstance(
        AuctionServiceGateway.class.getClassLoader(),
        new Class<?>[] {AuctionServiceGateway.class},
        (proxy, method, arguments) -> switch (method.getName()) {
          case "listAuctionSessions" -> List.of(sessionSnapshot());
          case "listAuctions" -> List.of();
          default -> null;
        });

    server = new AuctionServer(0, gateway);
    server.start();

    System.setProperty("auction.server.host", "127.0.0.1");
    System.setProperty("auction.server.port", String.valueOf(server.getLocalPort()));

    try {
      Platform.startup(() -> { });
    } catch (IllegalStateException alreadyRunning) {
      // Toolkit đã được khởi tạo bởi test khác trong cùng JVM.
    }
  }

  @AfterAll
  static void stopServerAndRestoreProperties() {
    if (server != null) {
      server.close();
    }
    if (previousHost == null) {
      System.clearProperty("auction.server.host");
    } else {
      System.setProperty("auction.server.host", previousHost);
    }
    if (previousPort == null) {
      System.clearProperty("auction.server.port");
    } else {
      System.setProperty("auction.server.port", previousPort);
    }
    if (previousDiscovery == null) {
      System.clearProperty("auction.server.discovery");
    } else {
      System.setProperty("auction.server.discovery", previousDiscovery);
    }
    ServerConfig.resetCachedEndpoint();
  }

  @Test
  void homeBrowseButtonNavigatesToSessionDetailWithSelectedSession()
      throws Exception {
    AtomicReference<Scene> sceneRef = new AtomicReference<>();
    AtomicReference<Stage> stageRef = new AtomicReference<>();

    runOnFx(() -> {
      try {
        Parent root = FXMLLoader.load(HomeControllerBrowseNavigationTest.class
            .getResource("/com/auction/fxml/home.fxml"));
        Scene scene = new Scene(root, 1440, 900);
        Stage stage = new Stage();
        NavigationManager.initialize(stage);
        stage.setScene(scene);
        stage.show();
        sceneRef.set(scene);
        stageRef.set(stage);
      } catch (IOException e) {
        throw new IllegalStateException("Cannot load home.fxml", e);
      }
    });

    // Chờ loadSessions() hoàn tất và card session được render.
    Button browseButton = waitFor(
        () -> (Button) sceneRef.get().lookup("#browseButton"),
        "Browse button never appeared on the Home session card");

    assertFalse(browseButton.isDisabled(),
        "Browse must be enabled when HomeController registered its callback");

    runOnFx(browseButton::fire);

    assertEquals("Online Auction - " + SESSION_NAME,
        stageRef.get().getTitle(),
        "Browse must push auction-session-detail.fxml with the selected session");
    Label detailNameLabel = waitFor(
        () -> (Label) sceneRef.get().lookup("#sessionNameLabel"),
        "Session detail screen did not load after Browse");
    assertEquals(SESSION_NAME, detailNameLabel.getText(),
        "Detail controller must receive the exact session chosen on Home");
  }

  private static AuctionServiceGateway.AuctionSessionSnapshot sessionSnapshot() {
    // Session trải rộng tháng hiện tại vì Home mặc định lọc theo tháng đã chọn.
    YearMonth currentMonth = YearMonth.now(ZoneOffset.UTC);
    Instant start = currentMonth.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    Instant end = currentMonth.plusMonths(1).atDay(1)
        .atStartOfDay(ZoneOffset.UTC).toInstant().minusSeconds(1);
    Instant deadline = Instant.now().plusSeconds(86_400 * 30);

    return new AuctionServiceGateway.AuctionSessionSnapshot(
        SESSION_ID,
        SESSION_NAME,
        "Curated paintings and sculptures",
        "Hanoi",
        "9:00 AM - 5:00 PM",
        "ART",
        start.toString(),
        end.toString(),
        deadline.toString(),
        15,
        0,
        "OPEN");
  }

  private static void runOnFx(Runnable action) throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Platform.runLater(() -> {
      try {
        action.run();
      } catch (Throwable e) {
        failure.set(e);
      } finally {
        latch.countDown();
      }
    });
    assertTrue(latch.await(20, TimeUnit.SECONDS), "JavaFX action timed out");
    if (failure.get() != null) {
      throw new AssertionError("JavaFX action failed", failure.get());
    }
  }

  private static <T> T waitFor(java.util.function.Supplier<T> supplier, String message)
      throws InterruptedException {
    CopyOnWriteArrayList<T> found = new CopyOnWriteArrayList<>();
    for (int attempt = 0; attempt < 200 && found.isEmpty(); attempt++) {
      runOnFx(() -> found.addIfAbsent(supplier.get()));
      if (found.isEmpty()) {
        Thread.sleep(50);
      }
    }
    T result = found.isEmpty() ? null : found.get(0);
    assertNotNull(result, message);
    return result;
  }
}
