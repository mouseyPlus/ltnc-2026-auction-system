package com.auction.controller;

import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

/** Controller for the product category selection. */
public class SellTypeController {

  @FXML
  private ComboBox<String> categoryComboBox;

  @FXML
  private VBox categoryDetailBox;

  @FXML
  private Label categoryDetailLabel;

  @FXML
  private TextField categoryDetailField;

  @FXML
  private void initialize() {
    categoryComboBox.getItems().setAll(
        "Art", "Jewelry", "Vehicles");

    categoryDetailBox.setVisible(false);
    categoryDetailBox.setManaged(false);

    categoryComboBox.valueProperty().addListener(
        (observable, oldValue, newValue) -> updateCategory(newValue));
  }

  private void updateCategory(String category) {
    categoryDetailField.clear();

    boolean selected = category != null;

    categoryDetailBox.setVisible(selected);
    categoryDetailBox.setManaged(selected);

    if (!selected) {
      return;
    }

    switch (category) {
      case "Art" -> {
        categoryDetailLabel.setText("Artist");
        categoryDetailField.setPromptText("Enter the artist's name");
      }
      case "Jewelry" -> {
        categoryDetailLabel.setText("Material");
        categoryDetailField.setPromptText(
            "e.g. 18K gold, diamonds and platinum");
      }
      case "Vehicles" -> {
        categoryDetailLabel.setText("Brand");
        categoryDetailField.setPromptText("Enter the vehicle brand");
      }
      default -> {
        categoryDetailBox.setVisible(false);
        categoryDetailBox.setManaged(false);
      }
    }
  }

  /** Returns the selected category. */
  public String getCategory() {
    return categoryComboBox.getValue();
  }

  /** Returns the category-specific information. */
  public String getCategoryDetail() {
    return categoryDetailField.getText().trim();
  }

  /** Checks whether a category has been selected. */
  public boolean isValid() {
    return getCategory() != null;
  }
}