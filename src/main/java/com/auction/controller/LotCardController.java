package com.auction.controller;

import com.auction.ui.model.AuctionLot;
import java.io.ByteArrayInputStream;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.shape.Rectangle;

/** Controls an individual lot card. */
public class LotCardController {

  @FXML private ImageView coverImageView;

  @FXML private Label lotCodeLabel;
  @FXML private Label statusLabel;
  @FXML private Label lotNameLabel;
  @FXML private Label priceCaptionLabel;
  @FXML private Label priceLabel;
  @FXML private Label bidCountLabel;

  @FXML private Button viewLotButton;

  /** Configures the card with server data. */
  public void setLot(
      AuctionLot lot,
      byte[] coverBytes,
      Runnable onViewLot) {

    lotCodeLabel.setText(String.format(
        Locale.ROOT, "LOT %03d", lot.auctionId()));

    lotNameLabel.setText(lot.name());

    statusLabel.setText(switch (lot.status()) {
      case "OPEN" -> "UPCOMING";
      case "RUNNING" -> "LIVE";
      case "FINISHED" -> "ENDED";
      case "CANCELED" -> "CANCELLED";
      default -> lot.status();
    });

    if (lot.isLive()) {
      statusLabel.setStyle(
          "-fx-background-color: #E6F3EB;"
              + "-fx-text-fill: #28764D;"
              + "-fx-background-radius: 4;"
              + "-fx-padding: 5 10;");
    }

    priceCaptionLabel.setText(
        lot.bidCount() == 0
            ? "Starting price" : "Current bid");

    long price = lot.bidCount() == 0
        ? lot.startingPrice() : lot.currentPrice();

    priceLabel.setText(String.format(
        Locale.US, "%,d VND", price));

    bidCountLabel.setText(
        lot.bidCount()
            + (lot.bidCount() == 1 ? " bid" : " bids"));

    viewLotButton.setOnAction(
        event -> onViewLot.run());

    if (coverBytes != null && coverBytes.length > 0) {
      Image image = new Image(
          new ByteArrayInputStream(coverBytes));

      if (!image.isError()) {
        setCoverImage(image);
      }
    }
  }

  private void setCoverImage(Image image) {
    double width = 306;
    double height = 192;

    double imageWidth = image.getWidth();
    double imageHeight = image.getHeight();

    double targetRatio = width / height;
    double imageRatio = imageWidth / imageHeight;

    double cropWidth = imageWidth;
    double cropHeight = imageHeight;

    if (imageRatio > targetRatio) {
      cropWidth = imageHeight * targetRatio;
    } else {
      cropHeight = imageWidth / targetRatio;
    }

    coverImageView.setImage(image);

    coverImageView.setViewport(new Rectangle2D(
        (imageWidth - cropWidth) / 2,
        (imageHeight - cropHeight) / 2,
        cropWidth,
        cropHeight));

    coverImageView.setFitWidth(width);
    coverImageView.setFitHeight(height);

    Rectangle clip = new Rectangle(width, height);

    clip.setArcWidth(12);
    clip.setArcHeight(12);

    coverImageView.setClip(clip);
  }
}