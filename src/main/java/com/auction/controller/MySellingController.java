package com.auction.controller;

import com.auction.ui.model.SellingItem;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.MockSellingService;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.util.List;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Controls the seller's dashboard.
 */
public class MySellingController {

  @FXML
  private HeaderController headerController;

  @FXML
  private Label totalSubmissionsLabel;

  @FXML
  private Label activeLotsLabel;

  @FXML
  private Label soldLotsLabel;

  @FXML
  private Label pendingReviewLabel;

  @FXML
  private Button sellAnotherItemButton;

  @FXML
  private Button allItemsButton;

  @FXML
  private Button pendingButton;

  @FXML
  private Button activeButton;

  @FXML
  private Button soldButton;

  @FXML
  private Button cancelledButton;

  @FXML
  private VBox sellingItemsBox;

  private List<SellingItem> allItems = List.of();

  private SellingItem.Status selectedStatus;

  @FXML
  private void initialize() {
    headerController.setCurrentPage(
        "my-selling.fxml",
        "Online Auction - My Selling"
    );

    loadSellingItems();
    setupActions();
    updateStatistics();
    selectFilter(allItemsButton, null);
  }

  private void loadSellingItems() {
    if (!UserSession.isLoggedIn()) {
      allItems = List.of();
      return;
    }

    allItems = MockSellingService.getItems(
        UserSession.getUserId()
    );
  }

  private void setupActions() {
    allItemsButton.setOnAction(event ->
        selectFilter(allItemsButton, null));

    pendingButton.setOnAction(event ->
        selectFilter(
            pendingButton,
            SellingItem.Status.PENDING
        ));

    activeButton.setOnAction(event ->
        selectFilter(
            activeButton,
            SellingItem.Status.ACTIVE
        ));

    soldButton.setOnAction(event ->
        selectFilter(
            soldButton,
            SellingItem.Status.SOLD
        ));

    cancelledButton.setOnAction(event ->
        selectFilter(
            cancelledButton,
            SellingItem.Status.CANCELLED
        ));

    sellAnotherItemButton.setOnAction(event ->
        openSellForm());
  }

  private void updateStatistics() {
    totalSubmissionsLabel.setText(
        String.valueOf(allItems.size())
    );

    activeLotsLabel.setText(String.valueOf(
        countItems(SellingItem.Status.ACTIVE)
    ));

    soldLotsLabel.setText(String.valueOf(
        countItems(SellingItem.Status.SOLD)
    ));

    pendingReviewLabel.setText(String.valueOf(
        countItems(SellingItem.Status.PENDING)
    ));
  }

  private long countItems(SellingItem.Status status) {
    return allItems.stream()
        .filter(item -> item.status() == status)
        .count();
  }

  private void selectFilter(
      Button selectedButton,
      SellingItem.Status status
  ) {
    selectedStatus = status;

    List<Button> buttons = List.of(
        allItemsButton,
        pendingButton,
        activeButton,
        soldButton,
        cancelledButton
    );

    for (Button button : buttons) {
      button.getStyleClass().remove(
          "selling-filter-active"
      );
    }

    selectedButton.getStyleClass().add(
        "selling-filter-active"
    );

    renderItems();
  }

  private void renderItems() {
    sellingItemsBox.getChildren().clear();

    List<SellingItem> filteredItems = allItems.stream()
        .filter(item -> selectedStatus == null
            || item.status() == selectedStatus)
        .toList();

    if (filteredItems.isEmpty()) {
      showEmptyState();
      return;
    }

    for (SellingItem item : filteredItems) {
      try {
        FXMLLoader loader = new FXMLLoader(
            getClass().getResource(
                "/com/auction/fxml/"
                    + "selling-item-card.fxml"
            )
        );

        HBox card = loader.load();

        SellingItemCardController controller =
            loader.getController();

        controller.setItem(item);

        sellingItemsBox.getChildren().add(card);

      } catch (IOException e) {
        throw new IllegalStateException(
            "Cannot load selling item card.", e
        );
      }
    }
  }

  private void showEmptyState() {
    Label emptyLabel = new Label(
        "No items found in this category."
    );

    emptyLabel.getStyleClass().add(
        "selling-empty-label"
    );

    sellingItemsBox.getChildren().add(emptyLabel);
  }

  private void openSellForm() {
    try {
      NavigationManager.navigateProtected(
          "sell-form.fxml",
          "Online Auction - Submit a Lot",
          "my-selling.fxml",
          "Online Auction - My Selling"
      );
    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot open sell form.", e
      );
    }
  }
}
