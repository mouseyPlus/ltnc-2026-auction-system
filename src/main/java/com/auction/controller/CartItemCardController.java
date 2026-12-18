package com.auction.controller;

import com.auction.ui.model.CartItem;
import java.io.ByteArrayInputStream;
import java.text.NumberFormat;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;

/**
 * Controls an individual shopping cart item.
 */
public class CartItemCardController {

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
   * @param cover downloaded cover image
   */
  public void setItem(CartItem cartItem, byte[] cover) {
    item = cartItem;

    lotCodeLabel.setText(
        item.category().toUpperCase(Locale.ROOT)
            + " · LOT "
            + String.format(Locale.ROOT, "%03d", item.id()));

    itemNameLabel.setText(item.name());

    sessionNameLabel.setText(item.sessionName());

    paymentStatusLabel.setText(
        "WON");

    winningPriceLabel.setText(
        NumberFormat.getIntegerInstance(Locale.US)
            .format(item.winningPrice()) + " VND");

    loadImage(cover);
  }

  private void loadImage(byte[] cover) {
    itemImageView.setImage(null);
    if (cover == null || cover.length == 0) {
      return;
    }
    Image image = new Image(new ByteArrayInputStream(cover));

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
