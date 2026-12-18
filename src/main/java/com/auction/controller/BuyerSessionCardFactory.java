package com.auction.controller;

import com.auction.ui.model.AuctionSession;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SessionFavoritesService;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.time.ZoneId;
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

/** Creates buyer-facing auction session cards. */
public final class BuyerSessionCardFactory {

  private static final DateTimeFormatter DATE_FORMAT =
      DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
          .withZone(ZoneId.systemDefault());

  private BuyerSessionCardFactory() {}

  /**
   * Creates a card for the supplied auction session.
   *
   * @param session auction session
   * @return configured session card
   */
  public static VBox createCard(AuctionSession session) {
    return createCard(session, null);
  }

  /** Creates a session card with a favorite-change callback. */
  public static VBox createCard(
      AuctionSession session,
      Runnable onFavoriteChanged) {
    try {
      FXMLLoader loader = new FXMLLoader(
          BuyerSessionCardFactory.class.getResource(
              "/com/auction/fxml/auction-card.fxml"));

      final VBox card = loader.load();

      Label codeLabel = (Label)
          loader.getNamespace().get("auctionCodeLabel");

      Label titleLabel = (Label)
          loader.getNamespace().get("auctionTitleLabel");

      Label dateLabel = (Label)
          loader.getNamespace().get("auctionDateLabel");

      final Label locationLabel = (Label)
          loader.getNamespace().get("locationLabel");

      final Label statusLabel = (Label)
          loader.getNamespace().get("statusLabel");

      final Label viewingTimesLabel = (Label)
          loader.getNamespace().get("viewingTimesLabel");

      final ImageView imageView = (ImageView)
          loader.getNamespace().get("auctionImageView");

      final Button browseButton = (Button)
          loader.getNamespace().get("browseButton");

      final Button favoriteButton = (Button)
          loader.getNamespace().get("favoriteButton");

      codeLabel.setText(String.format(
          Locale.ROOT, "ONLINE AUCTION AF-%03d", session.id()));

      titleLabel.setText(session.name());

      dateLabel.setText(
          DATE_FORMAT.format(session.startTimeUtc())
              + " – "
              + DATE_FORMAT.format(session.endTimeUtc()));

      locationLabel.setText(
          session.location() == null
              || session.location().isBlank()
              ? "Location to be announced"
              : session.location());

      viewingTimesLabel.setText(
          session.viewingTime() == null
              || session.viewingTime().isBlank()
              ? "Viewing time to be announced"
              : session.viewingTime());

      statusLabel.setText(session.displayStatusLabel());

      statusLabel.setVisible(true);
      statusLabel.setManaged(true);

      String imageName = switch (session.category()) {
        case "ART" -> "art1.jpg";
        case "JEWELRY" -> "jewel1.jpg";
        case "VEHICLE" -> "vehicle1.jpg";
        default -> "art1.jpg";
      };

      var imageUrl = BuyerSessionCardFactory.class.getResource(
          "/com/auction/image/auctions/" + imageName);

      if (imageUrl != null) {
        imageView.setImage(
            new Image(imageUrl.toExternalForm()));
      }

      imageView.setPreserveRatio(true);
      imageView.setSmooth(true);

      card.setMinWidth(0);
      card.setMaxWidth(Double.MAX_VALUE);

      card.widthProperty().addListener(
          (observable, oldWidth, newWidth) -> {
            double width = newWidth.doubleValue()
                - card.getInsets().getLeft()
                - card.getInsets().getRight();

            if (width > 0 && imageView.getImage() != null) {
              fitAuctionImage(
                  imageView, imageView.getImage(), width);
            }
          });

      if (imageView.getImage() != null) {
        fitAuctionImage(
            imageView, imageView.getImage(), 508);
      }

      favoriteButton.setVisible(true);
      favoriteButton.setManaged(true);

      updateFavoriteIcon(favoriteButton, session);

      favoriteButton.setOnAction(event -> {
        try {

          NavigationManager.requireLogin(() -> {

            SessionFavoritesService.toggle(
                UserSession.getUserId(), session);

            updateFavoriteIcon(
                favoriteButton, session);

            if (onFavoriteChanged != null) {
              onFavoriteChanged.run();
            }
          });

        } catch (IOException e) {
          throw new IllegalStateException(
              "Cannot open Sign In.", e);
        }
      });

      browseButton.setOnAction(
          event -> openSession(session));

      return card;

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot load auction session card.", e);
    }
  }

  private static void openSession(AuctionSession session) {
    try {
      NavigationManager
          .<AuctionSessionDetailController>push(
              "auction-session-detail.fxml",
              "Online Auction - " + session.name(),
              controller -> controller.setSession(session));

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot open auction session.", e);
    }
  }

  private static void fitAuctionImage(
      ImageView imageView,
      Image image,
      double width) {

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
        new Rectangle2D(x, y, cropWidth, cropHeight));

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
      Button button, AuctionSession session) {

    boolean saved = UserSession.isLoggedIn()
        && SessionFavoritesService.isFavorite(
        UserSession.getUserId(), session.id());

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
        saved ? "Remove from favorites"
            : "Add to favorites");
  }
}
