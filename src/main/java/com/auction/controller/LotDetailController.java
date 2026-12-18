package com.auction.controller;

import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import com.auction.network.AuctionServiceGateway.BidResult;
import com.auction.network.MessageType;
import com.auction.ui.model.AuctionLot;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketClientManager;
import com.auction.ui.service.SocketLotMediaService;
import com.auction.ui.service.SocketLotMediaService.GalleryImage;
import com.auction.ui.session.UserSession;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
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

  private boolean favorited;
  private boolean favoriteBusy;
  private boolean favoriteLoaded;
  private boolean pageClosed;
  private boolean sessionOrigin;
  private boolean movingLot;
  @FXML private HBox resultActions;
  @FXML private Button nextLotButton;
  @FXML private Button exitSessionButton;

  private AuctionLot lot;
  private boolean bidBusy;
  private boolean bidReady;
  private boolean joined;
  private boolean joining;
  private boolean dirty;
  private AuctionClient liveClient;
  private final Consumer<AuctionMessage> liveListener = this::onLiveEvent;
  private final Label bidderStatus = new Label();
  private int ticks;
  private boolean confirming;

  private Timeline countdownTimer;

  private Task<LotData> loadingTask;
  private Task<List<HistoryBid>> historyTask;
  private Task<Boolean> resultTask;
  private Boolean persistedWin;
  private Long resultUser;

  private record HistoryBid(long id, Long bidderId, long amount, Instant time) {}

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

    VBox panel = (VBox) messageLabel.getParent();
    panel.getChildren().add(panel.getChildren().indexOf(messageLabel), bidderStatus);
    bidderStatus.setWrapText(true);
    bidderStatus.setVisible(false);
    bidderStatus.setManaged(false);
    placeBidButton.sceneProperty().addListener((obs, oldScene, newScene) -> {
      if (newScene != null && lot != null && bidReady) {
        startLive();
        loadBidHistory();
      }
    });
    nextLotButton.setOnAction(event -> handleNextLot());
    exitSessionButton.setOnAction(event -> handleBack());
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

  /** Opens a lot from its session page. */
  public void setSessionLot(AuctionLot lot) {
    sessionOrigin = true;
    setLot(lot);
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

      bidReady = true;
      startCountdown();

      refreshFavoriteState();
      loadBidHistory();
      startLive();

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
        lot.isEnded() && lot.bidCount() > 0 && "FINISHED".equals(lot.status())
            ? "Final price" : "Current bid");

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
            event -> {
              updateCountdown();
              liveTick();
            }));

    countdownTimer.setCycleCount(
        Timeline.INDEFINITE);

    countdownTimer.play();
  }

  private void updateCountdown() {

    if (lot == null) {
      return;
    }

    updateBidControls();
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
                : "Session deadline: "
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

    if (favoriteBusy || pageClosed || lot == null) {
      return;
    }

    try {

      if (!UserSession.isLoggedIn()) {

        NavigationManager.requireLogin(
            () -> saveFavorite(true));

        return;
      }

      if (favoriteLoaded) {
        saveFavorite(!favorited);
      }

    } catch (IOException e) {

      messageLabel.setText(
          "Unable to open Sign In.");
    }
  }

  private boolean canBid() {
    return !pageClosed && bidReady && !bidBusy && lot != null
        && lot.isLive() && Instant.now().isBefore(lot.endTimeUtc())
        && lot.minimumNextBid() != null && !dirty && !confirming
        && (!UserSession.isLoggedIn() || joined);
  }

  private void updateBidControls() {
    placeBidButton.setDisable(!canBid());
    bidAmountField.setDisable(!canBid());
    auctionHeaderController.setBackDisabled(bidBusy || movingLot);
    boolean ended = lot != null && lot.isEnded() && bidReady;
    resultActions.setVisible(ended);
    resultActions.setManaged(ended);
    nextLotButton.setVisible(sessionOrigin && lot != null && lot.sessionId() != null);
    nextLotButton.setManaged(nextLotButton.isVisible());
    nextLotButton.setDisable(bidBusy || movingLot);
    exitSessionButton.setDisable(bidBusy || movingLot);
    exitSessionButton.setText(sessionOrigin ? "EXIT SESSION" : "BACK");
  }

  private void handlePlaceBid() {
    if (!canBid()) {
      return;
    }
    long amount;
    try {
      amount = Long.parseLong(bidAmountField.getText());
    } catch (NumberFormatException e) {
      messageLabel.setText("Enter a valid positive bid amount.");
      return;
    }
    if (amount <= 0 || amount < lot.minimumNextBid()) {
      messageLabel.setText("Minimum next bid: " + formatPrice(lot.minimumNextBid()));
      return;
    }
    if (!UserSession.isLoggedIn()) {
      try {
        NavigationManager.requireLogin(() -> refreshBeforeConfirm(amount));
      } catch (IOException e) {
        messageLabel.setText("Unable to open Sign In.");
      }
      return;
    }
    refreshBeforeConfirm(amount);
  }

  private void refreshBeforeConfirm(long amount) {
    refreshFavoriteState();
    if (!joined) {
      pendingConfirmation = amount;
      startLive();
      return;
    }
    refreshBidData(() -> {
      if (!canBid()) {
        messageLabel.setText("This lot is not accepting bids.");
      } else if (amount < lot.minimumNextBid()) {
        messageLabel.setText("The minimum bid has changed. Please review the new price.");
      } else {
        bidAmountField.setText(Long.toString(amount));
        confirmBid(amount);
      }
    });
  }

  private void confirmBid(long amount) {
    Dialog<ButtonType> dialog = new Dialog<>();
    dialog.initOwner(placeBidButton.getScene().getWindow());
    dialog.setTitle("Confirm your bid");
    DialogPane pane = dialog.getDialogPane();
    pane.getStyleClass().add("confirm-bid-dialog");
    pane.getStylesheets().addAll(placeBidButton.getScene().getStylesheets());
    Label title = new Label("Confirm your bid");
    title.getStyleClass().add("confirm-bid-title");
    Label name = new Label(lot.name());
    name.setWrapText(true);
    Label price = new Label(formatPrice(amount));
    price.getStyleClass().add("confirm-bid-amount");
    Label note = new Label("Please review your bid before confirming. "
        + "Once accepted, your bid cannot be withdrawn.");
    note.setWrapText(true);
    VBox content = new VBox(12, title, name,
        new Label("Current bid: " + (lot.bidCount() == 0
            ? "No bids yet" : formatPrice(lot.currentPrice()))),
        new Label("Minimum next bid: " + formatPrice(lot.minimumNextBid())),
        new Label("Your bid"), price, note);
    content.setPrefWidth(380);
    pane.setContent(content);
    ButtonType confirm = new ButtonType("CONFIRM BID", ButtonBar.ButtonData.OK_DONE);
    pane.getButtonTypes().setAll(confirm, ButtonType.CANCEL);
    pane.lookupButton(confirm).getStyleClass().add("confirm-bid-primary");
    confirming = true;
    updateBidControls();
    boolean accepted = dialog.showAndWait().filter(confirm::equals).isPresent();
    confirming = false;
    updateBidControls();
    if (accepted && canBid() && amount >= lot.minimumNextBid()) {
      submitBid(amount);
    } else if (accepted) {
      messageLabel.setText("Auction changed. Please review the latest price.");
    }
  }

  private void submitBid(long amount) {
    if (!canBid() || !UserSession.isLoggedIn()) {
      return;
    }
    final long auctionId = lot.auctionId();
    bidBusy = true;
    updateBidControls();
    messageLabel.setText("Submitting your bid...");
    Task<BidResult> task = new Task<>() {
      @Override
      protected BidResult call() throws Exception {
        return SocketClientManager.getClient().placeBid(auctionId, amount);
      }
    };
    task.setOnSucceeded(event -> {
      BidResult result = task.getValue();
      String message = result.accepted() ? "Your bid has been accepted."
          : "Bid rejected: " + result.reasonCode();
      bidBusy = false;
      messageLabel.setText(message);
      refreshBidData(null);
    });
    task.setOnFailed(event -> {
      bidBusy = false;
      messageLabel.setText(
          "Bid outcome could not be confirmed. "
              + "Check bid history before retrying.");
      refreshBidData(null);
    });
    Thread thread = new Thread(task, "submit-bid");
    thread.setDaemon(true);
    thread.start();
  }

  private void refreshBidData(Runnable afterRefresh) {
    if (pageClosed || movingLot || bidBusy || lot == null) {
      return;
    }
    final long auctionId = lot.auctionId();
    dirty = false;
    bidBusy = true;
    updateBidControls();
    Task<AuctionLot> task = new Task<>() {
      @Override
      protected AuctionLot call() throws Exception {
        return SocketAuctionService.loadPublicLot(auctionId);
      }
    };
    task.setOnSucceeded(event -> {
      bidBusy = false;
      bidReady = true;
      String typed = bidAmountField.getText();
      Long oldMinimum = lot.minimumNextBid();
      lot = task.getValue();
      renderLot(lot);
      if (oldMinimum != null && !typed.equals(oldMinimum.toString())
          && !typed.isBlank() && lot.isLive()) {
        bidAmountField.setText(typed);
      }
      loadBidHistory();
      if (dirty) {
        refreshBidData(afterRefresh);
      } else if (afterRefresh != null) {
        afterRefresh.run();
      }
    });
    task.setOnFailed(event -> {
      bidBusy = false;
      bidReady = false;
      updateBidControls();
      loadBidHistory();
      messageLabel.setText(messageLabel.getText()
          + " Unable to refresh prices. Reopen this lot before bidding again.");
    });
    Thread thread = new Thread(task, "refresh-bid-data");
    thread.setDaemon(true);
    thread.start();
  }

  private void stopCountdown() {

    if (countdownTimer != null) {

      countdownTimer.stop();
      countdownTimer = null;
    }
  }

  private void handleBack() {
    if (bidBusy || movingLot) {
      return;
    }
    closeLotPage();
    NavigationManager.goBack();
  }

  private void closeLotPage() {
    pageClosed = true;
    if (resultTask != null) {
      resultTask.cancel();
      resultTask = null;
    }
    stopLive();
    if (historyTask != null) {
      historyTask.cancel();
      historyTask = null;
    }

    stopCountdown();

    if (loadingTask != null) {

      loadingTask.cancel();
      loadingTask = null;
    }

  }

  private void handleNextLot() {
    if (pageClosed || movingLot || bidBusy || !sessionOrigin || lot == null
        || !lot.isEnded() || lot.sessionId() == null) {
      return;
    }
    final long sessionId = lot.sessionId();
    final long currentId = lot.auctionId();
    movingLot = true;
    updateBidControls();
    messageLabel.setText("Finding the next live lot...");
    Task<AuctionLot> task = new Task<>() {
      @Override
      protected AuctionLot call() throws Exception {
        return SocketAuctionService.listSessionLots(sessionId).stream()
            .filter(candidate -> candidate.auctionId() != currentId)
            .filter(AuctionLot::isLive)
            .filter(candidate -> Instant.now().isBefore(candidate.endTimeUtc()))
            .min(Comparator.comparingInt((AuctionLot candidate) ->
                    candidate.auctionId() > currentId ? 0 : 1)
                .thenComparingLong(AuctionLot::auctionId))
            .orElse(null);
      }
    };
    task.setOnSucceeded(event -> {
      movingLot = false;
      if (pageClosed) {
        return;
      }
      AuctionLot next = task.getValue();
      if (next == null) {
        handleBack();
        return;
      }
      try {
        // Replace the current page; keep the original session in history.
        NavigationManager.<LotDetailController>navigate(
            "lot-detail.fxml", "Online Auction - " + next.name(),
            controller -> controller.setSessionLot(next));
        closeLotPage();
      } catch (IOException e) {
        messageLabel.setText("Unable to open the next lot. Please retry.");
        updateBidControls();
      }
    });
    task.setOnFailed(event -> {
      movingLot = false;
      if (!pageClosed) {
        messageLabel.setText("Unable to retrieve live lots. Please retry.");
        updateBidControls();
      }
    });
    runTask(task, "find-next-lot");
  }

  private void updateFavoriteButton() {

    favoriteButton.setText(
        favorited
            ? "♥ SAVED TO FAVORITES"
            : "♡ ADD TO FAVORITES");

    favoriteButton.setDisable(
        favoriteBusy
            || (UserSession.isLoggedIn() && !favoriteLoaded));
  }

  private void refreshFavoriteState() {

    if (pageClosed || lot == null) {
      return;
    }

    if (!UserSession.isLoggedIn()) {

      favorited = false;
      favoriteLoaded = false;
      favoriteBusy = false;

      updateFavoriteButton();
      return;
    }

    final Long userId = UserSession.getUserId();
    final long itemId = lot.itemId();

    favoriteBusy = true;
    favoriteLoaded = false;

    updateFavoriteButton();

    Task<Boolean> task = new Task<>() {

      @Override
      protected Boolean call() throws Exception {

        return SocketAuctionService.listMyFavorites()
            .stream()
            .anyMatch(item -> item.itemId() == itemId);
      }
    };

    task.setOnSucceeded(event -> {

      if (pageClosed
          || !Objects.equals(userId, UserSession.getUserId())) {
        return;
      }

      favorited = task.getValue();
      favoriteBusy = false;
      favoriteLoaded = true;

      updateFavoriteButton();
    });

    task.setOnFailed(event -> {

      if (pageClosed
          || !Objects.equals(userId, UserSession.getUserId())) {
        return;
      }

      favoriteBusy = false;
      favoriteLoaded = false;

      updateFavoriteButton();

      messageLabel.setText(
          "Unable to load favorite status.");

      task.getException().printStackTrace();
    });

    Thread thread = new Thread(
        task, "load-favorite-state");

    thread.setDaemon(true);
    thread.start();
  }

  private void saveFavorite(boolean add) {

    if (favoriteBusy
        || pageClosed
        || lot == null
        || !UserSession.isLoggedIn()) {
      return;
    }

    final Long userId = UserSession.getUserId();
    final long itemId = lot.itemId();

    favoriteBusy = true;

    messageLabel.setText("");

    updateFavoriteButton();

    Task<Void> task = new Task<>() {

      @Override
      protected Void call() throws Exception {

        if (add) {

          SocketAuctionService.addFavorite(itemId);

        } else {

          SocketAuctionService.removeFavorite(itemId);
        }

        return null;
      }
    };

    task.setOnSucceeded(event -> {

      if (pageClosed
          || !Objects.equals(userId, UserSession.getUserId())) {
        return;
      }

      favorited = add;
      favoriteLoaded = true;
      favoriteBusy = false;

      updateFavoriteButton();

      messageLabel.setText(
          add
              ? "Added to your favorites."
              : "Removed from your favorites.");
    });

    task.setOnFailed(event -> {

      if (pageClosed
          || !Objects.equals(userId, UserSession.getUserId())) {
        return;
      }

      favoriteBusy = false;

      messageLabel.setText(
          "Unable to update favorites.");

      task.getException().printStackTrace();

      refreshFavoriteState();
    });

    Thread thread = new Thread(
        task, "update-favorite");

    thread.setDaemon(true);
    thread.start();
  }

  private void loadBidHistory() {
    if (pageClosed || lot == null) {
      return;
    }
    if (historyTask != null) {
      historyTask.cancel();
    }
    long auctionId = lot.auctionId();
    Long historyUser = UserSession.getUserId();
    bidHistoryBox.getChildren().setAll(new Label("Loading bid history..."));
    Task<List<HistoryBid>> task = new Task<>() {
      @Override
      protected List<HistoryBid> call() throws Exception {
        JsonArray data = SocketAuctionService.getBidHistory(auctionId);
        List<HistoryBid> bids = new ArrayList<>();
        if (data != null) {
          for (JsonElement element : data) {
            JsonObject entry = element.getAsJsonObject();
            JsonElement bidder = entry.get("bidderId");
            bids.add(new HistoryBid(entry.get("bidId").getAsLong(),
                bidder == null || bidder.isJsonNull() ? null : bidder.getAsLong(),
                entry.get("amount").getAsLong(),
                Instant.parse(entry.get("timestampUtc").getAsString())));
          }
        }
        bids.sort(Comparator.comparing(HistoryBid::time)
            .thenComparingLong(HistoryBid::id).reversed());
        return bids;
      }
    };
    historyTask = task;
    task.setOnSucceeded(event -> {
      if (!pageClosed && historyTask == task
          && Objects.equals(historyUser, UserSession.getUserId())) {
        historyTask = null;
        renderBidHistory(task.getValue());
      }
    });
    task.setOnFailed(event -> {
      if (!pageClosed && historyTask == task
          && Objects.equals(historyUser, UserSession.getUserId())) {
        historyTask = null;
        Button retry = new Button("Retry");
        retry.setOnAction(e -> loadBidHistory());
        bidHistoryBox.getChildren().setAll(
            new Label("Unable to load bid history."), retry);
      }
    });
    Thread thread = new Thread(task, "load-bid-history");
    thread.setDaemon(true);
    thread.start();
  }

  private void renderBidHistory(List<HistoryBid> bids) {
    bidHistoryBox.getChildren().clear();
    updateBidderStatus(bids);
    loadAuctionResult(bids);
    if (bids.isEmpty()) {
      bidHistoryBox.getChildren().add(new Label("No bids yet."));
      return;
    }
    DateTimeFormatter formatter = DateTimeFormatter
        .ofPattern("dd MMM yyyy, HH:mm:ss", Locale.ENGLISH)
        .withZone(ZoneId.systemDefault());
    for (HistoryBid bid : bids) {
      boolean own = bid.bidderId() != null
          && Objects.equals(bid.bidderId(), UserSession.getUserId());
      final Label bidder = new Label(own ? "You" : "Bidder");
      Label time = new Label(formatter.format(bid.time()));
      time.setStyle("-fx-text-fill: #777777;");
      Label amount = new Label(formatPrice(bid.amount()));
      amount.setStyle("-fx-text-fill: #142B50; -fx-font-weight: bold;");
      Region spacer = new Region();
      HBox.setHgrow(spacer, Priority.ALWAYS);
      HBox row = new HBox(20, new VBox(5, bidder, time), spacer, amount);
      row.setAlignment(Pos.CENTER_LEFT);
      row.setStyle("-fx-padding: 12 16; -fx-border-color: #E5E7EB;"
          + "-fx-border-width: 0 0 1 0;");
      bidHistoryBox.getChildren().add(row);
    }
  }

  private Long pendingConfirmation;
  private boolean wonConfirmed;

  private void startLive() {
    if (pageClosed || lot == null || lot.isEnded() || !UserSession.isLoggedIn()
        || joined || joining || placeBidButton.getScene() == null) {
      return;
    }
    try {
      liveClient = SocketClientManager.getClient();
    } catch (IllegalStateException e) {
      return;
    }
    AuctionClient client = liveClient;
    long id = lot.auctionId();
    joining = true;
    SocketClientManager.addListener(liveListener);
    Task<Void> task = new Task<>() {
      @Override protected Void call() throws Exception {
        client.joinAuction(id);
        return null;
      }
    };
    task.setOnSucceeded(e -> {
      joining = false;
      if (pageClosed) {
        leaveLive(client, id);
        return;
      }
      joined = true;
      Long amount = pendingConfirmation;
      pendingConfirmation = null;
      if (amount != null) {
        refreshBeforeConfirm(amount);
      } else if (!bidBusy) {
        refreshBidData(null);
      } else {
        dirty = true;
      }
    });
    task.setOnFailed(e -> {
      joining = false;
      pendingConfirmation = null;
      SocketClientManager.removeListener(liveListener);
      if (!pageClosed) {
        messageLabel.setText("Unable to join live auction.");
        updateBidControls();
      }
    });
    runTask(task, "join-auction");
  }

  private void onLiveEvent(AuctionMessage message) {
    if (pageClosed || lot == null || placeBidButton.getScene() == null) {
      return;
    }
    JsonObject payload = message.getPayload();
    if (payload == null || !payload.has("auctionId")
        || payload.get("auctionId").getAsLong() != lot.auctionId()) {
      return;
    }
    if (message.getType() == MessageType.AUCTION_CLOSED) {
      JsonElement winner = payload.get("winnerId");
      wonConfirmed = winner != null && !winner.isJsonNull()
          && Objects.equals(winner.getAsLong(), UserSession.getUserId());
      bidReady = false;
    }
    dirty = true;
    updateBidControls();
    if (!bidBusy) {
      refreshBidData(null);
    }
  }

  private void liveTick() {
    if (pageClosed || lot == null || placeBidButton.getScene() == null) {
      return;
    }
    if (liveClient != null && !liveClient.isConnected()) {
      joined = false;
      bidReady = false;
      updateBidControls();
      messageLabel.setText("Connection lost. Reopen this lot after reconnecting.");
      return;
    }
    if (UserSession.isLoggedIn() && !joined && !joining && !lot.isEnded()) {
      if (++ticks % 5 == 0) {
        startLive();
      }
      return;
    }
    // Periodic reconciliation also covers guests and missed events.
    if (!movingLot && !bidBusy && !confirming && !lot.isEnded() && ++ticks % 5 == 0) {
      refreshBidData(null);
    }
  }

  private void stopLive() {
    SocketClientManager.removeListener(liveListener);
    if (joined && liveClient != null && lot != null) {
      leaveLive(liveClient, lot.auctionId());
    }
    joined = false;
  }

  private void leaveLive(AuctionClient client, long id) {
    Task<Void> task = new Task<>() {
      @Override protected Void call() throws Exception {
        if (client.isConnected()) {
          client.leaveAuction(id);
        }
        return null;
      }
    };
    runTask(task, "leave-auction");
  }

  private void runTask(Task<?> task, String name) {
    Thread thread = new Thread(task, name);
    thread.setDaemon(true);
    thread.start();
  }

  private void loadAuctionResult(List<HistoryBid> bids) {
    Long user = UserSession.getUserId();
    if (pageClosed || user == null || !"FINISHED".equals(lot.status())) {
      return;
    }
    if (Objects.equals(resultUser, user) && persistedWin != null) {
      return;
    }
    if (resultTask != null) {
      resultTask.cancel();
    }
    long auctionId = lot.auctionId();
    Task<Boolean> task = new Task<>() {
      @Override protected Boolean call() throws Exception {
        return SocketAuctionService.listMyWonLots().stream()
            .anyMatch(item -> item.auctionId() == auctionId);
      }
    };
    resultTask = task;
    task.setOnSucceeded(event -> {
      if (pageClosed || resultTask != task || !Objects.equals(user, UserSession.getUserId())) {
        return;
      }
      resultTask = null;
      resultUser = user;
      persistedWin = task.getValue();
      updateBidderStatus(bids);
    });
    task.setOnFailed(event -> {
      if (pageClosed || resultTask != task || !Objects.equals(user, UserSession.getUserId())) {
        return;
      }
      resultTask = null;
      if (!wonConfirmed) {
        bidderStatus.setText("ENDED — Unable to verify your result.");
        bidderStatus.setVisible(true);
        bidderStatus.setManaged(true);
        Button retry = new Button("Retry result");
        retry.setOnAction(e -> {
          bidHistoryBox.getChildren().remove(retry);
          loadAuctionResult(bids);
        });
        bidHistoryBox.getChildren().add(retry);
      }
    });
    runTask(task, "load-auction-result");
  }

  private void updateBidderStatus(List<HistoryBid> bids) {
    Long user = UserSession.getUserId();
    boolean own = user != null && bids.stream()
        .anyMatch(bid -> Objects.equals(bid.bidderId(), user));
    boolean leading = own && !bids.isEmpty()
        && Objects.equals(bids.getFirst().bidderId(), user);
    String text = "";
    if ("CANCELED".equals(lot.status())) {
      text = "CANCELLED — This auction was cancelled.";
    } else if ("FINISHED".equals(lot.status())) {
      if (user != null && (wonConfirmed || (Objects.equals(resultUser, user)
          && Boolean.TRUE.equals(persistedWin)))) {
        text = "WON — Congratulations! You won this lot.";
      } else if (lot.bidCount() == 0) {
        text = "UNSOLD — No bids were placed.";
      } else if (user != null && own) {
        text = Objects.equals(resultUser, user) && Boolean.FALSE.equals(persistedWin)
            ? "LOST — You did not win this lot."
            : "ENDED — Checking auction result.";
      } else {
        text = "ENDED — Auction closed.";
      }
    } else if (lot.isLive() && own) {
      text = leading ? "WINNING — You are the highest bidder."
          : "OUTBID — Another bidder is leading.";
    }
    bidderStatus.setText(text);
    bidderStatus.setStyle("-fx-padding: 12; -fx-background-radius: 5;"
        + (text.startsWith("OUTBID") || text.startsWith("LOST")
        ? "-fx-background-color: #FCE8E6; -fx-text-fill: #B42318;"
        : text.startsWith("WON") || text.startsWith("WINNING")
        ? "-fx-background-color: #E7F2EA; -fx-text-fill: #28764D;"
        : "-fx-background-color: #F1F3F6; -fx-text-fill: #142B50;"));
    bidderStatus.setVisible(!text.isEmpty());
    bidderStatus.setManaged(!text.isEmpty());
  }
}
