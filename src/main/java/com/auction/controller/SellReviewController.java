package com.auction.controller;

import com.auction.ui.model.AuctionSession;
import java.io.File;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.TilePane;
import javafx.scene.layout.VBox;

/**
 * Controls the final review of a lot submission.
 */
public class SellReviewController {

  private static final ZoneId ZONE =
      ZoneId.systemDefault();

  private static final DateTimeFormatter DATE_FORMAT =
      DateTimeFormatter.ofPattern(
              "dd MMMM yyyy · h:mm a", Locale.ENGLISH)
          .withZone(ZONE);

  private static final DateTimeFormatter DEADLINE_FORMAT =
      DateTimeFormatter.ofPattern(
              "dd MMMM yyyy, h:mm a", Locale.ENGLISH)
          .withZone(ZONE);

  // Item overview
  @FXML private Hyperlink editDetailsLink;
  @FXML private Hyperlink editCategoryLink;

  // Photo gallery
  @FXML private ImageView reviewCoverImageView;
  @FXML private TilePane reviewPhotoPane;
  @FXML private Label reviewPhotoCountLabel;

  // Item information
  @FXML private Label reviewCategoryLabel;
  @FXML private Label reviewItemNameLabel;
  @FXML private VBox reviewCategoryDetailBox;
  @FXML private Label reviewCategoryDetailLabel;
  @FXML private Label reviewCategoryDetailValueLabel;
  @FXML private Label reviewLocationLabel;
  @FXML private Label reviewStartingPriceLabel;

  // Additional details
  @FXML private HBox reviewSignatureRow;
  @FXML private Label reviewSignatureLabel;
  @FXML private Label reviewProvenanceLabel;
  @FXML private Label reviewConditionLabel;
  @FXML private Label reviewDescriptionLabel;

  // Selected auction
  @FXML private Hyperlink changeAuctionLink;
  @FXML private Label reviewSessionCodeLabel;
  @FXML private Label reviewSessionNameLabel;
  @FXML private Label reviewSessionDateLabel;
  @FXML private Label reviewSessionDeadlineLabel;
  @FXML private Label reviewSessionCapacityLabel;

  // Contact information
  @FXML private TextField reviewFullNameField;
  @FXML private TextField reviewEmailField;
  @FXML private ComboBox<String> reviewCountryCodeComboBox;
  @FXML private TextField reviewPhoneField;

  // Confirmation
  @FXML private CheckBox reviewConfirmationCheckBox;

  @FXML
  private void initialize() {
    setupCountryCodes();
    setupPhoneField();

    reviewConfirmationCheckBox.setSelected(false);

    reviewPhoneField.setPromptText(
        "Phone number without leading 0");
  }

  private void setupCountryCodes() {
    reviewCountryCodeComboBox.getItems().setAll(
        "+84",
        "+1",
        "+44",
        "+33",
        "+49",
        "+81",
        "+82",
        "+86",
        "+65",
        "+66",
        "+61");

    reviewCountryCodeComboBox.setValue("+84");
  }

  private void setupPhoneField() {
    reviewPhoneField.setTextFormatter(
        new TextFormatter<String>(change -> {
          String newText = change.getControlNewText();

          if (newText.matches("[0-9]{0,15}")) {
            return change;
          }

          return null;
        }));
  }

  /**
   * Displays the information collected from previous steps.
   *
   * @param typeController item category controller
   * @param detailsController item details controller
   * @param session selected auction session
   */
  public void setReviewData(
      SellTypeController typeController,
      SellDetailsController detailsController,
      AuctionSession session) {

    String category = typeController.getCategory();

    reviewCategoryLabel.setText(
        category.toUpperCase(Locale.ENGLISH));

    reviewItemNameLabel.setText(
        detailsController.getItemName());

    String detailName = switch (category) {
      case "Art" -> "Artist";
      case "Jewelry" -> "Material";
      case "Vehicles" -> "Brand";
      default -> "Category details";
    };

    reviewCategoryDetailLabel.setText(detailName);

    reviewCategoryDetailValueLabel.setText(
        displayValue(typeController.getCategoryDetail()));

    reviewLocationLabel.setText(
        displayValue(detailsController.getLocation()));

    NumberFormat priceFormat =
        NumberFormat.getIntegerInstance(Locale.US);

    reviewStartingPriceLabel.setText(
        priceFormat.format(detailsController.getStartingPrice())
            + " VND");

    boolean isArt = "Art".equals(category);

    reviewSignatureRow.setVisible(isArt);
    reviewSignatureRow.setManaged(isArt);

    reviewSignatureLabel.setText(
        displayValue(detailsController.getSignature()));

    reviewProvenanceLabel.setText(
        displayValue(detailsController.getProvenance()));

    reviewConditionLabel.setText(
        displayValue(detailsController.getCondition()));

    reviewDescriptionLabel.setText(
        displayValue(detailsController.getDescription()));

    updatePhotoGallery(
        detailsController.getUploadedPhotos(),
        detailsController.getCoverPhoto());

    updateAuctionSession(session);

    reviewConfirmationCheckBox.setSelected(false);
  }

  private String displayValue(String value) {
    if (value == null || value.isBlank()) {
      return "Not provided";
    }

    return value.trim();
  }

  private void updateAuctionSession(AuctionSession session) {
    reviewSessionCodeLabel.setText(
        String.format(
            Locale.ENGLISH,
            "AF-%03d · %s",
            session.id(),
            session.category()));

    reviewSessionNameLabel.setText(session.name());

    reviewSessionDateLabel.setText(
        DATE_FORMAT.format(session.startTimeUtc()));

    reviewSessionDeadlineLabel.setText(
        "Submission deadline: "
            + DEADLINE_FORMAT.format(
            session.submissionDeadlineUtc()));

    int available = session.availableLots();

    reviewSessionCapacityLabel.setText(
        available == 0
            ? "Fully booked"
            : available + (available == 1
            ? " space available"
            : " spaces available"));
  }

  private void updatePhotoGallery(
      List<File> photos, File coverPhoto) {

    reviewPhotoPane.getChildren().clear();
    reviewCoverImageView.setImage(null);

    if (coverPhoto != null) {
      reviewCoverImageView.setImage(
          new Image(coverPhoto.toURI().toString()));
    }

    for (File photo : photos) {
      boolean isCover = photo.equals(coverPhoto);

      StackPane thumbnail = createThumbnail(photo, isCover);

      reviewPhotoPane.getChildren().add(thumbnail);
    }

    reviewPhotoCountLabel.setText(
        photos.size() + " photographs · Cover selected");
  }

  private StackPane createThumbnail(
      File photo, boolean isCover) {

    ImageView imageView = new ImageView(
        new Image(photo.toURI().toString()));

    imageView.setFitWidth(60);
    imageView.setFitHeight(60);
    imageView.setPreserveRatio(true);
    imageView.setSmooth(true);

    StackPane thumbnail = new StackPane(imageView);

    thumbnail.setMinSize(64, 64);
    thumbnail.setPrefSize(64, 64);
    thumbnail.setMaxSize(64, 64);

    thumbnail.getStyleClass().add("review-thumbnail");

    if (isCover) {
      thumbnail.getStyleClass().add("review-thumbnail-cover");
    }

    return thumbnail;
  }

  /**
   * Configures navigation actions for editing the submission.
   *
   * @param editCategoryAction action for editing the category
   * @param editDetailsAction action for editing item details
   * @param changeAuctionAction action for changing the auction session
   */
  public void setNavigationActions(
      Runnable editCategoryAction,
      Runnable editDetailsAction,
      Runnable changeAuctionAction) {

    editCategoryLink.setOnAction(
        event -> editCategoryAction.run());

    editDetailsLink.setOnAction(
        event -> editDetailsAction.run());

    changeAuctionLink.setOnAction(
        event -> changeAuctionAction.run());
  }

  public String getFullName() {
    return reviewFullNameField.getText().trim();
  }

  public String getEmail() {
    return reviewEmailField.getText().trim();
  }

  public String getCountryCode() {
    return reviewCountryCodeComboBox.getValue();
  }

  public String getPhone() {
    return reviewPhoneField.getText().trim();
  }

  public boolean isConfirmed() {
    return reviewConfirmationCheckBox.isSelected();
  }

  /**
   * Validates the contact information and submission confirmation.
   *
   * @return the validation error message, or null if valid
   */
  public String getValidationError() {
    if (getFullName().isBlank()) {
      return "Please enter your full name.";
    }

    if (!getEmail().matches(
        "^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
      return "Please enter a valid email address.";
    }

    if (getCountryCode() == null) {
      return "Please select your country code.";
    }

    if (!isPhoneValid()) {
      return "Please enter a valid phone number "
          + "for the selected country code.";
    }

    if (!isConfirmed()) {
      return "Please confirm your submission.";
    }

    return null;
  }

  public boolean isValid() {
    return getValidationError() == null;
  }

  private boolean isPhoneValid() {
    String countryCode = getCountryCode();
    String phone = getPhone();

    if (countryCode == null || phone.isBlank()) {
      return false;
    }

    if ("+84".equals(countryCode)) {
      return phone.matches("[35789][0-9]{8}");
    }

    return phone.matches("[1-9][0-9]{6,14}")
        && countryCode.length() - 1
        + phone.length() <= 15;
  }
}