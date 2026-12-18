package com.auction.controller;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.control.ToggleGroup;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.TilePane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/** Controller for the item details step of the selling form. */
public class SellDetailsController {

  @FXML private TextField itemNameField;

  @FXML private VBox photoDropZone;
  @FXML private Button chooseFilesButton;
  @FXML private VBox photoPreviewBox;
  @FXML private Label photoCountLabel;
  @FXML private TilePane photoPreviewPane;
  @FXML private Hyperlink photoGuidelinesLink;

  @FXML private TextField locationField;
  @FXML private VBox signatureBox;
  @FXML private RadioButton signedRadio;
  @FXML private RadioButton unsignedRadio;
  @FXML private RadioButton unknownSignatureRadio;

  @FXML private TextArea provenanceField;
  @FXML private TextArea conditionField;
  @FXML private TextArea descriptionField;

  @FXML private HBox priceInputBox;
  @FXML private TextField startingPriceField;

  private static final int MIN_PHOTOS = 3;
  private static final int MAX_PHOTOS = 6;
  private static final long MAX_PHOTO_BYTES = 10L * 1024 * 1024;

  private final List<File> uploadedPhotos = new ArrayList<>();

  private File coverPhoto;

  private final ToggleGroup coverPhotoGroup = new ToggleGroup();

  @FXML
  private void initialize() {
    photoPreviewBox.setVisible(false);
    photoPreviewBox.setManaged(false);

    photoCountLabel.setText("0 / 6 images");

    signatureBox.setVisible(false);
    signatureBox.setManaged(false);

    setupPriceField();

    setupFileChooser();
    setupDragAndDrop();
    setupPhotoGuidelines();
    setupValidationListeners();
  }

  /**
   * Updates category-specific fields.
   *
   * @param category the selected item category
   */
  public void setCategory(String category) {
    boolean isArt = "Art".equals(category);

    signatureBox.setVisible(isArt);
    signatureBox.setManaged(isArt);
  }

  private void setupPriceField() {
    startingPriceField.setTextFormatter(
        new TextFormatter<String>(change -> {
          String digits = change.getControlNewText()
              .replace(",", "");

          if (!digits.matches("[0-9]{0,15}")) {
            return null;
          }

          String formatted = digits.replaceAll(
              "\\B(?=(\\d{3})+(?!\\d))", ",");

          change.setRange(
              0, change.getControlText().length());
          change.setText(formatted);
          change.setCaretPosition(formatted.length());
          change.setAnchor(formatted.length());

          return change;
        }));

    startingPriceField.setOnKeyPressed(event -> {
      int caret = startingPriceField.getCaretPosition();
      String text = startingPriceField.getText();

      if (event.getCode() == KeyCode.BACK_SPACE
          && startingPriceField.getSelection().getLength() == 0
          && caret > 1
          && text.charAt(caret - 1) == ',') {
        startingPriceField.deleteText(caret - 2, caret);
        event.consume();
      }
    });
  }

  /** Returns the starting price in VND. */
  public long getStartingPrice() {
    String value = startingPriceField.getText()
        .replace(",", "");

    if (value.isEmpty()) {
      return 0;
    }

    return Long.parseLong(value);
  }

  private void setupFileChooser() {
    chooseFilesButton.setOnAction(event -> {
      FileChooser fileChooser = new FileChooser();

      fileChooser.setTitle("Choose item photographs");

      fileChooser.getExtensionFilters().add(
          new FileChooser.ExtensionFilter(
              "Image files", "*.jpg", "*.jpeg", "*.png"));

      List<File> files = fileChooser.showOpenMultipleDialog(
          chooseFilesButton.getScene().getWindow());

      if (files != null) {
        addPhotos(files);
      }
    });
  }

  private void setupDragAndDrop() {
    photoDropZone.setOnDragOver(event -> {
      if (event.getDragboard().hasFiles()) {
        event.acceptTransferModes(TransferMode.COPY);
      }

      event.consume();
    });

    photoDropZone.setOnDragDropped(event -> {
      boolean success = event.getDragboard().hasFiles();

      if (success) {
        addPhotos(event.getDragboard().getFiles());
      }

      event.setDropCompleted(success);
      event.consume();
    });
  }

  private void addPhotos(List<File> files) {
    boolean limitReached = false;
    boolean invalidFile = false;

    for (File file : files) {
      File normalizedFile = file.toPath()
          .toAbsolutePath().normalize().toFile();

      if (uploadedPhotos.contains(normalizedFile)) {
        continue;
      }

      if (!isValidImage(normalizedFile)) {
        invalidFile = true;
        continue;
      }

      if (uploadedPhotos.size() >= MAX_PHOTOS) {
        limitReached = true;
        break;
      }

      uploadedPhotos.add(normalizedFile);

      if (coverPhoto == null) {
        coverPhoto = normalizedFile;
      }
    }

    refreshPhotoPreview();

    if (invalidFile) {
      showPhotoWarning(
          "Please select valid JPG, JPEG or PNG images "
              + "(1 byte to 10 MiB each).");
    }

    if (limitReached) {
      showPhotoWarning(
          "You can upload a maximum of 6 photographs.");
    }
  }

  private boolean isValidImage(File file) {
    String name = file.getName().toLowerCase(Locale.ROOT);

    boolean validExtension = name.endsWith(".jpg")
        || name.endsWith(".jpeg")
        || name.endsWith(".png");

    if (!file.isFile()
        || !validExtension
        || file.length() == 0
        || file.length() > MAX_PHOTO_BYTES) {
      return false;
    }

    Image image = new Image(
        file.toURI().toString(), 224, 160, true, true);

    return !image.isError();
  }

  private void updatePhotoCount() {
    int count = uploadedPhotos.size();

    photoCountLabel.setText(
        count + " / " + MAX_PHOTOS + " images");

    photoPreviewBox.setVisible(count > 0);
    photoPreviewBox.setManaged(count > 0);

    if (count >= MIN_PHOTOS && count <= MAX_PHOTOS
        && coverPhoto != null
        && uploadedPhotos.contains(coverPhoto)) {
      photoDropZone.getStyleClass().remove("sell-field-error");
    }
  }

  private void showPhotoWarning(String message) {
    Alert alert = new Alert(Alert.AlertType.WARNING);

    alert.setTitle("Photographs");
    alert.setHeaderText(null);
    alert.setContentText(message);
    alert.showAndWait();
  }

  private VBox createPhotoCard(File file) {
    final boolean isCover = file.equals(coverPhoto);

    VBox card = new VBox(8);
    card.setPrefWidth(224);
    card.setMaxWidth(224);
    card.getStyleClass().add("sell-photo-card");

    if (isCover) {
      card.getStyleClass().add("sell-photo-card-cover");
    }

    Image image = new Image(
        file.toURI().toString(), 440, 280, true, true);

    ImageView imageView = new ImageView(image);
    imageView.setFitWidth(220);
    imageView.setFitHeight(140);
    imageView.setPreserveRatio(true);
    imageView.setSmooth(true);

    StackPane imageBox = new StackPane(imageView);
    imageBox.setPrefSize(222, 140);
    imageBox.setMinHeight(140);
    imageBox.setMaxHeight(140);
    imageBox.getStyleClass().add("sell-photo-image-box");

    Button removeButton = new Button("×");
    removeButton.setMinSize(26, 26);
    removeButton.setPrefSize(26, 26);
    removeButton.setMaxSize(26, 26);
    removeButton.getStyleClass().add(
        "sell-photo-remove-button");

    StackPane.setAlignment(removeButton, Pos.TOP_RIGHT);
    imageBox.getChildren().add(removeButton);

    removeButton.setOnAction(event -> removePhoto(file));

    if (isCover) {
      Label badge = new Label("COVER PHOTO");
      badge.getStyleClass().add("sell-cover-badge");

      StackPane.setAlignment(badge, Pos.TOP_LEFT);
      imageBox.getChildren().add(badge);
    }

    RadioButton coverRadio = new RadioButton(
        isCover ? "Cover photo" : "Set as cover");

    coverRadio.setToggleGroup(coverPhotoGroup);
    coverRadio.setSelected(isCover);
    coverRadio.getStyleClass().add("sell-radio-button");

    coverRadio.setOnAction(event -> {
      coverPhoto = file;
      refreshPhotoPreview();
    });

    HBox footer = new HBox(coverRadio);
    footer.setAlignment(Pos.CENTER_LEFT);
    footer.setStyle("-fx-padding: 0 10 10 10;");

    card.getChildren().addAll(imageBox, footer);

    return card;
  }

  private void refreshPhotoPreview() {
    coverPhotoGroup.getToggles().clear();
    photoPreviewPane.getChildren().clear();

    for (File file : uploadedPhotos) {
      photoPreviewPane.getChildren().add(
          createPhotoCard(file));
    }

    updatePhotoCount();
  }

  private void removePhoto(File file) {
    uploadedPhotos.remove(file);

    if (file.equals(coverPhoto)) {
      coverPhoto = uploadedPhotos.isEmpty()
          ? null : uploadedPhotos.get(0);
    }

    refreshPhotoPreview();
  }

  private void setupPhotoGuidelines() {
    photoGuidelinesLink.setOnAction(event -> {
      Dialog<Void> dialog = new Dialog<>();

      dialog.setTitle("Photography guidelines");
      dialog.initOwner(
          photoGuidelinesLink.getScene().getWindow());

      DialogPane pane = dialog.getDialogPane();
      pane.setPrefWidth(540);
      pane.getStyleClass().add("sell-guidelines-dialog");

      pane.getStylesheets().add(
          getClass().getResource(
              "/com/auction/css/style.css").toExternalForm());

      Label brand = new Label("AUCTIONFLOW");
      brand.getStyleClass().add("sell-guidelines-brand");

      Label title = new Label("Photography guidelines");
      title.getStyleClass().add("sell-guidelines-title");

      Label introduction = new Label(
          "Help us understand your item by providing "
              + "clear, detailed photographs.");
      introduction.setWrapText(true);
      introduction.getStyleClass().add("sell-guidelines-text");

      VBox content = new VBox(18);
      content.getChildren().addAll(
          brand,
          title,
          introduction,
          createGuideline(
              "01", "Use good lighting",
              "Photograph your item in natural or even lighting."),
          createGuideline(
              "02", "Capture different angles",
              "Include front, back and side views."),
          createGuideline(
              "03", "Show important details",
              "Capture signatures, markings and any damage."),
          createGuideline(
              "04", "Keep the background simple",
              "Use a clean, neutral background."),
          createGuideline(
              "05", "Upload 3–6 photographs",
              "Use clear JPG, JPEG or PNG images without filters."));

      pane.setContent(content);

      ButtonType closeType = new ButtonType(
          "GOT IT", ButtonBar.ButtonData.CANCEL_CLOSE);

      pane.getButtonTypes().add(closeType);

      pane.lookupButton(closeType).getStyleClass()
          .add("sell-guidelines-button");

      dialog.showAndWait();
    });
  }

  private HBox createGuideline(
      String number, String heading, String description) {

    Label numberLabel = new Label(number);
    numberLabel.getStyleClass().add("sell-guidelines-number");

    Label headingLabel = new Label(heading);
    headingLabel.getStyleClass().add("sell-guidelines-heading");

    Label descriptionLabel = new Label(description);
    descriptionLabel.setWrapText(true);
    descriptionLabel.getStyleClass().add("sell-guidelines-text");

    VBox textBox = new VBox(4, headingLabel, descriptionLabel);

    HBox row = new HBox(16, numberLabel, textBox);
    row.setAlignment(Pos.TOP_LEFT);

    return row;
  }

  /**
   * Validates the item details.
   *
   * @return whether all required information is valid
   */
  public boolean isValid() {
    clearValidationErrors();

    boolean valid = true;

    if (itemNameField.getText().isBlank()) {
      itemNameField.getStyleClass().add("sell-field-error");
      valid = false;
    }

    if (uploadedPhotos.size() < MIN_PHOTOS
        || uploadedPhotos.size() > MAX_PHOTOS
        || coverPhoto == null
        || !uploadedPhotos.contains(coverPhoto)) {
      photoDropZone.getStyleClass().add("sell-field-error");
      valid = false;
    }

    if (getStartingPrice() <= 0) {
      priceInputBox.getStyleClass().add("sell-field-error");
      valid = false;
    }

    return valid;
  }

  private void clearValidationErrors() {
    itemNameField.getStyleClass().remove("sell-field-error");
    photoDropZone.getStyleClass().remove("sell-field-error");
    priceInputBox.getStyleClass().remove("sell-field-error");
  }

  private void setupValidationListeners() {
    itemNameField.textProperty().addListener(
        (observable, oldValue, newValue) -> {
          if (!newValue.isBlank()) {
            itemNameField.getStyleClass()
                .remove("sell-field-error");
          }
        });

    startingPriceField.textProperty().addListener(
        (observable, oldValue, newValue) -> {
          if (getStartingPrice() > 0) {
            priceInputBox.getStyleClass()
                .remove("sell-field-error");
          }
        });
  }

  /** Returns the item name. */
  public String getItemName() {
    return itemNameField.getText().trim();
  }

  /** Returns the uploaded photographs. */
  public List<File> getUploadedPhotos() {
    return List.copyOf(uploadedPhotos);
  }

  /** Returns the selected cover photograph. */
  public File getCoverPhoto() {
    return coverPhoto;
  }

  /** Returns the item location. */
  public String getLocation() {
    return locationField.getText().trim();
  }

  /** Returns the signature information. */
  public String getSignature() {
    if (!signatureBox.isVisible()) {
      return "";
    }

    if (signedRadio.isSelected()) {
      return "Signed";
    }

    if (unsignedRadio.isSelected()) {
      return "Unsigned";
    }

    if (unknownSignatureRadio.isSelected()) {
      return "Not sure";
    }

    return "";
  }

  /** Returns the item provenance. */
  public String getProvenance() {
    return provenanceField.getText().trim();
  }

  /** Returns the item condition. */
  public String getCondition() {
    return conditionField.getText().trim();
  }

  /** Returns the additional item description. */
  public String getDescription() {
    return descriptionField.getText().trim();
  }

}