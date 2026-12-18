package com.auction.controller;

import com.auction.ui.model.SellingItem;
import java.net.URL;
import java.text.NumberFormat;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Alert;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;

/**
 * Controls an individual selling item card.
 */
public class SellingItemCardController {

  @FXML
  private HBox sellingItemCard;

  @FXML
  private ImageView itemImageView;

  @FXML
  private Label lotCodeLabel;

  @FXML
  private Label itemNameLabel;

  @FXML
  private Label sessionNameLabel;

  @FXML
  private Label priceTypeLabel;

  @FXML
  private Label priceLabel;

  @FXML
  private Label statusLabel;

  @FXML
  private Hyperlink viewDetailsLink;

  /**
   * Displays the supplied selling item.
   *
   * @param item the item to display
   */
  public void setItem(SellingItem item) {
    lotCodeLabel.setText(
        item.category().toUpperCase(Locale.ROOT)
            + " · LOT "
            + String.format(Locale.ROOT, "%03d", item.id())
    );

    itemNameLabel.setText(item.name());
    sessionNameLabel.setText(item.sessionName());

    boolean sold = item.status() == SellingItem.Status.SOLD;

    priceTypeLabel.setText(
        sold ? "Winning price" : "Starting price"
    );

    long price = sold
        ? item.winningPrice()
        : item.startingPrice();

    priceLabel.setText(formatPrice(price));

    updateStatus(item.status());
    loadImage(item.imagePath());

    viewDetailsLink.setOnAction(
        event -> showDetails(item)
    );
  }

  private String formatPrice(long price) {
    return NumberFormat.getIntegerInstance(Locale.US)
        .format(price) + " VND";
  }

  private void updateStatus(SellingItem.Status status) {
    statusLabel.getStyleClass().removeAll(
        "selling-status-pending",
        "selling-status-active",
        "selling-status-sold",
        "selling-status-cancelled"
    );

    switch (status) {
      case PENDING -> {
        statusLabel.setText("PENDING REVIEW");
        statusLabel.getStyleClass().add(
            "selling-status-pending"
        );
      }
      case ACTIVE -> {
        statusLabel.setText("ACTIVE");
        statusLabel.getStyleClass().add(
            "selling-status-active"
        );
      }
      case SOLD -> {
        statusLabel.setText("SOLD");
        statusLabel.getStyleClass().add(
            "selling-status-sold"
        );
      }
      case CANCELLED -> {
        statusLabel.setText("CANCELLED");
        statusLabel.getStyleClass().add(
            "selling-status-cancelled"
        );
      }

      case ENDED -> {
        statusLabel.setText("ENDED");
        statusLabel.getStyleClass().add(
            "selling-status-cancelled"
        );
      }

      default -> {
      }
    }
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

    double targetWidth = 160;
    double targetHeight = 126;
    double targetRatio = targetWidth / targetHeight;

    double width = image.getWidth();
    double height = image.getHeight();

    double cropWidth = width;
    double cropHeight = height;

    if (width / height > targetRatio) {
      cropWidth = height * targetRatio;
    } else {
      cropHeight = width / targetRatio;
    }

    itemImageView.setImage(image);

    itemImageView.setViewport(new Rectangle2D(
        (width - cropWidth) / 2,
        (height - cropHeight) / 2,
        cropWidth,
        cropHeight
    ));

    itemImageView.setFitWidth(targetWidth);
    itemImageView.setFitHeight(targetHeight);
    itemImageView.setPreserveRatio(true);
    itemImageView.setSmooth(true);
  }

  private void showDetails(SellingItem item) {
    Alert alert = new Alert(Alert.AlertType.INFORMATION);

    alert.setTitle("AuctionFlow");
    alert.setHeaderText(item.name());

    alert.setContentText(
        "Category: " + item.category()
            + "\nAuction: " + item.sessionName()
            + "\nStarting price: "
            + formatPrice(item.startingPrice())
            + "\nStatus: " + statusLabel.getText()
    );

    alert.showAndWait();
  }
}