package com.auction.controller;

import com.auction.ui.model.AuctionLot;
import com.auction.ui.model.AuctionSession;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketLotMediaService;
import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeoutException;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.Label;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/** Controls an auction session and its lots. */
public class AuctionSessionDetailController {

  private static final DateTimeFormatter DATE_FORMAT =
      DateTimeFormatter.ofPattern(
              "dd MMMM yyyy, HH:mm", Locale.ENGLISH)
          .withZone(ZoneId.systemDefault());

  @FXML private AuctionHeaderController auctionHeaderController;

  @FXML private Label sessionCodeLabel;
  @FXML private Label sessionNameLabel;
  @FXML private Label sessionDescriptionLabel;
  @FXML private Label sessionDateLabel;
  @FXML private Label sessionStatusLabel;
  @FXML private Label lotCountLabel;

  @FXML private FlowPane lotGrid;

  private AuctionSession session;
  private boolean attachedBefore;

  private Task<List<LotDisplayData>> loadingTask;

  private record LotDisplayData(
      AuctionLot lot, byte[] coverBytes) {}

  @FXML
  private void initialize() {
    auctionHeaderController.setOnBack(this::handleBack);
    Timeline statusTimer = new Timeline(new KeyFrame(Duration.seconds(1), event -> {
      if (session != null) {
        sessionStatusLabel.setText(session.displayStatusLabel());
      }
    }));
    statusTimer.setCycleCount(Timeline.INDEFINITE);
    sessionStatusLabel.sceneProperty().addListener((obs, oldScene, newScene) -> {
      if (newScene == null) {
        statusTimer.stop();
      } else {
        if (session != null) {
          sessionStatusLabel.setText(session.displayStatusLabel());
        }
        statusTimer.play();
        if (attachedBefore && session != null) {
          loadLots();
        }
        attachedBefore = true;
      }
    });
  }

  /** Configures the session displayed on this page. */
  public void setSession(AuctionSession session) {
    this.session = session;

    sessionCodeLabel.setText(String.format(
        Locale.ROOT, "AUCTION AF-%03d", session.id()));

    sessionNameLabel.setText(session.name());
    sessionDescriptionLabel.setText(session.description());

    sessionDateLabel.setText(
        DATE_FORMAT.format(session.startTimeUtc())
            + " - "
            + DATE_FORMAT.format(session.endTimeUtc()));

    sessionStatusLabel.setText(session.displayStatusLabel());

    loadLots();
  }

  private void loadLots() {
    if (loadingTask != null) {
      loadingTask.cancel();
    }

    lotGrid.getChildren().clear();
    lotCountLabel.setText("Loading lots...");

    long sessionId = session.id();

    Task<List<LotDisplayData>> task = new Task<>() {

      @Override
      protected List<LotDisplayData> call()
          throws Exception {

        List<AuctionLot> lots =
            SocketAuctionService.listSessionLots(sessionId);

        List<LotDisplayData> result = new ArrayList<>();

        for (AuctionLot lot : lots) {
          if (isCancelled()) {
            break;
          }

          byte[] coverBytes;

          try {
            coverBytes =
                SocketLotMediaService.loadCover(lot);

          } catch (IOException | TimeoutException e) {
            coverBytes = new byte[0];
          }

          result.add(new LotDisplayData(
              lot, coverBytes));
        }

        return List.copyOf(result);
      }
    };

    loadingTask = task;

    task.setOnSucceeded(event -> {
      if (loadingTask != task) {
        return;
      }

      loadingTask = null;
      renderLots(task.getValue());
    });

    task.setOnFailed(event -> {
      if (loadingTask != task) {
        return;
      }

      loadingTask = null;

      lotCountLabel.setText("Unable to load lots");

      Label errorLabel = new Label(
          "Unable to retrieve lots. Please try again.");

      errorLabel.setStyle(
          "-fx-text-fill: #A94442;"
              + "-fx-font-size: 15px;");

      lotGrid.getChildren().setAll(errorLabel);

      task.getException().printStackTrace();
    });

    Thread thread = new Thread(
        task, "load-session-lots");

    thread.setDaemon(true);
    thread.start();
  }

  private void renderLots(List<LotDisplayData> lots) {
    lotGrid.getChildren().clear();

    lotCountLabel.setText(
        lots.size()
            + (lots.size() == 1 ? " lot" : " lots"));

    if (lots.isEmpty()) {
      showEmptyState();
      return;
    }

    for (LotDisplayData data : lots) {
      try {
        VBox card = createLotCard(data);
        lotGrid.getChildren().add(card);

      } catch (IOException e) {
        throw new IllegalStateException(
            "Cannot load lot card.", e);
      }
    }
  }

  private VBox createLotCard(LotDisplayData data)
      throws IOException {

    FXMLLoader loader = new FXMLLoader(
        getClass().getResource(
            "/com/auction/fxml/lot-card.fxml"));

    VBox card = loader.load();

    LotCardController controller =
        loader.getController();

    controller.setLot(
        data.lot(),
        data.coverBytes(),
        () -> openLot(data.lot()));

    return card;
  }

  private void showEmptyState() {
    VBox emptyBox = new VBox(12);

    emptyBox.setStyle(
        "-fx-padding: 30 0 30 0;");

    Label title = new Label(
        "No lots available");

    title.setStyle(
        "-fx-font-size: 26px;"
            + "-fx-text-fill: #142B50;");

    Label description = new Label(
        "There are currently no lots in this auction.");

    description.setStyle(
        "-fx-font-size: 15px;"
            + "-fx-text-fill: #888888;");

    description.setWrapText(true);

    emptyBox.getChildren().addAll(
        title, description);

    lotGrid.getChildren().add(emptyBox);
  }

  private void openLot(AuctionLot lot) {

    try {

      NavigationManager
          .<LotDetailController>push(
              "lot-detail.fxml",
              "Online Auction - " + lot.name(),
              controller -> controller.setSessionLot(lot));

    } catch (IOException e) {

      throw new IllegalStateException(
          "Cannot open lot detail.", e);
    }
  }

  private void handleBack() {
    if (loadingTask != null) {
      loadingTask.cancel();
      loadingTask = null;
    }

    NavigationManager.goBack();
  }
}
