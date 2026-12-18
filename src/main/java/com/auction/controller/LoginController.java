package com.auction.controller;

import com.auction.network.AuctionClient.MediaMetadata;
import com.auction.network.AuctionMessage;
import com.auction.network.AuctionServiceGateway.UserProfile;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.ServerConfig;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketAuthService;
import com.auction.ui.service.SocketClientManager;
import com.auction.ui.session.UserSession;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;

/**
 * Handles user login and navigation from the sign-in screen.
 */
public class LoginController {

  @FXML
  private TextField identifierField;
  @FXML
  private PasswordField passwordField;
  @FXML
  private TextField visiblePasswordField;
  @FXML
  private Label messageLabel;
  @FXML
  private Button togglePasswordButton;
  @FXML
  private Button closeButton;

  @FXML
  private void initialize() {
    visiblePasswordField.textProperty().bindBidirectional(
        passwordField.textProperty()
    );

    visiblePasswordField.setVisible(false);
    visiblePasswordField.setManaged(false);

    passwordField.setVisible(true);
    passwordField.setManaged(true);

    closeButton.setOnAction(event -> handleClose());
  }

  @FXML
  private void handleTogglePassword() {
    boolean show = !visiblePasswordField.isVisible();

    visiblePasswordField.setVisible(show);
    visiblePasswordField.setManaged(show);

    passwordField.setVisible(!show);
    passwordField.setManaged(!show);
  }

  private record LoginResult(UserProfile profile, byte[] avatarBytes) {}

  @FXML
  private void handleLogin(ActionEvent event) {
    String identifier = identifierField.getText().trim();
    String password = passwordField.getText();

    if (identifier.isEmpty() || password.isEmpty()) {
      messageLabel.setText("Please enter your account and password.");
      return;
    }

    final Node source = (Node) event.getSource();
    final Scene scene = source.getScene();
    final Node loginRoot = scene.getRoot();

    source.setDisable(true);
    closeButton.setDisable(true);
    messageLabel.setText("Signing in...");

    Task<LoginResult> loginTask = new Task<>() {
      @Override
      protected LoginResult call() throws Exception {
        try {
          SocketClientManager.connect(ServerConfig.host(), ServerConfig.port());

          AuctionMessage response =
              SocketAuthService.login(identifier, password);

          if (!response.getPayload()
              .get("authenticated").getAsBoolean()) {
            SocketClientManager.disconnect();
            return null;
          }

          UserProfile profile = SocketAuctionService.getCurrentUserProfile();
          byte[] bytes = null;
          var metadata = profile.avatarMetadata();
          if (metadata != null) {
            try {
              bytes = SocketClientManager.getClient().downloadMedia(new MediaMetadata(
                  metadata.mediaId(), 0, false, metadata.contentType(),
                  metadata.sizeBytes(), metadata.sha256())).bytes();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              throw e;
            } catch (Exception e) {
              // A missing avatar must not prevent authentication.
            }
          }
          return new LoginResult(profile, bytes);

        } catch (Exception e) {
          SocketClientManager.disconnect();
          throw e;
        }
      }
    };

    loginTask.setOnSucceeded(result -> {
      source.setDisable(false);
      closeButton.setDisable(false);

      LoginResult loginResult = loginTask.getValue();

      if (scene.getRoot() != loginRoot) {
        SocketClientManager.disconnect();
        return;
      }

      if (loginResult == null) {
        messageLabel.setText("Invalid account or password.");
        return;
      }

      UserSession.login(loginResult.profile());
      if (loginResult.avatarBytes() != null) {
        Image avatar = new Image(new ByteArrayInputStream(loginResult.avatarBytes()));
        if (!avatar.isError()) {
          UserSession.setAvatar(avatar);
        }
      }

      try {
        NavigationManager.completeLogin();
      } catch (IOException e) {
        UserSession.logout();
        SocketClientManager.disconnect();
        messageLabel.setText("Cannot open the requested page.");
      }
    });

    loginTask.setOnFailed(result -> {
      UserSession.logout();
      source.setDisable(false);
      closeButton.setDisable(false);
      messageLabel.setText(
          "Unable to sign in. Please try again.");
    });

    Thread thread = new Thread(loginTask, "auction-login");
    thread.setDaemon(true);
    thread.start();
  }

  @FXML
  private void handleSignUp(ActionEvent event) throws IOException {
    NavigationManager.navigate(
        "signup.fxml", "Online Auction - Sign Up");
  }

  private void handleClose() {
    try {
      NavigationManager.cancelLogin();
    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot return to the previous page.", e);
    }
  }
}
