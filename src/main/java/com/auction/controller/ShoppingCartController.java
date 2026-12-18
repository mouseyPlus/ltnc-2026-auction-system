package com.auction.controller;

import com.auction.ui.model.CartItem;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.MockCartService;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

/**
 * Controls the shopping cart page.
 */
public class ShoppingCartController {

  @FXML private HeaderController headerController;
  @FXML private CheckBox selectAllCheckBox;
  @FXML private VBox cartItemsBox;
  @FXML private Label selectedCountLabel;
  @FXML private Label totalAmountLabel;
  @FXML private Button checkoutButton;

  private final List<CartItemCardController> itemControllers =
      new ArrayList<>();

  private boolean updatingSelection;

  @FXML
  private void initialize() {
    headerController.setCurrentPage(
        "shopping-cart.fxml",
        "Online Auction - Shopping Cart");

    setupActions();
    loadCartItems();
  }

  private void setupActions() {
    selectAllCheckBox.setAllowIndeterminate(false);

    selectAllCheckBox.setOnAction(event ->
        selectAllItems());

    checkoutButton.setOnAction(event ->
        handleCheckout());
  }

  private void loadCartItems() {
    cartItemsBox.getChildren().clear();
    itemControllers.clear();

    List<CartItem> items = UserSession.isLoggedIn()
        ? MockCartService.getItems(UserSession.getUserId())
        : List.of();

    if (items.isEmpty()) {
      showEmptyCart();
      updateSummary();
      return;
    }

    for (CartItem item : items) {
      try {
        FXMLLoader loader = new FXMLLoader(
            getClass().getResource(
                "/com/auction/fxml/cart-item-card.fxml"));

        final Parent card = loader.load();

        CartItemCardController controller =
            loader.getController();

        controller.setItem(item);

        controller.setOnSelectionChanged(
            this::handleItemSelectionChanged);

        itemControllers.add(controller);

        cartItemsBox.getChildren().add(card);

      } catch (IOException e) {
        e.printStackTrace();

        showWarning(
            "Unable to display a shopping cart item.");
      }
    }

    updateSummary();
  }

  private void selectAllItems() {
    boolean selected = selectAllCheckBox.isSelected();

    updatingSelection = true;

    try {
      selectAllCheckBox.setIndeterminate(false);

      for (CartItemCardController controller
          : itemControllers) {
        controller.setSelected(selected);
      }
    } finally {
      updatingSelection = false;
    }

    updateSummary();
  }

  private void handleItemSelectionChanged() {
    if (!updatingSelection) {
      updateSummary();
    }
  }

  private void updateSummary() {
    int totalItems = itemControllers.size();

    long selectedCount = itemControllers.stream()
        .filter(CartItemCardController::isSelected)
        .count();

    final long totalAmount = itemControllers.stream()
        .filter(CartItemCardController::isSelected)
        .mapToLong(controller ->
            controller.getItem().winningPrice())
        .sum();

    updatingSelection = true;

    try {
      selectAllCheckBox.setIndeterminate(false);

      selectAllCheckBox.setSelected(
          totalItems > 0
              && selectedCount == totalItems);

      selectAllCheckBox.setIndeterminate(
          selectedCount > 0
              && selectedCount < totalItems);

      selectAllCheckBox.setDisable(totalItems == 0);

      selectAllCheckBox.setText(
          "Select all (" + totalItems
              + (totalItems == 1 ? " item)" : " items)"));

    } finally {
      updatingSelection = false;
    }

    selectedCountLabel.setText(
        selectedCount
            + (selectedCount == 1
            ? " item selected"
            : " items selected"));

    totalAmountLabel.setText(
        NumberFormat.getIntegerInstance(Locale.US)
            .format(totalAmount) + " VND");

    checkoutButton.setDisable(selectedCount == 0);
  }

  private void showEmptyCart() {
    Label title = new Label(
        "Your shopping cart is empty");

    title.getStyleClass().add("cart-empty-title");

    Label description = new Label(
        "Your winning lots will appear here "
            + "once an auction has ended.");

    description.getStyleClass().add(
        "cart-empty-description");

    description.setWrapText(true);
    description.setMaxWidth(420);

    Button browseButton = new Button(
        "EXPLORE AUCTIONS");

    browseButton.getStyleClass().add(
        "profile-outline-button");

    browseButton.setPrefSize(240, 50);

    browseButton.setOnAction(event ->
        openAuctions());

    VBox emptyBox = new VBox(
        16, title, description, browseButton);

    emptyBox.setAlignment(Pos.CENTER);
    emptyBox.setPadding(new Insets(70, 20, 70, 20));
    emptyBox.setMaxWidth(Double.MAX_VALUE);

    cartItemsBox.getChildren().add(emptyBox);
  }

  private void handleCheckout() {
    if (!UserSession.isLoggedIn()) {
      showWarning("Please sign in before checking out.");
      return;
    }

    long selectedCount = itemControllers.stream()
        .filter(CartItemCardController::isSelected)
        .count();

    if (selectedCount == 0) {
      return;
    }

    Alert alert = new Alert(Alert.AlertType.INFORMATION);

    alert.initOwner(
        checkoutButton.getScene().getWindow());

    alert.setTitle("AuctionFlow");
    alert.setHeaderText("Checkout summary");

    alert.setContentText(
        selectedCountLabel.getText()
            + "\nTotal: " + totalAmountLabel.getText()
            + "\n\nPayment is not available yet.");

    alert.showAndWait();
  }

  private void openAuctions() {
    try {
      NavigationManager.navigate(
          "home.fxml",
          "Online Auction - Home");

    } catch (IOException e) {
      showWarning("Unable to open the auctions page.");
    }
  }

  private void showWarning(String message) {
    Alert alert = new Alert(Alert.AlertType.WARNING);

    if (cartItemsBox.getScene() != null
        && cartItemsBox.getScene().getWindow() != null) {
      alert.initOwner(
          cartItemsBox.getScene().getWindow());
    }

    alert.setTitle("AuctionFlow");
    alert.setHeaderText(null);
    alert.setContentText(message);
    alert.showAndWait();
  }
}