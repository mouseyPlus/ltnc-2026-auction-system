package com.auction.controller;

import com.auction.ui.model.AuctionSession;
import java.net.URL;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.VBox;

/**
 * Controls a read-only auction session card on the buyer Home screen.
 */
public class SessionHomeCardController {

  /** Tooltip shown while session browsing is not implemented. */
  public static final String BROWSE_UNAVAILABLE_MESSAGE =
      "Session browsing is not available yet.";

  /** Tooltip shown because session favorites are not implemented. */
  public static final String FAVORITE_UNAVAILABLE_MESSAGE =
      "Session favorites are not available yet.";

  /** Placeholder displayed for unconfigured session-level details. */
  public static final String MISSING_VALUE_PLACEHOLDER = "TBA";

  private static final ZoneId ZONE = ZoneId.systemDefault();

  private static final DateTimeFormatter DATE_FORMAT =
      DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

  @FXML private VBox sessionCard;
  @FXML private ImageView sessionImageView;
  @FXML private Label statusLabel;
  @FXML private Label sessionCodeLabel;
  @FXML private Label sessionDateLabel;
  @FXML private Label sessionTitleLabel;
  @FXML private Label categoryLabel;
  @FXML private Label lotCountLabel;
  @FXML private Label locationLabel;
  @FXML private Label viewingTimesLabel;
  @FXML private Button browseButton;
  @FXML private Button favoriteButton;

  private AuctionSession session;
  private Consumer<AuctionSession> onBrowse;

  @FXML
  private void initialize() {
    browseButton.setOnAction(event -> {
      if (session != null && onBrowse != null) {
        onBrowse.accept(session);
      }
    });
    favoriteButton.setTooltip(new Tooltip(FAVORITE_UNAVAILABLE_MESSAGE));
    updateBrowseButtonState();
  }

  /**
   * Displays the supplied auction session using only session-level fields.
   *
   * @param session auction session to display
   */
  public void setSession(AuctionSession session) {
    this.session = Objects.requireNonNull(session, "session");

    String status = formatStatus(session);
    statusLabel.setText(status);
    statusLabel.setVisible(!status.isEmpty());
    statusLabel.setManaged(!status.isEmpty());

    sessionCodeLabel.setText(formatSessionCode(session));
    sessionDateLabel.setText(formatDateRange(session.startTimeUtc(), session.endTimeUtc(), ZONE));
    sessionTitleLabel.setText(session.name());
    categoryLabel.setText(formatCategory(session.category()));
    lotCountLabel.setText(formatLotCount(session));
    locationLabel.setText(formatLocation(session.location()));
    viewingTimesLabel.setText(formatViewingTime(session.viewingTime()));

    loadImage(session.category());
  }

  /**
   * Registers the callback used when the buyer selects Browse.
   *
   * <p>When no callback is registered, the Browse button stays disabled with
   * an explanatory tooltip.</p>
   *
   * @param onBrowse callback receiving the selected session, or {@code null}
   *     to keep session browsing disabled
   */
  public void setOnBrowse(Consumer<AuctionSession> onBrowse) {
    this.onBrowse = onBrowse;
    updateBrowseButtonState();
  }

  /**
   * Returns the session currently displayed by this card.
   *
   * @return the displayed session, or {@code null} before {@link #setSession}
   */
  public AuctionSession getSession() {
    return session;
  }

  private void updateBrowseButtonState() {
    if (browseButton == null) {
      return;
    }
    boolean available = onBrowse != null;
    browseButton.setDisable(!available);
    browseButton.setTooltip(
        new Tooltip(available ? "Browse session lots" : BROWSE_UNAVAILABLE_MESSAGE));
  }

  private void loadImage(String category) {
    URL imageUrl = getClass().getResource(imagePathForCategory(category));
    if (imageUrl != null) {
      sessionImageView.setImage(new Image(imageUrl.toExternalForm()));
    }
  }

  /**
   * Formats the session code from the persisted session ID.
   *
   * @param session auction session
   * @return display code for the session
   */
  static String formatSessionCode(AuctionSession session) {
    return String.format(Locale.ENGLISH, "ONLINE AUCTION AF-%03d", session.id());
  }

  /**
   * Formats the session schedule range in the supplied time zone.
   *
   * @param startTimeUtc session start instant
   * @param endTimeUtc session end instant
   * @param zone display time zone
   * @return formatted date range
   */
  static String formatDateRange(
      Instant startTimeUtc, Instant endTimeUtc, ZoneId zone) {
    DateTimeFormatter formatter = DATE_FORMAT.withZone(zone);
    return formatter.format(startTimeUtc) + " – " + formatter.format(endTimeUtc);
  }

  /**
   * Formats the session lifecycle status for the card badge.
   *
   * @param session auction session
   * @return uppercase status, or an empty string when unavailable
   */
  static String formatStatus(AuctionSession session) {
    String status = session.status();
    if (status == null || status.isBlank()) {
      return "";
    }
    return status.trim().toUpperCase(Locale.ENGLISH);
  }

  /**
   * Formats the session category for display.
   *
   * @param category session category
   * @return display category or the missing-value placeholder
   */
  static String formatCategory(String category) {
    if (category == null || category.isBlank()) {
      return MISSING_VALUE_PLACEHOLDER;
    }
    return switch (category.trim().toUpperCase(Locale.ENGLISH)) {
      case "ART" -> "Art";
      case "JEWELRY" -> "Jewelry";
      case "VEHICLE" -> "Vehicles";
      default -> category.trim();
    };
  }

  /**
   * Formats the occupied and total lot capacity of the session.
   *
   * @param session auction session
   * @return lot count and capacity text
   */
  static String formatLotCount(AuctionSession session) {
    return session.currentLots() + " / " + session.maxLots() + " lots";
  }

  /**
   * Formats the session-level location.
   *
   * @param location session location, may be {@code null}
   * @return uppercase location or the missing-value placeholder
   */
  static String formatLocation(String location) {
    if (location == null || location.isBlank()) {
      return MISSING_VALUE_PLACEHOLDER;
    }
    return location.trim().toUpperCase(Locale.ENGLISH);
  }

  /**
   * Formats the session-level viewing-time information.
   *
   * @param viewingTime session viewing time, may be {@code null}
   * @return viewing time or the missing-value placeholder
   */
  static String formatViewingTime(String viewingTime) {
    if (viewingTime == null || viewingTime.isBlank()) {
      return MISSING_VALUE_PLACEHOLDER;
    }
    return viewingTime.trim();
  }

  /**
   * Maps a session category to its cover image resource path.
   *
   * @param category session category
   * @return classpath image path
   */
  static String imagePathForCategory(String category) {
    String imageName = switch (category == null
        ? ""
        : category.trim().toUpperCase(Locale.ENGLISH)) {
      case "JEWELRY" -> "jewel1.jpg";
      case "VEHICLE" -> "vehicle1.jpg";
      default -> "art1.jpg";
    };
    return "/com/auction/image/auctions/" + imageName;
  }
}
