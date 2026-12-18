package com.auction.controller;

import com.auction.ui.navigation.NavigationManager;
import java.io.IOException;
import java.text.NumberFormat;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;

/**
 * Controls the submission confirmation page.
 */
public class SubmissionSuccessController {

  @FXML
  private Button closeButton;

  @FXML
  private ImageView summaryImageView;

  @FXML
  private Label summaryCategoryLabel;

  @FXML
  private Label summaryItemNameLabel;

  @FXML
  private Label summarySessionNameLabel;

  @FXML
  private Label summaryPriceLabel;

  @FXML
  private Button viewMySellingButton;

  @FXML
  private Button sellAnotherItemButton;

  @FXML
  private Hyperlink backToAuctionsLink;

  @FXML
  private void initialize() {
    closeButton.setOnAction(event -> openMySelling());

    viewMySellingButton.setOnAction(
        event -> openMySelling()
    );

    sellAnotherItemButton.setOnAction(
        event -> openSellForm()
    );

    backToAuctionsLink.setOnAction(
        event -> openAuctions()
    );
  }

  /**
   * Displays the submitted lot information.
   *
   * @param category the item category
   * @param itemName the item name
   * @param sessionName the auction session name
   * @param startingPrice the starting price
   * @param coverImage the selected cover image
   */
  public void setSubmissionData(
      String category,
      String itemName,
      String sessionName,
      long startingPrice,
      Image coverImage
  ) {
    summaryCategoryLabel.setText(
        category.toUpperCase(Locale.ROOT)
    );

    summaryItemNameLabel.setText(itemName);
    summarySessionNameLabel.setText(sessionName);

    summaryPriceLabel.setText(
        NumberFormat.getIntegerInstance(Locale.US)
            .format(startingPrice) + " VND"
    );

    updateCoverImage(coverImage);
  }

  private void updateCoverImage(Image image) {
    if (image == null || image.isError()
        || image.getWidth() <= 0
        || image.getHeight() <= 0) {
      summaryImageView.setImage(null);
      return;
    }

    double cropSize = Math.min(
        image.getWidth(),
        image.getHeight()
    );

    summaryImageView.setImage(image);

    summaryImageView.setViewport(new Rectangle2D(
        (image.getWidth() - cropSize) / 2,
        (image.getHeight() - cropSize) / 2,
        cropSize,
        cropSize
    ));

    summaryImageView.setFitWidth(120);
    summaryImageView.setFitHeight(120);
    summaryImageView.setPreserveRatio(true);
    summaryImageView.setSmooth(true);
  }

  private void openMySelling() {
    navigate(
        "my-selling.fxml",
        "Online Auction - My Selling"
    );
  }

  private void openSellForm() {
    navigate(
        "sell-form.fxml",
        "Online Auction - Submit a Lot"
    );
  }

  private void openAuctions() {
    navigate(
        "home.fxml",
        "Online Auction - Home"
    );
  }

  private void navigate(String page, String title) {
    try {
      NavigationManager.navigate(page, title);
    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot open " + page, e
      );
    }
  }
}