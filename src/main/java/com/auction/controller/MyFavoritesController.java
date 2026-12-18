package com.auction.controller;

import com.auction.ui.model.AuctionLot;
import com.auction.ui.model.AuctionSession;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SessionFavoritesService;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketLotMediaService;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/** Controls the user's saved sessions and lots. */
public class MyFavoritesController {

  @FXML private HeaderController headerController;

  @FXML private Button sessionsTabButton;
  @FXML private Button lotsTabButton;

  @FXML private Button allAuctionsButton;
  @FXML private Button happeningNowButton;
  @FXML private Button upcomingButton;
  @FXML private Button endedButton;

  @FXML private Label favoritesCountLabel;

  @FXML private VBox favoritesItemsBox;
  @FXML private GridPane favoritesGrid;

  private enum FavoriteTab {
    SESSIONS,
    LOTS
  }

  private FavoriteTab selectedTab =
      FavoriteTab.SESSIONS;

  private String selectedFilter = "ALL";

  private String sessionFilter = "ALL";
  private String lotFilter = "ALL";

  private List<String> renderedSessionStatuses = List.of();
  private int columnCount = 3;
  private List<SavedLot> savedLots = List.of();
  private int savedItemCount;
  private boolean loadingLots;
  private boolean lotsFailed;
  private Task<FavoriteData> lotsTask;

  private record SavedLot(AuctionLot lot, byte[] cover) {}

  private record FavoriteData(int count, List<SavedLot> lots) {}

  @FXML
  private void initialize() {
    headerController.setCurrentPage(
        "my-favorites.fxml",
        "Online Auction - My Favorites");

    setupActions();

    selectTab(FavoriteTab.SESSIONS);
    Timeline statusTimer = new Timeline(new KeyFrame(Duration.seconds(1), event -> {
      if (selectedTab == FavoriteTab.SESSIONS
          && !renderedSessionStatuses.equals(currentSessionStatuses())) {
        renderFavorites();
      }
    }));
    statusTimer.setCycleCount(Timeline.INDEFINITE);
    favoritesItemsBox.sceneProperty().addListener((obs, oldScene, newScene) -> {
      if (newScene == null) {
        statusTimer.stop();
      } else {
        if (selectedTab == FavoriteTab.SESSIONS) {
          renderFavorites();
        }
        statusTimer.play();
      }
    });
    if (favoritesItemsBox.getScene() != null) {
      statusTimer.play();
    }
    favoritesItemsBox.sceneProperty().addListener((obs, oldScene, newScene) -> {
      if (newScene != null) {
        loadSavedLots();
      }
    });
    if (favoritesItemsBox.getScene() != null) {
      loadSavedLots();
    }

    favoritesItemsBox.widthProperty().addListener(
        (observable, oldWidth, newWidth) -> {

          int newCount =
              newWidth.doubleValue() >= 1100
                  ? 3 : 2;

          if (newCount != columnCount) {
            columnCount = newCount;
            renderFavorites();
          }
        });
  }

  private void setupActions() {

    sessionsTabButton.setOnAction(event ->
        selectTab(FavoriteTab.SESSIONS));

    lotsTabButton.setOnAction(event ->
        selectTab(FavoriteTab.LOTS));

    allAuctionsButton.setOnAction(event ->
        selectFilter("ALL"));

    happeningNowButton.setOnAction(event ->
        selectFilter("RUNNING"));

    upcomingButton.setOnAction(event ->
        selectFilter("OPEN"));

    endedButton.setOnAction(event ->
        selectFilter("ENDED"));
  }

  private void selectTab(FavoriteTab tab) {

    selectedTab = tab;

    sessionsTabButton.getStyleClass().remove(
        "favorites-tab-active");

    lotsTabButton.getStyleClass().remove(
        "favorites-tab-active");

    if (tab == FavoriteTab.SESSIONS) {

      sessionsTabButton.getStyleClass().add(
          "favorites-tab-active");

      selectedFilter = sessionFilter;

    } else {

      lotsTabButton.getStyleClass().add(
          "favorites-tab-active");

      selectedFilter = lotFilter;
    }

    updateFilterButtons();
    renderFavorites();
  }

  private void selectFilter(String filter) {

    selectedFilter = filter;

    if (selectedTab == FavoriteTab.SESSIONS) {
      sessionFilter = filter;
    } else {
      lotFilter = filter;
    }

    updateFilterButtons();
    renderFavorites();
  }

  private void updateFilterButtons() {

    for (Button button : List.of(
        allAuctionsButton,
        happeningNowButton,
        upcomingButton,
        endedButton)) {

      button.getStyleClass().remove(
          "selling-filter-active");
    }

    Button activeButton = switch (selectedFilter) {
      case "RUNNING" -> happeningNowButton;
      case "OPEN" -> upcomingButton;
      case "ENDED" -> endedButton;
      default -> allAuctionsButton;
    };

    activeButton.getStyleClass().add(
        "selling-filter-active");
  }

  private void renderFavorites() {

    favoritesItemsBox.getChildren().removeIf(
        node -> node.getStyleClass().contains(
            "favorites-empty-box"));

    favoritesGrid.getChildren().clear();

    favoritesGrid.setVisible(true);
    favoritesGrid.setManaged(true);

    configureGrid();
    updateTabCounts();

    if (selectedTab == FavoriteTab.SESSIONS) {
      renderSessions();
    } else {
      renderLots();
    }
  }

  private void configureGrid() {

    favoritesGrid.getColumnConstraints().clear();

    for (int i = 0; i < columnCount; i++) {

      ColumnConstraints column =
          new ColumnConstraints();

      column.setPercentWidth(
          100.0 / columnCount);

      column.setHgrow(Priority.ALWAYS);
      column.setFillWidth(true);

      favoritesGrid.getColumnConstraints().add(
          column);
    }
  }

  private List<AuctionSession> getSavedSessions() {

    if (!UserSession.isLoggedIn()) {
      return List.of();
    }

    return SessionFavoritesService.getItems(
        UserSession.getUserId());
  }

  private void updateTabCounts() {

    sessionsTabButton.setText(
        "Auction Sessions ("
            + getSavedSessions().size()
            + ")");

    lotsTabButton.setText(loadingLots || lotsFailed ? "Lots" : "Lots (" + savedItemCount + ")");
  }

  private List<String> currentSessionStatuses() {
    return getSavedSessions().stream()
        .map(session -> session.id() + ":" + session.displayStatus().name()).toList();
  }

  private void renderSessions() {
    renderedSessionStatuses = currentSessionStatuses();

    List<AuctionSession> allFavorites =
        getSavedSessions();

    List<AuctionSession> filtered =
        allFavorites.stream()
            .filter(this::matchesFilter)
            .sorted(Comparator
                .comparingInt(this::statusPriority)
                .thenComparing(
                    AuctionSession::startTimeUtc))
            .toList();

    int count = filtered.size();

    favoritesCountLabel.setText(
        count + (count == 1
            ? " saved auction session"
            : " saved auction sessions"));

    if (filtered.isEmpty()) {

      showEmptyState(
          allFavorites.isEmpty());

      return;
    }

    for (int i = 0; i < filtered.size(); i++) {

      VBox card =
          BuyerSessionCardFactory.createCard(
              filtered.get(i),
              this::renderFavorites);

      favoritesGrid.add(
          card,
          i % columnCount,
          i / columnCount);
    }
  }

  private void loadSavedLots() {
    if (!UserSession.isLoggedIn()) {
      return;
    }
    if (lotsTask != null) {
      lotsTask.cancel();
    }
    final Long userId = UserSession.getUserId();
    loadingLots = true;
    lotsFailed = false;
    renderFavorites();
    Task<FavoriteData> task = new Task<>() {
      @Override
      protected FavoriteData call() throws Exception {
        Set<Long> ids = new HashSet<>();
        for (var item : SocketAuctionService.listMyFavorites()) {
          ids.add(item.itemId());
        }
        List<SavedLot> result = new ArrayList<>();
        if (!ids.isEmpty()) {
          for (AuctionLot lot : SocketAuctionService.listAllLots()) {
            if (isCancelled()) {
              break;
            }
            if (!ids.contains(lot.itemId())) {
              continue;
            }
            byte[] cover = null;
            try {
              cover = SocketLotMediaService.loadCover(lot);
            } catch (IOException | java.util.concurrent.TimeoutException e) {
              // Keep the card visible even if its cover is unavailable.
            }
            result.add(new SavedLot(lot, cover));
          }
        }
        return new FavoriteData(ids.size(), List.copyOf(result));
      }
    };
    lotsTask = task;
    task.setOnSucceeded(event -> {
      if (lotsTask != task || !Objects.equals(userId, UserSession.getUserId())) {
        return;
      }
      lotsTask = null;
      loadingLots = false;
      savedLots = task.getValue().lots();
      savedItemCount = task.getValue().count();
      renderFavorites();
    });
    task.setOnFailed(event -> {
      if (lotsTask != task || !Objects.equals(userId, UserSession.getUserId())) {
        return;
      }
      lotsTask = null;
      loadingLots = false;
      lotsFailed = true;
      task.getException().printStackTrace();
      renderFavorites();
    });
    Thread thread = new Thread(task, "load-saved-lots");
    thread.setDaemon(true);
    thread.start();
  }

  private void renderLots() {
    if (loadingLots || lotsFailed) {
      favoritesCountLabel.setText("Saved lots");
      favoritesGrid.setVisible(false);
      favoritesGrid.setManaged(false);
      showMessage(loadingLots ? "Loading saved lots..." : "Unable to load saved lots",
          loadingLots ? "" : "Reopen My Favorites to try again.", false);
      return;
    }
    List<SavedLot> filtered = savedLots.stream()
        .filter(entry -> switch (selectedFilter) {
          case "RUNNING" -> entry.lot().isLive();
          case "OPEN" -> entry.lot().isUpcoming();
          case "ENDED" -> entry.lot().isEnded();
          default -> true;
        })
        .sorted(Comparator.comparingInt((SavedLot entry) ->
                entry.lot().isLive() ? 0 : entry.lot().isUpcoming() ? 1 : 2)
            .thenComparing(entry -> entry.lot().startTimeUtc()))
        .toList();
    favoritesCountLabel.setText(filtered.size() + " saved lots");
    if (filtered.isEmpty()) {
      favoritesGrid.setVisible(false);
      favoritesGrid.setManaged(false);
      if (savedItemCount > 0 && savedLots.isEmpty()) {
        showMessage("Saved items unavailable", "No public lots match your saved items.", false);
      } else {
        showEmptyState(savedItemCount == 0);
      }
      return;
    }
    for (int i = 0; i < filtered.size(); i++) {
      SavedLot entry = filtered.get(i);
      try {
        FXMLLoader loader = new FXMLLoader(getClass().getResource(
            "/com/auction/fxml/lot-card.fxml"));
        VBox card = loader.load();
        LotCardController controller = loader.getController();
        controller.setLot(entry.lot(), entry.cover(), () -> openLot(entry.lot()));
        favoritesGrid.add(card, i % columnCount, i / columnCount);
      } catch (IOException e) {
        e.printStackTrace();
        favoritesGrid.add(new Label("Unable to display lot"), i % columnCount, i / columnCount);
      }
    }
  }

  private void openLot(AuctionLot lot) {
    try {
      NavigationManager.<LotDetailController>push("lot-detail.fxml",
          "Online Auction - " + lot.name(), controller -> controller.setLot(lot));
    } catch (IOException e) {
      e.printStackTrace();
    }
  }

  private boolean matchesFilter(
      AuctionSession session) {

    return switch (selectedFilter) {

      case "RUNNING" ->
          "RUNNING".equals(session.displayStatus().name());

      case "OPEN" ->
          "OPEN".equals(session.displayStatus().name());

      case "ENDED" ->
          "FINISHED".equals(session.displayStatus().name())
              || "CANCELED".equals(
              session.displayStatus().name());

      default -> true;
    };
  }

  private int statusPriority(
      AuctionSession session) {

    return switch (session.displayStatus().name()) {
      case "RUNNING" -> 0;
      case "OPEN" -> 1;
      case "FINISHED" -> 2;
      case "CANCELED" -> 3;
      default -> 4;
    };
  }

  private void showEmptyState(
      boolean completelyEmpty) {

    favoritesGrid.setVisible(false);
    favoritesGrid.setManaged(false);

    if (completelyEmpty) {

      showMessage(
          "Your favorites list is empty",
          "Save the auctions you love "
              + "by clicking the heart icon.",
          true);

    } else {

      showMessage(
          "No auctions in this category",
          "Try selecting another filter.",
          false);
    }
  }

  private void showMessage(
      String titleText,
      String descriptionText,
      boolean showExploreButton) {

    VBox emptyBox = new VBox(16);

    emptyBox.setAlignment(Pos.CENTER);
    emptyBox.setMaxWidth(Double.MAX_VALUE);

    emptyBox.getStyleClass().add(
        "favorites-empty-box");

    Label title = new Label(titleText);

    title.getStyleClass().add(
        "favorites-empty-title");

    Label description =
        new Label(descriptionText);

    description.getStyleClass().add(
        "favorites-empty-description");

    description.setWrapText(true);
    description.setAlignment(Pos.CENTER);

    emptyBox.getChildren().addAll(
        title, description);

    if (showExploreButton) {

      Button exploreButton =
          new Button("EXPLORE AUCTIONS");

      exploreButton.getStyleClass().add(
          "profile-save-button");

      exploreButton.setPrefSize(240, 50);

      exploreButton.setOnAction(
          event -> openHome());

      emptyBox.getChildren().add(
          exploreButton);
    }

    favoritesItemsBox.getChildren().add(
        emptyBox);
  }

  private void openHome() {

    try {

      NavigationManager.clearHistory();

      NavigationManager.navigate(
          "home.fxml",
          "Online Auction - Home");

    } catch (IOException e) {

      throw new IllegalStateException(
          "Cannot open Home.", e);
    }
  }
}
