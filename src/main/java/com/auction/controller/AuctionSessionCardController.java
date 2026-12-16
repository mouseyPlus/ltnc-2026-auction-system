package com.auction.controller;

import com.auction.ui.model.AuctionSession;
import java.net.URL;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;

/**
 * Controls an auction session card in the seller interface.
 */
public class AuctionSessionCardController {

  private static final ZoneId ZONE = ZoneId.systemDefault();

  private static final DateTimeFormatter DATE_FORMAT =
      DateTimeFormatter.ofPattern("dd MMMM yyyy", Locale.ENGLISH)
          .withZone(ZONE);

  private static final DateTimeFormatter TIME_FORMAT =
      DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
          .withZone(ZONE);

  private static final DateTimeFormatter DEADLINE_FORMAT =
      DateTimeFormatter.ofPattern("dd MMMM yyyy, h:mm a", Locale.ENGLISH)
          .withZone(ZONE);

  @FXML private HBox sessionCard;
  @FXML private ImageView sessionImageView;
  @FXML private Label sessionDateLabel;
  @FXML private Label sessionNameLabel;
  @FXML private Label sessionTimeLabel;
  @FXML private Label submissionDeadlineLabel;
  @FXML private ProgressBar capacityProgressBar;
  @FXML private Label availableLotsLabel;
  @FXML private Label lotCountLabel;
  @FXML private RadioButton sessionRadioButton;

  /**
   * Displays the supplied auction session.
   *
   * @param session auction session to display
   * @param toggleGroup shared session selection group
   */
  public void setSession(
      AuctionSession session, ToggleGroup toggleGroup) {

    sessionDateLabel.setText(
        String.format(Locale.ENGLISH, "AF-%03d", session.id())
            + " · "
            + DATE_FORMAT.format(session.startTimeUtc())
            .toUpperCase(Locale.ENGLISH));

    sessionNameLabel.setText(session.name());

    sessionTimeLabel.setText(
        TIME_FORMAT.format(session.startTimeUtc())
            + " – "
            + TIME_FORMAT.format(session.endTimeUtc()));

    submissionDeadlineLabel.setText(
        "Submission deadline: "
            + DEADLINE_FORMAT.format(session.submissionDeadlineUtc()));

    capacityProgressBar.setProgress(session.capacityProgress());

    lotCountLabel.setText(
        session.currentLots() + " / " + session.maxLots() + " lots");

    loadImage(session.category());

    sessionRadioButton.setToggleGroup(toggleGroup);
    sessionRadioButton.setUserData(session);

    boolean selectable = session.isSelectable();

    sessionRadioButton.setDisable(!selectable);

    sessionCard.getStyleClass().removeAll(
        "auction-session-card-selected",
        "auction-session-card-full");

    if (!selectable) {
      sessionCard.getStyleClass().add("auction-session-card-full");

      availableLotsLabel.setText(
          session.isFull() ? "Fully booked" : "Submissions closed");

      availableLotsLabel.setStyle("-fx-text-fill: #888888;");
      sessionImageView.setOpacity(0.5);

    } else {
      int available = session.availableLots();

      availableLotsLabel.setText(
          available + (available == 1
              ? " space available" : " spaces available"));

      sessionImageView.setOpacity(1.0);
    }

    sessionRadioButton.selectedProperty().addListener(
        (observable, oldValue, selected) -> {
          sessionCard.getStyleClass().remove(
              "auction-session-card-selected");

          if (selected) {
            sessionCard.getStyleClass().add(
                "auction-session-card-selected");
          }
        });

    sessionCard.setOnMouseClicked(event -> {
      if (session.isSelectable()) {
        sessionRadioButton.setSelected(true);
      }
    });
  }

  private void loadImage(String category) {
    String imageName = switch (category) {
      case "ART" -> "art1.jpg";
      case "JEWELRY" -> "jewel1.jpg";
      case "VEHICLE" -> "vehicle1.jpg";
      default -> "art1.jpg";
    };

    URL imageUrl = getClass().getResource(
        "/com/auction/image/auctions/" + imageName);

    if (imageUrl != null) {
      sessionImageView.setImage(
          new Image(imageUrl.toExternalForm()));
    }
  }
}