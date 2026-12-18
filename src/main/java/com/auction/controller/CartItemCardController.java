package com.auction.controller;

import com.auction.ui.model.CartItem;
import java.net.URL;
import java.text.NumberFormat;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;

/**
 * Controls an individual shopping cart item.
 */
public class CartItemCardController {

  @FXML private CheckBox itemCheckBox;
  @FXML private ImageView itemImageView;
  @FXML private Label lotCodeLabel;
  @FXML private Label itemNameLabel;
  @FXML private Label sessionNameLabel;
  @FXML private Label paymentStatusLabel;
  @FXML private Label winningPriceLabel;

  private CartItem item;

  /**
   * Displays the winning lot information.
   *
   * @param cartItem the cart item
   */
  public void setItem(CartItem cartItem) {
    item = cartItem;

    lotCodeLabel.setText(
        item.category().toUpperCase(Locale.ROOT)
            + " · LOT "
            + String.format(Locale.ROOT, "%03d", item.id()));

    itemNameLabel.setText(item.name());

    sessionNameLabel.setText(item.sessionName());

    paymentStatusLabel.setText(
        "WON · AWAITING PAYMENT");

    winningPriceLabel.setText(
        NumberFormat.getIntegerInstance(Locale.US)
            .format(item.winningPrice()) + " VND");

    itemCheckBox.setSelected(true);

    loadImage(item.imagePath());
  }

  /**
   * Returns the displayed cart item.
   *
   * @return the cart item
   */
  public CartItem getItem() {
    return item;
  }

  /**
   * Returns the selection state.
   *
   * @return whether the item is selected
   */
  public boolean isSelected() {
    return itemCheckBox.isSelected();
  }

  /**
   * Updates the selection state.
   *
   * @param selected the new selection state
   */
  public void setSelected(boolean selected) {
    itemCheckBox.setSelected(selected);
  }

  /**
   * Registers a selection callback.
   *
   * @param action the selection callback
   */
  public void setOnSelectionChanged(Runnable action) {
    itemCheckBox.selectedProperty().addListener(
        (observable, oldValue, newValue) -> action.run());
  }

  private void loadImage(String imagePath) {
    if (imagePath == null || imagePath.isBlank()) {
      return;
    }

    String imageUrl;

    if (imagePath.startsWith("file:")) {
      imageUrl = imagePath;
    } else {
      URL resource = getClass().getResource(imagePath);

      if (resource == null) {
        return;
      }

      imageUrl = resource.toExternalForm();
    }

    Image image = new Image(imageUrl);

    if (image.isError()
        || image.getWidth() <= 0
        || image.getHeight() <= 0) {
      return;
    }

    double targetRatio = 160.0 / 126.0;

    double cropWidth = image.getWidth();
    double cropHeight = image.getHeight();

    if (cropWidth / cropHeight > targetRatio) {
      cropWidth = cropHeight * targetRatio;
    } else {
      cropHeight = cropWidth / targetRatio;
    }

    itemImageView.setImage(image);

    itemImageView.setViewport(new Rectangle2D(
        (image.getWidth() - cropWidth) / 2,
        (image.getHeight() - cropHeight) / 2,
        cropWidth,
        cropHeight
    ));

    itemImageView.setFitWidth(160);
    itemImageView.setFitHeight(126);
    itemImageView.setPreserveRatio(true);
    itemImageView.setSmooth(true);
  }
}
