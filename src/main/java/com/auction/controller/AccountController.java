package com.auction.controller;

import com.auction.network.AuctionClient;
import com.auction.network.AuctionServiceGateway.UserProfile;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketClientManager;
import com.auction.ui.session.UserSession;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Rectangle2D;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Circle;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;

/** Controller for the user account page. */
public class AccountController {

  @FXML private HeaderController headerController;

  @FXML private StackPane sidebarAvatarPane;
  @FXML private StackPane profileAvatarPane;

  @FXML private Label sidebarAvatarLabel;
  @FXML private Label sidebarDisplayNameLabel;
  @FXML private Label sidebarUsernameLabel;
  @FXML private Label profileAvatarLabel;

  @FXML private TextField displayNameField;
  @FXML private TextField usernameField;
  @FXML private TextField emailField;
  @FXML private TextField phoneField;

  @FXML private Button editProfileButton;
  @FXML private Button mySellingButton;
  @FXML private Button myFavoritesButton;
  @FXML private Button shoppingCartButton;
  @FXML private Button signOutButton;

  @FXML private Button changePhotoButton;
  @FXML private Button saveChangesButton;
  @FXML private Hyperlink changePasswordLink;

  private Path pendingAvatarFile;
  private Image pendingAvatarImage;

  @FXML
  private void initialize() {
    headerController.setCurrentPage(
        "account.fxml", "Online Auction - My Account");

    loadProfile();
    setupActions();
  }

  private void loadProfile() {
    String displayName = UserSession.getDisplayName();
    String username = UserSession.getUsername();

    displayNameField.setText(displayName);
    usernameField.setText(username);
    emailField.setText(UserSession.getEmail());
    phoneField.setText(UserSession.getPhone());

    sidebarDisplayNameLabel.setText(displayName);
    sidebarUsernameLabel.setText("@" + username);

    String initial = displayName == null || displayName.isBlank()
        ? "U"
        : displayName.strip().substring(0, 1)
        .toUpperCase(Locale.ROOT);

    sidebarAvatarLabel.setText(initial);
    profileAvatarLabel.setText(initial);

    updateProfileAvatars();
  }

  private void setupActions() {
    editProfileButton.setOnAction(event -> {
      pendingAvatarFile = null;
      pendingAvatarImage = null;
      loadProfile();
    });

    mySellingButton.setOnAction(
        event -> headerController.openMySelling());

    myFavoritesButton.setOnAction(
        event -> headerController.openFavorites());

    shoppingCartButton.setOnAction(
        event -> headerController.openShoppingCart());

    signOutButton.setOnAction(
        event -> headerController.handleSignOut());

    changePhotoButton.setOnAction(
        event -> handleChangePhoto());

    saveChangesButton.setOnAction(
        event -> saveChanges());

    changePasswordLink.setOnAction(
        event -> openChangePassword());
  }

  private void handleChangePhoto() {
    FileChooser fileChooser = new FileChooser();
    fileChooser.setTitle("Choose your profile photo");

    fileChooser.getExtensionFilters().add(
        new FileChooser.ExtensionFilter(
            "Image files", "*.jpg", "*.jpeg", "*.png"));

    File file = fileChooser.showOpenDialog(
        changePhotoButton.getScene().getWindow());

    if (file == null) {
      return;
    }

    if (file.length() > 10L * 1024 * 1024) {
      showMessage(Alert.AlertType.WARNING, "Image too large", "Choose an image up to 10 MB.");
      return;
    }
    Image image = new Image(
        file.toURI().toString(), 1024, 1024, true, true);

    if (image.isError()
        || image.getWidth() <= 0
        || image.getHeight() <= 0) {
      Alert alert = new Alert(Alert.AlertType.ERROR);
      alert.setTitle("AuctionFlow");
      alert.setHeaderText("Invalid image");
      alert.setContentText("Please choose a valid JPG or PNG image.");
      alert.showAndWait();
      return;
    }

    pendingAvatarFile = file.toPath();
    pendingAvatarImage = image;
    updateProfileAvatars();
  }

  private void updateProfileAvatars() {
    updateAvatarPane(
        sidebarAvatarPane, sidebarAvatarLabel, 100);

    updateAvatarPane(
        profileAvatarPane, profileAvatarLabel, 110);
  }

  private void updateAvatarPane(
      StackPane pane, Label initialLabel, double size) {

    pane.getChildren().removeIf(
        node -> node instanceof ImageView);

    Image avatar = pendingAvatarImage == null
        ? UserSession.getAvatar() : pendingAvatarImage;

    initialLabel.setVisible(avatar == null);

    if (avatar == null) {
      return;
    }

    double cropSize = Math.min(
        avatar.getWidth(), avatar.getHeight());

    ImageView imageView = new ImageView(avatar);

    imageView.setViewport(new Rectangle2D(
        (avatar.getWidth() - cropSize) / 2,
        (avatar.getHeight() - cropSize) / 2,
        cropSize,
        cropSize));

    imageView.setFitWidth(size);
    imageView.setFitHeight(size);
    imageView.setPreserveRatio(true);
    imageView.setSmooth(true);
    imageView.setMouseTransparent(true);

    imageView.setClip(
        new Circle(size / 2, size / 2, size / 2));

    pane.getChildren().add(imageView);
  }

  private record SaveResult(UserProfile profile, boolean avatarSaved, boolean failed) {}

  private void saveChanges() {
    if (!UserSession.isLoggedIn()) {
      return;
    }
    String name = displayNameField.getText().strip();
    String username = usernameField.getText().strip();
    String email = emailField.getText().strip();
    String phone = phoneField.getText().strip();
    if (name.isBlank() || !username.matches("[a-zA-Z0-9._]+")
        || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
        || !phone.matches("[0-9]{1,11}")) {
      showMessage(Alert.AlertType.WARNING, "Invalid profile",
          "Check your name, username, email and phone number.");
      return;
    }
    UserProfile original = UserSession.getProfile();
    Path photo = pendingAvatarFile;
    final Image preview = pendingAvatarImage;
    boolean profileChanged = !Objects.equals(name, original.displayName())
        || !Objects.equals(email, original.email())
        || !Objects.equals(phone, original.phone());
    boolean usernameChanged = !Objects.equals(username, original.username());
    if (!profileChanged && !usernameChanged && photo == null) {
      showMessage(Alert.AlertType.INFORMATION, "No changes", "Your profile is up to date.");
      return;
    }
    AuctionClient client;
    try {
      client = SocketClientManager.getClient();
    } catch (Exception exception) {
      showMessage(Alert.AlertType.ERROR, "Not connected", "Please sign in again.");
      return;
    }
    Parent root = saveChangesButton.getScene().getRoot();
    root.setDisable(true);
    Task<SaveResult> task = new Task<>() {
      @Override
      protected SaveResult call() {
        UserProfile updated = original;
        boolean avatarSaved = false;
        try {
          if (profileChanged) {
            updated = SocketAuctionService.updateCurrentUserProfile(client, name, email, phone);
          }
          if (usernameChanged) {
            updated = SocketAuctionService.changeUsername(client, username);
          }
          if (photo != null) {
            updated = SocketAuctionService.updateAvatar(client, photo);
            avatarSaved = true;
          }
          return new SaveResult(updated, avatarSaved, false);
        } catch (Exception exception) {
          try {
            updated = SocketAuctionService.getCurrentUserProfile(client);
          } catch (Exception refreshException) {
            // Retain the last confirmed profile if refreshing fails.
          }
          return new SaveResult(updated, avatarSaved, true);
        }
      }
    };
    task.setOnSucceeded(event -> {
      root.setDisable(false);
      if (!UserSession.isLoggedIn()
          || !Objects.equals(UserSession.getUserId(), original.userId())
          || saveChangesButton.getScene() == null) {
        return;
      }
      SaveResult result = task.getValue();
      UserSession.updateProfile(result.profile());
      if (result.avatarSaved()) {
        UserSession.setAvatar(preview);
        pendingAvatarFile = null;
        pendingAvatarImage = null;
      }
      loadProfile();
      if (result.failed()) {
        showMessage(Alert.AlertType.WARNING, "Save incomplete",
            "Some changes may have been saved. Check your profile before retrying.");
      } else {
        showMessage(Alert.AlertType.INFORMATION, "Profile saved", "Your changes have been saved.");
      }
    });
    task.setOnFailed(event -> {
      root.setDisable(false);
      showMessage(Alert.AlertType.ERROR, "Save failed", "Please check your connection.");
    });
    Thread thread = new Thread(task, "save-account-profile");
    thread.setDaemon(true);
    thread.start();
  }

  private void showMessage(Alert.AlertType type, String title, String message) {
    Alert alert = new Alert(type);
    alert.setTitle("AuctionFlow");
    alert.setHeaderText(title);
    alert.setContentText(message);
    if (saveChangesButton.getScene() != null) {
      alert.initOwner(saveChangesButton.getScene().getWindow());
    }
    alert.showAndWait();
  }

  private void openChangePassword() {
    try {
      FXMLLoader loader = new FXMLLoader(
          getClass().getResource(
              "/com/auction/fxml/change-password.fxml"));

      Parent root = loader.load();

      Stage dialog = new Stage();

      dialog.initOwner(
          changePasswordLink.getScene().getWindow());

      dialog.initModality(Modality.WINDOW_MODAL);
      dialog.setTitle("Change password");
      dialog.setResizable(false);
      dialog.setScene(new Scene(root));
      dialog.showAndWait();

    } catch (IOException exception) {
      exception.printStackTrace();
    }
  }
}
