package com.auction.controller;

import com.auction.ui.model.Auction;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.MockFavoritesService;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;

/** Creates reusable auction cards for the buyer interface. */
public final class AuctionCardFactory {

  private static final DateTimeFormatter DATE_FORMAT =
      DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

  private AuctionCardFactory() {
  }

  /**
   * Creates an auction card with favorite actions.
   *
   * @param auction the auction to display
   * @param onFavoriteChanged callback invoked after a favorite changes
   * @return the configured auction card
   */
  public static VBox createAuctionCard(
      Auction auction,
      Runnable onFavoriteChanged
  ) {
    try {
      FXMLLoader loader = new FXMLLoader(
          AuctionCardFactory.class.getResource(
              "/com/auction/fxml/auction-card.fxml"
          )
      );

      final VBox card = loader.load();

      final ImageView imageView = (ImageView)
          loader.getNamespace().get("auctionImageView");

      final Label statusLabel = (Label)
          loader.getNamespace().get("statusLabel");

      Label codeLabel = (Label)
          loader.getNamespace().get("auctionCodeLabel");

      final Label dateLabel = (Label)
          loader.getNamespace().get("auctionDateLabel");

      Label titleLabel = (Label)
          loader.getNamespace().get("auctionTitleLabel");

      Label locationLabel = (Label)
          loader.getNamespace().get("locationLabel");

      codeLabel.setText("ONLINE AUCTION " + auction.id());

      titleLabel.setText(auction.title());

      locationLabel.setText(
          auction.location().toUpperCase(Locale.ENGLISH)
      );

      dateLabel.setText(
          auction.startTime().format(DATE_FORMAT)
              + " – "
              + auction.endTime().format(DATE_FORMAT)
      );

      statusLabel.setVisible(auction.isHappeningNow());
      statusLabel.setManaged(auction.isHappeningNow());

      Image image = new Image(
          AuctionCardFactory.class.getResource(
              auction.imagePath()
          ).toExternalForm()
      );

      imageView.setImage(image);

      card.setMinWidth(0);
      card.setMaxWidth(Double.MAX_VALUE);
      card.setMinHeight(Region.USE_PREF_SIZE);
      card.setPrefHeight(Region.USE_COMPUTED_SIZE);
      card.setMaxHeight(Region.USE_PREF_SIZE);

      card.widthProperty().addListener(
          (observable, oldWidth, newWidth) -> {
            double width = newWidth.doubleValue()
                - card.getInsets().getLeft()
                - card.getInsets().getRight();

            if (width > 0) {
              fitAuctionImage(imageView, image, width);
            }
          }
      );

      fitAuctionImage(imageView, image, 508);

      Button favoriteButton = (Button)
          loader.getNamespace().get("favoriteButton");

      updateFavoriteIcon(favoriteButton, auction);

      favoriteButton.setOnAction(event -> {
        if (!UserSession.isLoggedIn()) {
          try {
            NavigationManager.navigateProtected(
                "home.fxml",
                "Online Auction - Home",
                "home.fxml",
                "Online Auction - Home");

          } catch (IOException e) {
            throw new IllegalStateException(
                "Cannot open Sign In.", e);
          }

          return;
        }

        MockFavoritesService.toggle(
            UserSession.getUserId(), auction);

        updateFavoriteIcon(favoriteButton, auction);

        if (onFavoriteChanged != null) {
          onFavoriteChanged.run();
        }
      });

      return card;

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot load auction-card.fxml", e
      );
    }
  }

  private static void fitAuctionImage(
      ImageView imageView,
      Image image,
      double width
  ) {
    double height = width * 10.0 / 16.0;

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

    double x = (imageWidth - cropWidth) / 2;
    double y = (imageHeight - cropHeight) / 2;

    imageView.setViewport(
        new Rectangle2D(x, y, cropWidth, cropHeight)
    );

    imageView.setFitWidth(width);
    imageView.setFitHeight(height);
    imageView.setPreserveRatio(true);
    imageView.setSmooth(true);

    Rectangle clip = new Rectangle(width, height);

    clip.setArcWidth(16);
    clip.setArcHeight(16);

    imageView.setClip(clip);

    if (imageView.getParent() instanceof Region container) {
      container.setMinHeight(height);
      container.setPrefHeight(height);
      container.setMaxHeight(height);
    }
  }

  private static void updateFavoriteIcon(
      Button button, Auction auction) {

    boolean saved = UserSession.isLoggedIn()
        && MockFavoritesService.isFavorite(
        UserSession.getUserId(), auction.id());

    SVGPath heart = new SVGPath();

    heart.setContent(
        "M20.84 4.61 "
            + "A5.5 5.5 0 0 0 13.06 4.61 "
            + "L12 5.67 L10.94 4.61 "
            + "A5.5 5.5 0 0 0 3.16 12.39 "
            + "L12 21.23 L20.84 12.39 "
            + "A5.5 5.5 0 0 0 20.84 4.61 Z");

    heart.setStroke(Color.web("#142B50"));
    heart.setStrokeWidth(1.8);

    heart.setFill(saved
        ? Color.web("#142B50")
        : Color.TRANSPARENT);

    button.setGraphic(heart);

    button.setAccessibleText(
        saved ? "Remove from favorites" : "Add to favorites");
  }
}
