package com.auction.controller;

import com.auction.network.AuctionMessage;
import com.auction.ui.service.SocketAuthService;
import com.auction.ui.service.SocketClientManager;
import java.io.IOException;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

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

    Task<AuctionMessage> loginTask = new Task<>() {
      @Override
      protected AuctionMessage call() throws Exception {
        String host = System.getProperty(
            "auction.server.host", "127.0.0.1");
        int port = Integer.getInteger(
            "auction.server.port", 8080);

        SocketClientManager.connect(host, port);

        try {
          AuctionMessage response =
              SocketAuthService.login(identifier, password);

          if (!response.getPayload()
              .get("authenticated").getAsBoolean()) {
            SocketClientManager.disconnect();
          }

          return response;
        } catch (Exception e) {
          SocketClientManager.disconnect();
          throw e;
        }
      }
    };

    loginTask.setOnSucceeded(result -> {
      source.setDisable(false);
      closeButton.setDisable(false);

      AuctionMessage response = loginTask.getValue();

      if (scene.getRoot() != loginRoot) {
        SocketClientManager.disconnect();
        return;
      }

      if (!response.getPayload()
          .get("authenticated").getAsBoolean()) {
        messageLabel.setText("Invalid account or password.");
        return;
      }

      String displayName = response.getPayload()
          .get("displayName").getAsString();

      try {
        openHome(scene, displayName);
      } catch (IOException e) {
        SocketClientManager.disconnect();
        messageLabel.setText("Cannot open home page.");
      }
    });

    loginTask.setOnFailed(result -> {
      source.setDisable(false);
      closeButton.setDisable(false);
      messageLabel.setText("Cannot connect to the auction server.");
    });

    Thread thread = new Thread(loginTask, "auction-login");
    thread.setDaemon(true);
    thread.start();
  }

  private void openHome(Scene scene, String username)
      throws IOException {
    FXMLLoader loader = new FXMLLoader(
        getClass().getResource("/com/auction/fxml/home.fxml")
    );

    Stage stage = (Stage) scene.getWindow();

    scene.setRoot(loader.load());

    HomeController controller = loader.getController();
    controller.setUsername(username);

    stage.setTitle("Online Auction - Home");
  }

  @FXML
  private void handleSignUp(ActionEvent event) throws IOException {
    FXMLLoader loader = new FXMLLoader(
        getClass().getResource("/com/auction/fxml/signup.fxml")
    );

    Scene scene = ((Node) event.getSource()).getScene();
    Stage stage = (Stage) scene.getWindow();

    scene.setRoot(loader.load());

    stage.setTitle("Online Auction - Sign Up");
  }

  private void handleClose() {
    try {
      FXMLLoader loader = new FXMLLoader(
          getClass().getResource(
              "/com/auction/fxml/home.fxml"
          )
      );

      Scene scene = closeButton.getScene();
      Stage stage = (Stage) scene.getWindow();

      scene.setRoot(loader.load());

      stage.setTitle("Online Auction - Home");

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot load home.fxml", e
      );
    }
  }
}
