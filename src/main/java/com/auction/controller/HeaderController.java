package com.auction.controller;

import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketClientManager;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.util.Locale;
import java.util.function.Consumer;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.geometry.Side;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.CustomMenuItem;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.stage.Modality;
import javafx.stage.Stage;

/** Controller for the shared application header. */
public class HeaderController {

  @FXML private HBox headerRoot;
  @FXML private Label logoLabel;

  @FXML private Button auctionsButton;
  @FXML private Button sellButton;
  @FXML private Button createSessionButton;

  @FXML private TextField searchField;
  @FXML private Button searchButton;

  @FXML private Button favoritesButton;
  @FXML private Button cartButton;
  @FXML private Button accountButton;

  @FXML private ImageView accountImageView;

  private String currentPage = "home.fxml";
  private String currentTitle = "Online Auction - Home";

  private Image guestAccountImage;

  private ContextMenu accountMenu;

  private final ChangeListener<Image> avatarListener =
      (observable, oldAvatar, newAvatar) ->
          updateAccountAvatar();

  private final ChangeListener<String> displayNameListener =
      (observable, oldName, newName) -> updateAccountAvatar();

  /**
   * Sets the page that contains this header.
   *
   * @param page the current FXML page
   * @param title the current window title
   */
  public void setCurrentPage(String page, String title) {
    currentPage = page;
    currentTitle = title;
  }

  private void navigate(String page, String title) {
    try {
      NavigationManager.navigate(page, title);
    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot open " + page, e);
    }
  }

  private void handleAuctions() {
    if (!"home.fxml".equals(currentPage)) {
      navigate("home.fxml", "Online Auction - Home");
    }
  }

  private void handleSell() {
    if (!UserSession.isLoggedIn()) {
      navigate("sell.fxml", "Online Auction - Sell");
      return;
    }

    if ("my-selling.fxml".equals(currentPage)) {
      return;
    }

    sellButton.setDisable(true);

    long userId = UserSession.getUserId();

    Task<Boolean> task = new Task<>() {

      @Override
      protected Boolean call() throws Exception {
        return !SocketAuctionService.listMySelling().isEmpty();
      }
    };

    task.setOnSucceeded(event -> {
      sellButton.setDisable(false);

      if (headerRoot.getScene() == null
          || !UserSession.isLoggedIn()
          || UserSession.getUserId() != userId) {
        return;
      }

      if (task.getValue()) {
        navigate(
            "my-selling.fxml",
            "Online Auction - My Selling");
      } else {
        navigate(
            "sell.fxml",
            "Online Auction - Sell");
      }
    });

    task.setOnFailed(event -> {
      sellButton.setDisable(false);

      if (headerRoot.getScene() == null) {
        return;
      }

      Alert alert = new Alert(Alert.AlertType.WARNING);
      alert.setTitle("AuctionFlow");
      alert.setHeaderText(null);
      alert.setContentText(
          "Unable to load your selling information. Please try again.");
      alert.showAndWait();
    });

    Thread thread = new Thread(task, "check-selling-inventory");
    thread.setDaemon(true);
    thread.start();
  }

  private void openCreateSession() {
    if (!UserSession.isLoggedIn() || !UserSession.hasRole("ADMIN")) {
      return;
    }
    try {
      final FXMLLoader loader = new FXMLLoader(getClass().getResource(
          "/com/auction/fxml/create-session.fxml"));
      final Parent root = loader.load();
      final Stage dialog = new Stage();
      dialog.initOwner(headerRoot.getScene().getWindow());
      dialog.initModality(Modality.WINDOW_MODAL);
      dialog.setTitle("Create Auction Session");
      dialog.setScene(new Scene(root));
      dialog.showAndWait();
    } catch (IOException e) {
      final Alert alert = new Alert(Alert.AlertType.ERROR);
      alert.setContentText("Unable to open Create Session.");
      alert.showAndWait();
    }
  }

  private void handleAccount() {
    if (UserSession.isLoggedIn()) {
      if (accountMenu != null && accountMenu.isShowing()) {
        accountMenu.hide();
        return;
      }

      createAccountMenu();

      accountMenu.show(
          accountButton,
          Side.BOTTOM,
          0,
          8);

      accountMenu.setX(
          accountButton.localToScreen(
              accountButton.getBoundsInLocal()).getMaxX()
              - accountMenu.getWidth());

      return;
    }

    try {
      NavigationManager.navigateProtected(
          currentPage,
          currentTitle,
          currentPage,
          currentTitle);
    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot open Sign In.", e);
    }
  }

  @FXML
  private void initialize() {
    auctionsButton.setOnAction(event -> handleAuctions());
    sellButton.setOnAction(event -> handleSell());
    createSessionButton.visibleProperty().bind(
        Bindings.createBooleanBinding(
            () -> UserSession.isLoggedIn() && UserSession.hasRole("ADMIN"),
            UserSession.loggedInProperty(), UserSession.profileProperty()));
    createSessionButton.managedProperty().bind(createSessionButton.visibleProperty());
    createSessionButton.setOnAction(event -> openCreateSession());
    accountButton.setOnAction(event -> handleAccount());

    guestAccountImage = accountImageView.getImage();

    updateAccountAvatar();

    headerRoot.sceneProperty().addListener(
        (observable, oldScene, newScene) -> {
          if (oldScene != null) {
            UserSession.avatarProperty()
                .removeListener(avatarListener);
            UserSession.displayNameProperty().removeListener(displayNameListener);
          }

          if (newScene != null) {
            UserSession.avatarProperty()
                .addListener(avatarListener);
            UserSession.displayNameProperty().addListener(displayNameListener);

            updateAccountAvatar();
          }
        });

    cartButton.setOnAction(
        event -> handleShoppingCart());

    favoritesButton.setOnAction(
        event -> handleFavorites());

    searchButton.setOnAction(event -> handleSearch());

    searchField.setOnAction(event -> handleSearch());

    searchField.textProperty().addListener(
        (observable, oldValue, newValue) -> {
          if (newValue.isBlank() && searchHandler != null) {
            searchHandler.accept("");
          }
        });
  }

  private void updateAccountAvatar() {
    if (!UserSession.isLoggedIn()) {
      accountImageView.setImage(guestAccountImage);
      accountImageView.setViewport(null);
      accountImageView.setFitWidth(24);
      accountImageView.setFitHeight(24);
      accountImageView.setPreserveRatio(true);
      accountImageView.setClip(null);
      accountButton.setGraphic(accountImageView);
      return;
    }

    Image avatar = UserSession.getAvatar();

    if (avatar != null) {
      double cropSize = Math.min(
          avatar.getWidth(), avatar.getHeight());

      accountImageView.setImage(avatar);

      accountImageView.setViewport(new Rectangle2D(
          (avatar.getWidth() - cropSize) / 2,
          (avatar.getHeight() - cropSize) / 2,
          cropSize,
          cropSize));

      accountImageView.setFitWidth(36);
      accountImageView.setFitHeight(36);
      accountImageView.setPreserveRatio(true);
      accountImageView.setSmooth(true);

      accountImageView.setClip(
          new Circle(18, 18, 18));

      accountButton.setGraphic(accountImageView);
      return;
    }

    accountButton.setGraphic(createDefaultAvatar());
  }

  private StackPane createDefaultAvatar() {
    String displayName = UserSession.getDisplayName();

    String initial = displayName == null || displayName.isBlank()
        ? "U"
        : displayName.strip().substring(0, 1)
        .toUpperCase(Locale.ROOT);

    Circle background = new Circle(18);
    background.setStyle("-fx-fill: #142B50;");

    Label initialLabel = new Label(initial);
    initialLabel.setStyle(
        "-fx-font-family: 'Inter 18pt SemiBold';"
            + "-fx-font-size: 16px;"
            + "-fx-text-fill: white;");

    StackPane avatarPane = new StackPane(
        background, initialLabel);

    avatarPane.setAlignment(Pos.CENTER);
    avatarPane.setMinSize(36, 36);
    avatarPane.setPrefSize(36, 36);
    avatarPane.setMaxSize(36, 36);

    return avatarPane;
  }

  private void createAccountMenu() {
    accountMenu = new ContextMenu();
    accountMenu.getStyleClass().add("account-menu");

    Label nameLabel = new Label(UserSession.getDisplayName());
    nameLabel.getStyleClass().add("account-menu-name");

    Label subtitleLabel = new Label("My account");
    subtitleLabel.getStyleClass().add("account-menu-subtitle");

    VBox accountInfo = new VBox(4, nameLabel, subtitleLabel);
    accountInfo.getStyleClass().add("account-menu-info");

    CustomMenuItem accountInfoItem =
        new CustomMenuItem(accountInfo, false);

    accountMenu.getItems().addAll(
        accountInfoItem,
        new SeparatorMenuItem(),
        createAccountMenuItem("Edit your profile"),
        createAccountMenuItem("My selling"),
        createAccountMenuItem("My favorites"),
        createAccountMenuItem("Shopping cart"),
        new SeparatorMenuItem(),
        createSignOutMenuItem());
  }

  private MenuItem createAccountMenuItem(String text) {
    MenuItem item = new MenuItem(text);

    item.setOnAction(event -> {
      switch (text) {
        case "Edit your profile" -> openProfile();
        case "My selling" -> openMySelling();
        case "My favorites" -> openFavorites();
        case "Shopping cart" -> openShoppingCart();
        default -> {
        }
      }
    });

    return item;
  }

  private MenuItem createSignOutMenuItem() {
    MenuItem item = new MenuItem("Sign out");
    item.setOnAction(event -> handleSignOut());
    return item;
  }

  /** Signs out the current user and returns to Home. */
  public void handleSignOut() {
    if (accountMenu != null) {
      accountMenu.hide();
      accountMenu = null;
    }

    SocketClientManager.disconnect();
    UserSession.logout();
    NavigationManager.clearPendingNavigation();

    navigate("home.fxml", "Online Auction - Home");
  }

  /** Opens the current user's profile. */
  public void openProfile() {
    if (!"account.fxml".equals(currentPage)) {
      navigate("account.fxml", "Online Auction - My Account");
    }
  }

  /**
   * Opens the appropriate selling page.
   */
  public void openMySelling() {
    handleSell();
  }

  /** Opens the favorites action. */
  public void openFavorites() {
    favoritesButton.fire();
  }

  /**
   * Opens the shopping cart page.
   */
  public void openShoppingCart() {
    handleShoppingCart();
  }

  private void handleShoppingCart() {
    try {
      NavigationManager.navigateProtected(
          "shopping-cart.fxml",
          "Online Auction - Shopping Cart",
          currentPage,
          currentTitle);

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot open shopping cart.", e);
    }
  }

  private void handleFavorites() {
    if ("my-favorites.fxml".equals(currentPage)
        && UserSession.isLoggedIn()) {
      return;
    }

    try {
      NavigationManager.navigateProtected(
          "my-favorites.fxml",
          "Online Auction - My Favorites",
          currentPage,
          currentTitle);

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot open My Favorites.", e);
    }
  }

  private Consumer<String> searchHandler;

  public void setSearchHandler(Consumer<String> handler) {
    this.searchHandler = handler;
  }

  private void handleSearch() {
    String keyword = searchField.getText().strip();

    if (searchHandler != null) {
      searchHandler.accept(keyword);
      return;
    }

    try {
      NavigationManager.clearHistory();

      NavigationManager.<HomeController>navigate(
          "home.fxml",
          "Online Auction - Home",
          controller -> controller.applySearch(keyword));

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot open search results.", e);
    }
  }

  /** Updates the text displayed in the search field. */
  public void setSearchText(String keyword) {
    if (!searchField.getText().equals(keyword)) {
      searchField.setText(keyword);
    }
  }
}
