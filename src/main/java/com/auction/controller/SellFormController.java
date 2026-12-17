package com.auction.controller;

import com.auction.ui.model.AuctionSession;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.MockSellingService;
import com.auction.ui.session.UserSession;
import java.io.File;
import java.io.IOException;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.Image;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

/** Controller for the selling submission form. */
public class SellFormController {

  private static final Color NAVY = Color.web("#142B50");
  private static final Color GRAY = Color.web("#888888");
  private static final Color BORDER = Color.web("#BDBDBD");

  @FXML private Button closeButton;
  @FXML private Button saveDraftButton;
  @FXML private Button backButton;
  @FXML private Button continueButton;

  @FXML private ScrollPane stepScrollPane;
  @FXML private VBox stepContentBox;

  @FXML private Circle step1Circle;
  @FXML private Label step1Number;
  @FXML private Label step1Label;
  @FXML private Region step1Line;

  @FXML private Circle step2Circle;
  @FXML private Label step2Number;
  @FXML private Label step2Label;
  @FXML private Region step2Line;

  @FXML private Circle step3Circle;
  @FXML private Label step3Number;
  @FXML private Label step3Label;
  @FXML private Region step3Line;

  @FXML private Circle step4Circle;
  @FXML private Label step4Number;
  @FXML private Label step4Label;

  private int currentStep = 1;

  private Parent typeContent;
  private Parent detailsContent;
  private Parent auctionContent;

  private SellTypeController sellTypeController;
  private SellDetailsController sellDetailsController;
  private SellAuctionController sellAuctionController;

  private Parent reviewContent;
  private SellReviewController reviewController;

  @FXML
  private void initialize() throws IOException {
    loadTypeStep();
    loadDetailsStep();

    showStep(1);

    backButton.setOnAction(event -> handleBack());
    continueButton.setOnAction(event -> handleContinue());

    FXMLLoader auctionLoader = new FXMLLoader(
        getClass().getResource(
            "/com/auction/fxml/sell-auction.fxml"));

    auctionContent = auctionLoader.load();
    sellAuctionController = auctionLoader.getController();

    loadReviewStep();
  }

  private void loadTypeStep() throws IOException {
    FXMLLoader loader = new FXMLLoader(
        getClass().getResource(
            "/com/auction/fxml/sell-type.fxml"));

    typeContent = loader.load();
    sellTypeController = loader.getController();
  }

  private void loadDetailsStep() throws IOException {
    FXMLLoader loader = new FXMLLoader(
        getClass().getResource(
            "/com/auction/fxml/sell-details.fxml"));

    detailsContent = loader.load();
    sellDetailsController = loader.getController();
  }

  private void showStep(int step) {

    switch (step) {
      case 1 -> stepContentBox.getChildren()
          .setAll(typeContent);

      case 2 -> {
        sellDetailsController.setCategory(
            sellTypeController.getCategory());

        stepContentBox.getChildren()
            .setAll(detailsContent);
      }

      case 3 -> {
        sellAuctionController.setCategory(
            sellTypeController.getCategory());

        stepContentBox.getChildren().setAll(auctionContent);
      }

      case 4 -> {
        reviewController.setReviewData(
            sellTypeController,
            sellDetailsController,
            sellAuctionController.getSelectedSession());

        stepContentBox.getChildren().setAll(reviewContent);
      }

      default -> throw new IllegalArgumentException(
          "Unsupported step: " + step);
    }
    currentStep = step;

    continueButton.setText(
        step == 4 ? "SUBMIT LOT" : "CONTINUE →");

    backButton.setDisable(currentStep == 1);

    updateProgressStepper();

    Platform.runLater(() -> stepScrollPane.setVvalue(0));
  }

  private void handleContinue() {
    switch (currentStep) {
      case 1 -> {
        if (!sellTypeController.isValid()) {
          showWarning(
              "Please select an item category.");
          return;
        }

        showStep(2);
      }

      case 2 -> {
        if (!sellDetailsController.isValid()) {
          showWarning(
              "Please complete all required fields "
                  + "and upload at least 3 photographs.");
          return;
        }

        showStep(3);
      }

      case 3 -> {
        if (!sellAuctionController.isValid()) {
          showWarning("Please select an auction session.");
          return;
        }

        showStep(4);
      }

      case 4 -> {
        if (!UserSession.isLoggedIn()) {
          showWarning(
              "Please sign in before submitting your lot.");
          return;
        }

        String error = reviewController.getValidationError();

        if (error != null) {
          showWarning(error);
          return;
        }

        submitMockLot();
      }

      default -> {
        // Additional steps will be implemented later.
      }
    }
  }

  private void submitMockLot() {
    if (!sellTypeController.isValid()
        || !sellDetailsController.isValid()
        || !sellAuctionController.isValid()) {
      showWarning("Please review your submission details.");
      return;
    }

    final String category = sellTypeController.getCategory();

    final String itemName = sellDetailsController.getItemName();

    final long startingPrice =
        sellDetailsController.getStartingPrice();

    final AuctionSession session =
        sellAuctionController.getSelectedSession();

    File coverPhoto = sellDetailsController.getCoverPhoto();

    if (coverPhoto == null || !coverPhoto.isFile()) {
      showWarning("Please select a valid cover photograph.");
      return;
    }

    String imagePath = coverPhoto.toURI().toString();

    Image coverImage = new Image(
        imagePath, 1024, 1024, true, true);

    if (coverImage.isError()) {
      showWarning("Unable to load the cover photograph.");
      return;
    }

    long userId = UserSession.getUserId();

    continueButton.setDisable(true);

    try {
      NavigationManager
          .<SubmissionSuccessController>navigate(
              "submission-success.fxml",
              "Online Auction - Submission Successful",
              controller -> {
                controller.setSubmissionData(
                    category,
                    itemName,
                    session.name(),
                    startingPrice,
                    coverImage);

                MockSellingService.submitItem(
                    userId,
                    itemName,
                    category,
                    session.name(),
                    imagePath,
                    startingPrice);
              });

    } catch (IOException e) {
      e.printStackTrace();
      continueButton.setDisable(false);
      showWarning("Unable to complete the submission.");
    }
  }

  private void handleBack() {
    if (currentStep > 1) {
      showStep(currentStep - 1);
    }
  }

  private void updateProgressStepper() {
    updateStep(
        1, step1Circle, step1Number, step1Label);

    updateStep(
        2, step2Circle, step2Number, step2Label);

    updateStep(
        3, step3Circle, step3Number, step3Label);

    updateStep(
        4, step4Circle, step4Number, step4Label);

    updateLine(step1Line, currentStep > 1);
    updateLine(step2Line, currentStep > 2);
    updateLine(step3Line, currentStep > 3);
  }

  private void updateStep(
      int step,
      Circle circle,
      Label number,
      Label label) {

    boolean completed = step < currentStep;
    boolean active = step == currentStep;

    if (completed || active) {
      circle.setFill(NAVY);
      circle.setStroke(NAVY);

      number.setTextFill(Color.WHITE);
      label.setTextFill(NAVY);

      number.setText(
          completed ? "✓" : String.valueOf(step));
    } else {
      circle.setFill(Color.WHITE);
      circle.setStroke(BORDER);

      number.setTextFill(GRAY);
      label.setTextFill(GRAY);

      number.setText(String.valueOf(step));
    }
  }

  private void updateLine(
      Region line, boolean completed) {

    String color = completed ? "#142B50" : "#D6D2C9";

    line.setStyle("-fx-background-color: " + color + ";");
  }

  private void showWarning(String message) {
    showAlert(Alert.AlertType.WARNING, message);
  }

  private void showAlert(
      Alert.AlertType type, String message) {

    Alert alert = new Alert(type);
    alert.initOwner(stepContentBox.getScene().getWindow());
    alert.setTitle("AuctionFlow");
    alert.setHeaderText(null);
    alert.setContentText(message);
    alert.showAndWait();
  }

  @FXML
  private void handleClose(ActionEvent event)
      throws IOException {

    boolean hasSubmissions =
        UserSession.isLoggedIn()
            && MockSellingService.hasItems(
            UserSession.getUserId());

    if (hasSubmissions) {
      NavigationManager.navigate(
          "my-selling.fxml",
          "Online Auction - My Selling");
    } else {
      NavigationManager.navigate(
          "sell.fxml",
          "Online Auction - Sell");
    }
  }

  private void loadReviewStep() throws IOException {
    FXMLLoader loader = new FXMLLoader(
        getClass().getResource(
            "/com/auction/fxml/sell-review.fxml"));

    reviewContent = loader.load();
    reviewController = loader.getController();

    reviewController.setNavigationActions(
        () -> showStep(1),
        () -> showStep(2),
        () -> showStep(3));
  }
}