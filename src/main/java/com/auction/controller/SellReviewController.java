package com.auction.controller;

import com.auction.network.AuctionServiceGateway;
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
  @FXML private CheckBox reviewNotOwnerCheckBox;
  @FXML private Label reviewStatusLabel;

  private String accountFullName = "";
  private String accountEmail = "";
  private String accountPhone = "";
  private boolean accountProfileLoaded;

  // Confirmation
  @FXML private CheckBox reviewConfirmationCheckBox;

  @FXML
  private void initialize() {
    setupCountryCodes();
    setupPhoneField();

    reviewConfirmationCheckBox.setSelected(false);
    reviewNotOwnerCheckBox.setSelected(false);

    reviewPhoneField.setPromptText(
            "Phone number without leading 0");

    setContactFieldsEditable(false);

    reviewNotOwnerCheckBox.selectedProperty().addListener(
            (observable, oldValue, isNotOwner) -> {
              setContactFieldsEditable(isNotOwner);

              if (!isNotOwner && accountProfileLoaded) {
                restoreAccountProfile();
              }
            });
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
   * Applies the authenticated user's profile as default contact details.
   */
  public void setAccountProfile(
          AuctionServiceGateway.UserProfile profile) {

    if (profile == null) {
      throw new IllegalArgumentException("Profile must not be null.");
    }

    accountFullName = profile.displayName() == null
            || profile.displayName().isBlank()
            ? profile.username()
            : profile.displayName();

    accountEmail = profile.email();
    accountPhone = profile.phone();

    accountProfileLoaded = true;

    if (!reviewNotOwnerCheckBox.isSelected()) {
      restoreAccountProfile();
    }
  }

  /** Restores the contact details from the authenticated user's profile. */
  private void restoreAccountProfile() {
    reviewFullNameField.setText(accountFullName);
    reviewEmailField.setText(accountEmail);

    populatePhoneFields(accountPhone);

    setContactFieldsEditable(false);
  }

  /**
   * Enables or locks the contact fields.
   *
   * @param editable whether the user may edit contact information
   */
  private void setContactFieldsEditable(boolean editable) {
    reviewFullNameField.setEditable(editable);
    reviewEmailField.setEditable(editable);
    reviewPhoneField.setEditable(editable);

    reviewCountryCodeComboBox.setDisable(!editable);
  }

  /**
   * Splits a stored phone number into country code and national number.
   * Domestic Vietnamese numbers beginning with 0 are converted to +84 format.
   */
  private void populatePhoneFields(String rawPhone) {
    String normalized = rawPhone == null
            ? ""
            : rawPhone.trim().replaceAll("[\\s().-]", "");

    if (normalized.startsWith("00")) {
      normalized = "+" + normalized.substring(2);
    }

    String selectedCode = null;
    String nationalNumber;

    if (normalized.startsWith("+")) {
      // Match the longest supported country code.
      for (String code : reviewCountryCodeComboBox.getItems()) {
        if (normalized.startsWith(code)
                && (selectedCode == null
                || code.length() > selectedCode.length())) {
          selectedCode = code;
        }
      }

      if (selectedCode == null) {
        reviewCountryCodeComboBox.setValue(null);
        reviewPhoneField.clear();
        return;
      }

      nationalNumber = normalized.substring(selectedCode.length());

    } else {
      selectedCode = "+84";
      nationalNumber = normalized.replaceAll("[^0-9]", "");

      // Also accept phone numbers stored as 8490...
      if (nationalNumber.startsWith("84")
              && nationalNumber.length() > 9) {
        nationalNumber = nationalNumber.substring(2);
      }

      // Convert 090... to 90...
      if (nationalNumber.startsWith("0")) {
        nationalNumber = nationalNumber.substring(1);
      }
    }

    nationalNumber = nationalNumber.replaceAll("[^0-9]", "");

    // Remove a domestic trunk prefix if stored after +84.
    if ("+84".equals(selectedCode)
            && nationalNumber.startsWith("0")) {
      nationalNumber = nationalNumber.substring(1);
    }

    reviewCountryCodeComboBox.setValue(selectedCode);
    reviewPhoneField.setText(nationalNumber);
  }

  /**
   * Checks whether the authenticated user's profile has been loaded.
   *
   * @return true if the account profile is available
   */
  public boolean hasAccountProfile() {
    return accountProfileLoaded;
  }

  public boolean isNotOwnerSelected() {
    return reviewNotOwnerCheckBox.isSelected();
  }

  /**
   * Displays a status message below the contact information.
   */
  public void setStatusMessage(String message) {
    if (message == null || message.isBlank()) {
      reviewStatusLabel.setText("");
      reviewStatusLabel.setVisible(false);
      reviewStatusLabel.setManaged(false);
      return;
    }

    reviewStatusLabel.setText(message);
    reviewStatusLabel.setVisible(true);
    reviewStatusLabel.setManaged(true);
  }

  /** Returns the contact phone in international format. */
  public String getContactPhone() {
    if (getCountryCode() == null) {
      return "";
    }

    return getCountryCode() + getPhone();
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
   * Configures navigation actions for editing item details and changing the auction.
   *
   * @param editCategoryAction action invoked when the category edit link is selected
   * @param editDetailsAction action invoked when the details edit link is selected
   * @param changeAuctionAction action invoked when the auction change link is selected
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
   * @return the validation error message, or null if all fields are valid
   */
  public String getValidationError() {
    if (!accountProfileLoaded && !isNotOwnerSelected()) {
      return "Unable to load your account profile. Please try again.";
    }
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