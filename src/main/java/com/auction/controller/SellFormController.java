package com.auction.controller;

import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.auction.network.AuctionServiceGateway;
import com.auction.ui.model.AuctionSession;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketClientManager;
import com.auction.ui.session.UserSession;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javafx.application.Platform;
import javafx.concurrent.Task;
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
  private final ListingSubmissionLifecycle submissionLifecycle =
      new ListingSubmissionLifecycle();
  private SocketAuctionService.PendingSubmission pendingSubmission;
  private String pendingSessionName;
  private SocketAuctionService.PendingListing pendingListing;
  private final Map<Integer, Long> uploadedMediaIds = new ConcurrentHashMap<>();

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
    if (submissionLifecycle.isClosed()) {
      return;
    }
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

        if (pendingSubmission != null || pendingListing != null) {
          submitListing();
          return;
        }

        String error = reviewController.getValidationError();

        if (error != null) {
          showWarning(error);
          return;
        }

        submitListing();
      }

      default -> {
        // Additional steps will be implemented later.
      }
    }
  }

  private void submitListing() {
    if (submissionLifecycle.isClosed() || submissionLifecycle.isBusy()) {
      return;
    }
    if (pendingListing != null) {
      submitPendingListing();
      return;
    }

    if (pendingSubmission == null) {
      AuctionSession session = sellAuctionController.getSelectedSession();
      if (session == null) {
        showWarning("Please select an auction session.");
        return;
      }

      String category = switch (sellTypeController.getCategory()) {
        case "Art" -> "ART";
        case "Jewelry" -> "JEWELRY";
        case "Vehicles" -> "VEHICLE";
        default -> "";
      };
      if (category.isEmpty()) {
        showWarning("Please select an item category.");
        return;
      }

      String itemName = sellDetailsController.getItemName();
      String description = sellDetailsController.getDescription();
      String location = sellDetailsController.getLocation();
      List<File> photos = sellDetailsController.getUploadedPhotos();
      File coverPhoto = sellDetailsController.getCoverPhoto();
      int coverPhotoIndex = photos.indexOf(coverPhoto);
      if (coverPhotoIndex < 0) {
        showWarning("Please select a cover photo.");
        return;
      }
      long startingPrice = sellDetailsController.getStartingPrice();

      ItemDetails details = new ItemDetails(
          blankToNull(sellTypeController.getCategoryDetail()),
          blankToNull(sellDetailsController.getSignature()),
          blankToNull(sellDetailsController.getProvenance()),
          blankToNull(sellDetailsController.getCondition()));
      ListingContact contact = new ListingContact(
          reviewController.getFullName(),
          reviewController.getEmail(),
          reviewController.getCountryCode(),
          reviewController.getPhone());

      pendingSessionName = session.name();
      pendingSubmission = new SocketAuctionService.PendingSubmission(
          UUID.randomUUID().toString(),
          itemName,
          blankToNull(description),
          category,
          blankToNull(location),
          startingPrice,
          session.startTimeUtc(),
          session.endTimeUtc(),
          session.id(),
          details,
          contact,
          photos,
          coverPhotoIndex);
      uploadedMediaIds.clear();
    }

    uploadPendingSubmission();
  }

  private void uploadPendingSubmission() {
    SocketAuctionService.PendingSubmission snapshot = pendingSubmission;
    Task<SocketAuctionService.PendingListing> task = new Task<>() {
      @Override
      protected SocketAuctionService.PendingListing call() throws Exception {
        return SocketAuctionService.uploadGallery(
            SocketClientManager.getClient(), snapshot, uploadedMediaIds);
      }
    };
    long generation = submissionLifecycle.beginUpload(task);
    updateSubmissionControls();

    task.setOnSucceeded(event -> submissionLifecycle.runIfActive(generation, () -> {
      if (!submissionLifecycle.finish(generation)) {
        return;
      }
      pendingListing = task.getValue();
      submitPendingListing();
    }));

    task.setOnFailed(event -> submissionLifecycle.runIfActive(generation, () -> {
      submissionLifecycle.finish(generation);
      updateSubmissionControls();
      showSubmissionFailure(task.getException());
    }));

    startWorker(task, "sell-listing-upload");
  }

  private void submitPendingListing() {
    SocketAuctionService.PendingListing snapshot = pendingListing;
    Task<AuctionServiceGateway.ListingSnapshot> task = new Task<>() {
      @Override
      protected AuctionServiceGateway.ListingSnapshot call() throws Exception {
        return SocketAuctionService.createListing(
            SocketClientManager.getClient(), snapshot);
      }
    };
    long generation = submissionLifecycle.beginSubmit(task);
    updateSubmissionControls();

    task.setOnSucceeded(event -> submissionLifecycle.runIfActive(generation, () -> {
      submissionLifecycle.finish(generation);
      SocketAuctionService.PendingSubmission submitted = pendingSubmission;
      String sessionName = pendingSessionName;
      clearPendingSubmission();
      updateSubmissionControls();
      AuctionServiceGateway.ListingSnapshot result = task.getValue();
      try {
        Image coverImage = new Image(
            submitted.photos().get(submitted.coverPhotoIndex()).toURI().toString(),
            1024, 1024, true, true);
        NavigationManager.<SubmissionSuccessController>navigate(
            "submission-success.fxml",
            "Online Auction - Submission Successful",
            controller -> controller.setSubmissionData(
                submitted.category(), submitted.name(), sessionName,
                submitted.startingPrice(), coverImage));
        submissionLifecycle.close();
      } catch (IOException | RuntimeException navigationFailure) {
        showInformation("Listing submitted successfully! Auction #"
            + result.auction().auctionId() + ". Unable to open confirmation page.");
        continueButton.setDisable(true);
        backButton.setDisable(true);
      }
    }));

    task.setOnFailed(event -> submissionLifecycle.runIfActive(generation, () -> {
      submissionLifecycle.finish(generation);
      updateSubmissionControls();
      showSubmissionFailure(task.getException());
    }));

    startWorker(task, "sell-listing-submit");
  }

  private void clearPendingSubmission() {
    pendingSubmission = null;
    pendingSessionName = null;
    pendingListing = null;
    uploadedMediaIds.clear();
  }

  private void showSubmissionFailure(Throwable failure) {
    String message = failure == null || failure.getMessage() == null
        ? "Unable to submit listing."
        : failure.getMessage();
    showWarning(message);
  }

  private static void startWorker(Task<?> task, String name) {
    Thread worker = new Thread(task, name);
    worker.setDaemon(true);
    worker.start();
  }

  private void updateSubmissionControls() {
    boolean busy = submissionLifecycle.isBusy();
    continueButton.setDisable(busy);
    backButton.setDisable(busy || currentStep == 1);
    continueButton.setText(
        busy ? "SUBMITTING..." : (currentStep == 4 ? "SUBMIT LOT" : "CONTINUE →"));
    closeButton.setDisable(!submissionLifecycle.canClose());
  }

  private static String blankToNull(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    return value.trim();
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

  private void showInformation(String message) {
    showAlert(Alert.AlertType.INFORMATION, message);
  }

  private void showAlert(
      Alert.AlertType type, String message) {
    if (submissionLifecycle.isClosed()
        || stepContentBox == null
        || stepContentBox.getScene() == null
        || stepContentBox.getScene().getWindow() == null) {
      return;
    }
    Alert alert = new Alert(type);
    alert.initOwner(stepContentBox.getScene().getWindow());
    alert.setTitle("AuctionFlow");
    alert.setHeaderText(null);
    alert.setContentText(message);
    alert.showAndWait();
  }

  @FXML
  private void handleClose(ActionEvent event) throws IOException {
    if (!submissionLifecycle.close()) {
      return;
    }
    clearPendingSubmission();
    NavigationManager.navigate(
        "sell.fxml", "Online Auction - Sell");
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