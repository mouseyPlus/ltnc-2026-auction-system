package com.auction.controller;

import com.auction.enums.AuctionStatus;
import com.auction.ui.model.Auction;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.MockFavoritesService;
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

/** Controls the current user's favorite auctions. */
public class MyFavoritesController {

  @FXML private HeaderController headerController;

  @FXML private Button allAuctionsButton;
  @FXML private Button happeningNowButton;
  @FXML private Button upcomingButton;
  @FXML private Button endedButton;

  @FXML private Label favoritesCountLabel;

  @FXML private VBox favoritesItemsBox;
  @FXML private GridPane favoritesGrid;

  private String selectedFilter = "ALL";

  private int columnCount = 3;

  @FXML
  private void initialize() {
    headerController.setCurrentPage(
        "my-favorites.fxml",
        "Online Auction - My Favorites");

    setupActions();
    selectFilter(allAuctionsButton, "ALL");

    favoritesItemsBox.widthProperty().addListener(
        (observable, oldWidth, newWidth) -> {
          int newCount = newWidth.doubleValue() >= 1100
              ? 3 : 2;

          if (newCount != columnCount) {
            columnCount = newCount;
            renderFavorites();
          }
        });
  }

  private void setupActions() {
    allAuctionsButton.setOnAction(event ->
        selectFilter(allAuctionsButton, "ALL"));

    happeningNowButton.setOnAction(event ->
        selectFilter(happeningNowButton, "RUNNING"));

    upcomingButton.setOnAction(event ->
        selectFilter(upcomingButton, "OPEN"));

    endedButton.setOnAction(event ->
        selectFilter(endedButton, "ENDED"));
  }

  private void selectFilter(Button button, String filter) {
    selectedFilter = filter;

    for (Button filterButton : List.of(
        allAuctionsButton,
        happeningNowButton,
        upcomingButton,
        endedButton)) {

      filterButton.getStyleClass().remove(
          "selling-filter-active");
    }

    button.getStyleClass().add("selling-filter-active");

    renderFavorites();
  }

  private void renderFavorites() {
    favoritesGrid.getChildren().clear();
    favoritesItemsBox.getChildren().clear();

    List<Auction> allItems = UserSession.isLoggedIn()
        ? MockFavoritesService.getItems(
        UserSession.getUserId())
        : List.of();

    List<Auction> visibleItems = allItems.stream()
        .filter(this::matchesFilter)
        .sorted(Comparator
            .comparingInt(this::statusPriority)
            .thenComparing(Auction::startTime))
        .toList();

    int count = visibleItems.size();

    favoritesCountLabel.setText(
        count + (count == 1
            ? " saved auction"
            : " saved auctions"));

    if (visibleItems.isEmpty()) {
      showEmptyState(allItems.isEmpty());
      return;
    }

    favoritesItemsBox.getChildren().add(favoritesGrid);

    favoritesGrid.getColumnConstraints().clear();

    for (int i = 0; i < columnCount; i++) {
      ColumnConstraints column = new ColumnConstraints();

      column.setPercentWidth(100.0 / columnCount);
      column.setHgrow(Priority.ALWAYS);
      column.setFillWidth(true);

      favoritesGrid.getColumnConstraints().add(column);
    }

    for (int i = 0; i < visibleItems.size(); i++) {
      VBox card = AuctionCardFactory.createAuctionCard(
          visibleItems.get(i),
          this::renderFavorites);

      favoritesGrid.add(
          card,
          i % columnCount,
          i / columnCount);
    }
  }

  private boolean matchesFilter(Auction auction) {
    return switch (selectedFilter) {
      case "RUNNING" ->
          auction.status() == AuctionStatus.RUNNING;

      case "OPEN" ->
          auction.status() == AuctionStatus.OPEN;

      case "ENDED" ->
          auction.status() == AuctionStatus.FINISHED
              || auction.status() == AuctionStatus.CANCELED;

      default -> true;
    };
  }

  private int statusPriority(Auction auction) {
    return switch (auction.status()) {
      case RUNNING -> 0;
      case OPEN -> 1;
      case FINISHED -> 2;
      case CANCELED -> 3;
      default -> 4;
    };
  }

  private void showEmptyState(boolean completelyEmpty) {
    VBox emptyBox = new VBox(16);

    emptyBox.setAlignment(Pos.CENTER);
    emptyBox.setMaxWidth(Double.MAX_VALUE);
    emptyBox.getStyleClass().add("favorites-empty-box");

    Label title = new Label(completelyEmpty
        ? "Your favorites list is empty"
        : "No auctions in this category");

    title.getStyleClass().add("favorites-empty-title");

    Label description = new Label(completelyEmpty
        ? "Save the auctions you love by clicking the heart icon."
        : "Try selecting another filter.");

    description.getStyleClass().add(
        "favorites-empty-description");

    description.setWrapText(true);
    description.setAlignment(Pos.CENTER);

    emptyBox.getChildren().addAll(title, description);

    if (completelyEmpty) {
      Button exploreButton = new Button("EXPLORE AUCTIONS");

      exploreButton.getStyleClass().add("profile-save-button");
      exploreButton.setPrefSize(240, 50);

      exploreButton.setOnAction(event -> openHome());

      emptyBox.getChildren().add(exploreButton);
    }

    favoritesItemsBox.getChildren().add(emptyBox);
  }

  private void openHome() {
    try {
      NavigationManager.navigate(
          "home.fxml", "Online Auction - Home");
    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot open Home.", e);
    }
  }
}