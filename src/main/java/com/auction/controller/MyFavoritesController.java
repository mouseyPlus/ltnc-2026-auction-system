package com.auction.controller;

import com.auction.ui.model.AuctionSession;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SessionFavoritesService;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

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

  private int columnCount = 3;

  @FXML
  private void initialize() {
    headerController.setCurrentPage(
        "my-favorites.fxml",
        "Online Auction - My Favorites");

    setupActions();

    selectTab(FavoriteTab.SESSIONS);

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

    lotsTabButton.setText("Lots");
  }

  private void renderSessions() {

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

  private void renderLots() {

    favoritesCountLabel.setText(
        "Saved lots");

    favoritesGrid.setVisible(false);
    favoritesGrid.setManaged(false);

    showMessage(
        "Saved lots",
        "Lot favorites are not connected yet.",
        false);
  }

  private boolean matchesFilter(
      AuctionSession session) {

    return switch (selectedFilter) {

      case "RUNNING" ->
          "RUNNING".equals(session.status());

      case "OPEN" ->
          "OPEN".equals(session.status());

      case "ENDED" ->
          "FINISHED".equals(session.status())
              || "CANCELED".equals(
              session.status());

      default -> true;
    };
  }

  private int statusPriority(
      AuctionSession session) {

    return switch (session.status()) {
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