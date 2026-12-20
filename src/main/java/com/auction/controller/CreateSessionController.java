package com.auction.controller;

import com.auction.ui.session.UserSession;
import java.io.File;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import javafx.fxml.FXML;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** Validates the administrator's session creation form. */
public class CreateSessionController {
  private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
  @FXML private ImageView preview;
  @FXML private Label imageHint;
  @FXML private Label message;
  @FXML private ComboBox<String> category;
  @FXML private ComboBox<String> location;
  @FXML private TextField sessionName;
  @FXML private DatePicker startDate;
  @FXML private DatePicker endDate;
  @FXML private ComboBox<String> startTime;
  @FXML private ComboBox<String> endTime;
  private File cover;

  @FXML
  private void initialize() {
    category.getItems().setAll("Art", "Jewelry", "Vehicles");
    location.getItems().setAll("Hanoi", "Ho Chi Minh City", "Hai Phong", "Da Nang", "Can Tho");
    final DateTimeFormatter format = DateTimeFormatter.ofPattern("HH:mm");
    for (int minute = 0; minute < 1440; minute += 15) {
      startTime.getItems().add(LocalTime.MIDNIGHT.plusMinutes(minute).format(format));
    }
    endTime.getItems().setAll(startTime.getItems());
  }

  @FXML
  private void chooseImage() {
    final FileChooser chooser = new FileChooser();
    chooser.setTitle("Choose cover image");
    chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(
        "Images", "*.jpg", "*.jpeg", "*.png"));
    final File selected = chooser.showOpenDialog(preview.getScene().getWindow());
    if (selected == null) {
      return;
    }
    final Image image = new Image(selected.toURI().toString(), 1000, 650, true, true);
    if (image.isError() || image.getWidth() <= 0) {
      message.setText("Invalid image. Please choose a valid JPG or PNG.");
      return;
    }
    cover = selected;
    final double width = Math.min(image.getWidth(), image.getHeight() * 1.6);
    final double height = width / 1.6;
    preview.setViewport(new Rectangle2D((image.getWidth() - width) / 2,
        (image.getHeight() - height) / 2, width, height));
    preview.setImage(image);
    imageHint.setVisible(false);
    message.setText("");
  }

  @FXML
  private void removeImage() {
    cover = null;
    preview.setImage(null);
    preview.setViewport(null);
    imageHint.setVisible(true);
  }

  @FXML
  private void validateForm() {
    if (!UserSession.isLoggedIn() || !UserSession.hasRole("ADMIN")) {
      message.setText("Administrator access is required.");
      return;
    }
    if (cover == null || !cover.isFile() || category.getValue() == null
        || sessionName.getText().isBlank() || location.getValue() == null
        || startDate.getValue() == null || endDate.getValue() == null
        || startTime.getValue() == null || endTime.getValue() == null) {
      message.setText("Please complete all required fields.");
      return;
    }
    final Instant start = toUtc(startDate.getValue(), startTime.getValue());
    final Instant end = toUtc(endDate.getValue(), endTime.getValue());
    if (!start.isAfter(Instant.now())) {
      message.setText("Start time must be in the future.");
      return;
    }
    if (!end.isAfter(start)) {
      message.setText("End time must be after start time.");
      return;
    }
    // Connect the validated form to the server API when available.
    message.setText("Form validated. Create Session API is not connected yet.");
  }

  private Instant toUtc(LocalDate date, String time) {
    return date.atTime(LocalTime.parse(time)).atZone(ZONE).toInstant();
  }

  @FXML
  private void close() {
    ((Stage) preview.getScene().getWindow()).close();
  }
}
