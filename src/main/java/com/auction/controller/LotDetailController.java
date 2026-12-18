package com.auction.controller;

import com.auction.ui.model.AuctionLot;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketLotMediaService;
import com.auction.ui.service.SocketLotMediaService.GalleryImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/** Controls the public lot detail page. */
public class LotDetailController {

  @FXML private AuctionHeaderController auctionHeaderController;

  @FXML private Label lotCodeLabel;
  @FXML private Label lotNameLabel;
  @FXML private Label categoryLabel;
  @FXML private Label statusLabel;
  @FXML private Label countdownLabel;
  @FXML private Label startingPriceLabel;
  @FXML private Label currentPriceCaptionLabel;
  @FXML private Label currentPriceLabel;
  @FXML private Label bidCountLabel;
  @FXML private Label minimumBidLabel;
  @FXML private Label descriptionLabel;
  @FXML private Label locationLabel;
  @FXML private Label messageLabel;

  @FXML private ImageView mainImageView;

  @FXML private HBox thumbnailBox;

  @FXML private VBox bidHistoryBox;

  @FXML private TextField bidAmountField;

  @FXML private Button placeBidButton;
  @FXML private Button favoriteButton;

  private AuctionLot lot;

  private Timeline countdownTimer;

  private Task<LotData> loadingTask;

  private record LotData(
      AuctionLot lot,
      List<GalleryImage> gallery) {}

  @FXML
  private void initialize() {

    auctionHeaderController.setOnBack(
        this::handleBack);

    bidAmountField.setTextFormatter(
        new TextFormatter<String>(change -> {

          String text = change.getControlNewText();

          return text.matches("[0-9]{0,18}")
              ? change : null;
        }));

    placeBidButton.setDisable(true);
    favoriteButton.setDisable(true);

    favoriteButton.setOnAction(
        event -> handleFavorite());

    placeBidButton.setOnAction(
        event -> handlePlaceBid());
  }

  /** Opens a lot and retrieves its latest information. */
  public void setLot(AuctionLot lot) {

    this.lot = lot;

    renderLot(lot);

    loadLotDetails(lot.auctionId());
  }

  private void loadLotDetails(long auctionId) {

    messageLabel.setText(
        "Loading lot details...");

    Task<LotData> task = new Task<>() {

      @Override
      protected LotData call() throws Exception {

        AuctionLot detail =
            SocketAuctionService.loadPublicLot(
                auctionId);

        List<GalleryImage> gallery =
            SocketLotMediaService.loadGallery(
                detail);

        return new LotData(detail, gallery);
      }
    };

    loadingTask = task;

    task.setOnSucceeded(event -> {

      if (loadingTask != task) {
        return;
      }

      loadingTask = null;

      LotData data = task.getValue();

      lot = data.lot();

      renderLot(lot);
      renderGallery(data.gallery());

      startCountdown();

      favoriteButton.setDisable(false);

      messageLabel.setText("");
    });

    task.setOnFailed(event -> {

      if (loadingTask != task) {
        return;
      }

      loadingTask = null;

      messageLabel.setText(
          "Unable to load complete lot details.");

      task.getException().printStackTrace();
    });

    Thread thread = new Thread(
        task, "load-lot-detail");

    thread.setDaemon(true);
    thread.start();
  }

  private void renderLot(AuctionLot lot) {

    lotCodeLabel.setText(
        String.format(
            Locale.ROOT,
            "LOT %03d",
            lot.auctionId()));

    lotNameLabel.setText(lot.name());

    categoryLabel.setText(
        safeText(lot.category()));

    descriptionLabel.setText(
        safeText(lot.description()));

    locationLabel.setText(
        lot.location() == null
            || lot.location().isBlank()
            ? ""
            : "Location: " + lot.location());

    startingPriceLabel.setText(
        formatPrice(lot.startingPrice()));

    currentPriceCaptionLabel.setText(
        "Current bid");

    currentPriceLabel.setText(
        lot.bidCount() == 0
            ? "No bids yet"
            : formatPrice(lot.currentPrice()));

    bidCountLabel.setText(
        lot.bidCount()
            + (lot.bidCount() == 1
            ? " bid" : " bids"));

    updateStatus();

    Long minimumBid = lot.minimumNextBid();

    minimumBidLabel.setText(
        minimumBid == null
            ? "Minimum next bid: —"
            : "Minimum next bid: "
            + formatPrice(minimumBid));

    if (minimumBid != null) {

      bidAmountField.setText(
          Long.toString(minimumBid));

    } else {

      bidAmountField.clear();
    }

    updateCountdown();
  }

  private void updateStatus() {

    String status = switch (lot.status()) {

      case "OPEN" -> "UPCOMING";
      case "RUNNING" -> "LIVE";
      case "FINISHED" -> "ENDED";
      case "CANCELED" -> "CANCELLED";
      default -> lot.status();
    };

    statusLabel.setText(status);

    if ("RUNNING".equals(lot.status())) {

      statusLabel.setStyle(
          "-fx-background-color: #E5F2E9;"
              + "-fx-text-fill: #287A49;"
              + "-fx-background-radius: 5;"
              + "-fx-padding: 7 14;");

    } else {

      statusLabel.setStyle(
          "-fx-background-color: #F1EBDD;"
              + "-fx-text-fill: #80683D;"
              + "-fx-background-radius: 5;"
              + "-fx-padding: 7 14;");
    }
  }

  private void renderGallery(
      List<GalleryImage> gallery) {

    thumbnailBox.getChildren().clear();
    mainImageView.setImage(null);

    boolean firstImage = true;

    for (GalleryImage galleryImage : gallery) {

      Image image = new Image(
          new ByteArrayInputStream(
              galleryImage.bytes()));

      if (image.isError()) {
        continue;
      }

      ImageView thumbnail =
          new ImageView(image);

      thumbnail.setFitWidth(90);
      thumbnail.setFitHeight(75);
      thumbnail.setPreserveRatio(true);
      thumbnail.setSmooth(true);

      StackPane thumbnailCard =
          new StackPane(thumbnail);

      thumbnailCard.setAlignment(Pos.CENTER);

      thumbnailCard.setPrefSize(100, 85);
      thumbnailCard.setMinSize(100, 85);
      thumbnailCard.setMaxSize(100, 85);

      thumbnailCard.setStyle(
          thumbnailStyle(false));

      thumbnailCard.setOnMouseClicked(event ->
          selectImage(image, thumbnailCard));

      thumbnailBox.getChildren().add(
          thumbnailCard);

      if (firstImage) {

        selectImage(image, thumbnailCard);

        firstImage = false;
      }
    }
  }

  private void selectImage(
      Image image,
      StackPane selectedThumbnail) {

    mainImageView.setImage(image);

    thumbnailBox.getChildren().forEach(
        node -> node.setStyle(
            thumbnailStyle(
                node == selectedThumbnail)));
  }

  private String thumbnailStyle(
      boolean selected) {

    return "-fx-background-color: #F5F4F1;"
        + "-fx-background-radius: 5;"
        + "-fx-border-radius: 5;"
        + "-fx-border-width: 2;"
        + "-fx-border-color: "
        + (selected ? "#142B50" : "transparent")
        + ";-fx-cursor: hand;";
  }

  private void startCountdown() {

    stopCountdown();

    updateCountdown();

    countdownTimer = new Timeline(
        new KeyFrame(
            javafx.util.Duration.seconds(1),
            event -> updateCountdown()));

    countdownTimer.setCycleCount(
        Timeline.INDEFINITE);

    countdownTimer.play();
  }

  private void updateCountdown() {

    if (lot == null) {
      return;
    }

    Instant now = Instant.now();

    switch (lot.status()) {

      case "OPEN" -> {

        Duration remaining = Duration.between(
            now, lot.startTimeUtc());

        countdownLabel.setText(
            remaining.isNegative()
                ? "Awaiting auction start"
                : "Starts in: "
                + formatDuration(remaining));
      }

      case "RUNNING" -> {

        Duration remaining = Duration.between(
            now, lot.endTimeUtc());

        countdownLabel.setText(
            remaining.isNegative()
                ? "Awaiting auction result"
                : "Ends in: "
                + formatDuration(remaining));
      }

      case "FINISHED" ->
          countdownLabel.setText(
              "Auction ended");

      case "CANCELED" ->
          countdownLabel.setText(
              "Auction cancelled");

      default ->
          countdownLabel.setText(
              "Auction status: " + lot.status());
    }
  }

  private String formatDuration(
      Duration duration) {

    long seconds = Math.max(
        0, duration.getSeconds());

    long days = seconds / 86400;
    long hours = seconds % 86400 / 3600;
    long minutes = seconds % 3600 / 60;
    long remainingSeconds = seconds % 60;

    return String.format(
        Locale.ROOT,
        "%dd %02dh %02dm %02ds",
        days, hours, minutes, remainingSeconds);
  }

  private String formatPrice(long price) {

    return String.format(
        Locale.US, "%,d VND", price);
  }

  private String safeText(String value) {

    return value == null ? "" : value;
  }

  private void handleFavorite() {

    try {

      NavigationManager.requireLogin(() ->
          messageLabel.setText(
              "Favorites API will be connected next."));

    } catch (IOException e) {

      messageLabel.setText(
          "Unable to open Sign In.");
    }
  }

  private void handlePlaceBid() {

    messageLabel.setText(
        "Live bidding will be connected next.");
  }

  private void stopCountdown() {

    if (countdownTimer != null) {

      countdownTimer.stop();
      countdownTimer = null;
    }
  }

  private void handleBack() {

    stopCountdown();

    if (loadingTask != null) {

      loadingTask.cancel();
      loadingTask = null;
    }

    NavigationManager.goBack();
  }
}