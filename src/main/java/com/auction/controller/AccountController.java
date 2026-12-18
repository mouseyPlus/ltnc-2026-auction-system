package com.auction.controller;

import com.auction.ui.session.UserSession;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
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
    editProfileButton.setOnAction(event -> loadProfile());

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
        event -> showUnavailable("Save changes"));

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

    UserSession.setAvatar(image);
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

    Image avatar = UserSession.getAvatar();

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

  private void showUnavailable(String feature) {
    Alert alert = new Alert(Alert.AlertType.INFORMATION);
    alert.setTitle("AuctionFlow");
    alert.setHeaderText(feature);
    alert.setContentText(
        "This feature is not available yet.");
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
