package com.auction.controller;

import com.auction.network.AuctionClient;
import com.auction.ui.model.AuctionSession;
import com.auction.ui.model.CartItem;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketClientManager;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.math.BigInteger;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

/** Controls the authenticated user's winning lots. */
public class ShoppingCartController {
  @FXML private HeaderController headerController;
  @FXML private VBox cartItemsBox;
  @FXML private Label selectedCountLabel;
  @FXML private Label totalAmountLabel;
  private Task<List<LoadedItem>> loading;

  private record LoadedItem(CartItem item, byte[] cover) {}

  @FXML
  private void initialize() {
    headerController.setCurrentPage("shopping-cart.fxml", "Online Auction - Shopping Cart");
    cartItemsBox.sceneProperty().addListener((observable, oldScene, newScene) -> {
      if (newScene == null && loading != null) {
        loading.cancel();
      } else if (newScene != null) {
        loadCartItems();
      }
    });
  }

  private void loadCartItems() {
    if (loading != null) {
      loading.cancel();
    }
    cartItemsBox.getChildren().clear();
    selectedCountLabel.setText("0 winning lots");
    totalAmountLabel.setText("0 VND");
    if (!UserSession.isLoggedIn()) {
      showEmptyCart();
      return;
    }
    final Long userId = UserSession.getUserId();
    cartItemsBox.getChildren().add(new Label("Loading winning lots..."));
    final Task<List<LoadedItem>> task = new Task<>() {
      @Override
      protected List<LoadedItem> call() throws Exception {
        final AuctionClient client = SocketClientManager.getClient();
        final List<AuctionClient.MyWonLot> lots = SocketAuctionService.listMyWonLots(client);
        final Map<Long, String> names = new HashMap<>();
        if (!lots.isEmpty()) {
          try {
            for (AuctionSession session : SocketAuctionService.listAuctionSessions(client)) {
              names.put(session.id(), session.name());
            }
          } catch (IOException | TimeoutException | java.util.concurrent.ExecutionException e) {
            // Session names are optional; retain the actual session identifier.
          }
        }
        final List<LoadedItem> result = new ArrayList<>();
        for (AuctionClient.MyWonLot lot : lots) {
          if (isCancelled()) {
            break;
          }
          final String sessionName = lot.sessionId() == null ? "Standalone auction"
              : names.getOrDefault(lot.sessionId(), "Session #" + lot.sessionId());
          final CartItem item = new CartItem(lot.auctionId(), lot.itemName(), lot.category(),
              sessionName, null, lot.winningAmountVnd());
          byte[] cover = new byte[0];
          try {
            final List<AuctionClient.MediaMetadata> gallery =
                client.getItemMediaGallery(lot.itemId());
            if (!gallery.isEmpty()) {
              final AuctionClient.MediaMetadata media = gallery.stream()
                  .filter(AuctionClient.MediaMetadata::isCover).findFirst()
                  .orElse(gallery.getFirst());
              cover = client.downloadMedia(media).bytes();
            }
          } catch (IOException | TimeoutException e) {
            // A missing cover must not hide a winning lot.
          }
          result.add(new LoadedItem(item, cover));
        }
        return List.copyOf(result);
      }
    };
    loading = task;
    task.setOnSucceeded(event -> {
      if (isCurrent(task, userId)) {
        renderItems(task.getValue());
      }
    });
    task.setOnFailed(event -> {
      if (isCurrent(task, userId)) {
        showLoadError();
      }
    });
    final Thread worker = new Thread(task, "shopping-cart-loader");
    worker.setDaemon(true);
    worker.start();
  }

  private boolean isCurrent(Task<List<LoadedItem>> task, Long userId) {
    return loading == task && cartItemsBox.getScene() != null && UserSession.isLoggedIn()
        && Objects.equals(userId, UserSession.getUserId());
  }

  private void renderItems(List<LoadedItem> items) {
    cartItemsBox.getChildren().clear();
    if (items.isEmpty()) {
      showEmptyCart();
      return;
    }
    BigInteger total = BigInteger.ZERO;
    for (LoadedItem loaded : items) {
      try {
        final FXMLLoader loader = new FXMLLoader(getClass().getResource(
            "/com/auction/fxml/cart-item-card.fxml"));
        final Parent card = loader.load();
        final CartItemCardController controller = loader.getController();
        controller.setItem(loaded.item(), loaded.cover());
        cartItemsBox.getChildren().add(card);
        total = total.add(BigInteger.valueOf(loaded.item().winningPrice()));
      } catch (IOException e) {
        showLoadError();
        return;
      }
    }
    selectedCountLabel.setText(
        items.size() + (items.size() == 1 ? " winning lot" : " winning lots")
    );
    totalAmountLabel.setText(NumberFormat.getIntegerInstance(Locale.US).format(total) + " VND");
  }

  private void showLoadError() {
    cartItemsBox.getChildren().clear();
    selectedCountLabel.setText("Winning lots unavailable");
    totalAmountLabel.setText("—");
    final Button retry = new Button("RETRY");
    retry.getStyleClass().add("profile-outline-button");
    retry.setOnAction(event -> loadCartItems());
    cartItemsBox.getChildren().addAll(new Label("Unable to load winning lots."), retry);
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
