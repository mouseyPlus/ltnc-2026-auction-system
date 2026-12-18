package com.auction.controller;

import com.auction.ui.service.SocketAuctionService;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

/** Handles password changes for authenticated users. */
public class ChangePasswordController {

  @FXML
  private PasswordField currentPasswordField;

  @FXML
  private PasswordField newPasswordField;

  @FXML
  private PasswordField confirmPasswordField;

  @FXML
  private TextField visibleCurrentPasswordField;

  @FXML
  private TextField visibleNewPasswordField;

  @FXML
  private TextField visibleConfirmPasswordField;

  @FXML
  private CheckBox showPasswordCheckBox;

  @FXML
  private Label lengthLabel;

  @FXML
  private Label caseLabel;

  @FXML
  private Label numberLabel;

  @FXML
  private Label specialLabel;

  @FXML
  private Label messageLabel;

  @FXML
  private Button changePasswordButton;

  @FXML
  private Button cancelButton;

  private boolean saving;

  @FXML
  private void initialize() {

    bindPasswordFields(
        currentPasswordField,
        visibleCurrentPasswordField);

    bindPasswordFields(
        newPasswordField,
        visibleNewPasswordField);

    bindPasswordFields(
        confirmPasswordField,
        visibleConfirmPasswordField);

    currentPasswordField.textProperty().addListener(
        (obs, oldValue, newValue) -> validate());

    newPasswordField.textProperty().addListener(
        (obs, oldValue, newValue) -> validate());

    confirmPasswordField.textProperty().addListener(
        (obs, oldValue, newValue) -> validate());

    validate();
  }

  private void bindPasswordFields(
      PasswordField passwordField,
      TextField visibleField) {

    visibleField.textProperty()
        .bindBidirectional(passwordField.textProperty());

    visibleField.visibleProperty()
        .bind(showPasswordCheckBox.selectedProperty());

    visibleField.managedProperty()
        .bind(visibleField.visibleProperty());

    passwordField.visibleProperty()
        .bind(showPasswordCheckBox.selectedProperty().not());

    passwordField.managedProperty()
        .bind(passwordField.visibleProperty());
  }

  private boolean validate() {

    final String current = currentPasswordField.getText();
    final String password = newPasswordField.getText();
    final String confirm = confirmPasswordField.getText();

    boolean validLength = password.length() >= 8;

    boolean validCase =
        password.matches("(?s).*[A-Z].*")
            && password.matches("(?s).*[a-z].*");

    boolean validNumber =
        password.matches("(?s).*[0-9].*");

    final boolean validSpecial =
        password.matches("(?s).*[^a-zA-Z0-9\\s].*");

    updateRequirement(
        lengthLabel,
        validLength,
        "At least 8 characters");

    updateRequirement(
        caseLabel,
        validCase,
        "Uppercase and lowercase letters");

    updateRequirement(
        numberLabel,
        validNumber,
        "At least one number");

    updateRequirement(
        specialLabel,
        validSpecial,
        "At least one special character");

    boolean passwordsMatch = password.equals(confirm);

    boolean differentPassword = !password.equals(current);

    if (!confirm.isEmpty() && !passwordsMatch) {

      messageLabel.setText("Passwords do not match.");

    } else if (!password.isEmpty() && !differentPassword) {

      messageLabel.setText(
          "New password must differ from current password.");

    } else {

      messageLabel.setText("");
    }

    boolean valid =
        !current.isEmpty()
            && validLength
            && validCase
            && validNumber
            && validSpecial
            && passwordsMatch
            && differentPassword;

    changePasswordButton.setDisable(!valid || saving);

    return valid;
  }

  private void updateRequirement(
      Label label,
      boolean valid,
      String text) {

    label.setText((valid ? "✓ " : "○ ") + text);

    label.setStyle(
        valid
            ? "-fx-text-fill: #25834D;"
            : "-fx-text-fill: #777777;");
  }

  @FXML
  private void handleChangePassword() {

    if (saving || !validate()) {
      return;
    }

    String currentPassword =
        currentPasswordField.getText();

    String newPassword =
        newPasswordField.getText();

    setSaving(true);

    Task<Void> task = new Task<>() {

      @Override
      protected Void call() throws Exception {

        SocketAuctionService.changePassword(
            currentPassword,
            newPassword);

        return null;
      }
    };

    task.setOnSucceeded(event -> {

      currentPasswordField.clear();
      newPasswordField.clear();
      confirmPasswordField.clear();

      setSaving(false);

      Alert alert = new Alert(
          Alert.AlertType.INFORMATION);

      alert.initOwner(
          changePasswordButton.getScene().getWindow());

      alert.setTitle("Password changed");
      alert.setHeaderText(null);
      alert.setContentText(
          "Your password has been changed successfully.");

      alert.showAndWait();

      closeWindow();
    });

    task.setOnFailed(event -> {

      setSaving(false);

      Throwable error = task.getException();

      String message =
          error != null && error.getMessage() != null
              ? error.getMessage()
              : "Unable to change password.";

      messageLabel.setText(message);
    });

    Thread thread = new Thread(
        task, "change-password-task");

    thread.setDaemon(true);
    thread.start();
  }

  private void setSaving(boolean value) {

    saving = value;

    currentPasswordField.setDisable(value);
    newPasswordField.setDisable(value);
    confirmPasswordField.setDisable(value);

    visibleCurrentPasswordField.setDisable(value);
    visibleNewPasswordField.setDisable(value);
    visibleConfirmPasswordField.setDisable(value);

    showPasswordCheckBox.setDisable(value);
    cancelButton.setDisable(value);

    changePasswordButton.setText(
        value ? "CHANGING..." : "CHANGE PASSWORD");

    Stage stage = (Stage) changePasswordButton
        .getScene().getWindow();

    stage.setOnCloseRequest(event -> {

      if (saving) {
        event.consume();
      }
    });

    validate();
  }

  @FXML
  private void handleCancel() {

    if (!saving) {
      closeWindow();
    }
  }

  private void closeWindow() {

    Stage stage = (Stage) cancelButton
        .getScene().getWindow();

    stage.close();
  }
}
