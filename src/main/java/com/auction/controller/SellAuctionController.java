package com.auction.controller;

import com.auction.ui.model.AuctionSession;
import com.auction.ui.service.AuctionSessionService;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketAuctionSessionService;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.DateCell;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Controls auction session selection in the seller form.
 */
public class SellAuctionController {

  private static final ZoneId ZONE = ZoneId.systemDefault();

  private static final DateTimeFormatter DATE_FORMAT =
      DateTimeFormatter.ofPattern(
              "dd MMMM yyyy · h:mm a", Locale.ENGLISH)
          .withZone(ZONE);

  @FXML private DatePicker auctionDatePicker;
  @FXML private Button allDatesButton;
  @FXML private Label selectedCategoryLabel;
  @FXML private Label sessionCountLabel;
  @FXML private VBox sessionListBox;
  @FXML private HBox selectedSessionBox;
  @FXML private Label selectedSessionNameLabel;
  @FXML private Label selectedSessionDateLabel;

  private final AuctionSessionService sessionService =
          new SocketAuctionSessionService();

  private final ToggleGroup sessionToggleGroup = new ToggleGroup();

  private List<AuctionSession> allSessions = List.of();
  private AuctionSession selectedSession;
  private String selectedCategory = "";
  private final AtomicLong sessionLoadVersion = new AtomicLong();

  private final Consumer<Long> sessionListUpdateListener =
          ignoredSessionId -> loadSessions();

  @FXML
  private void initialize() {
    selectedSessionBox.setVisible(false);
    selectedSessionBox.setManaged(false);

    setupDatePicker();
    setupSelectionListener();

    allDatesButton.setOnAction(event ->
        auctionDatePicker.setValue(null));

    auctionDatePicker.valueProperty().addListener(
        (observable, oldValue, newValue) -> renderSessions());
  }

  /**
   * Activates session-list notifications while the auction step is displayed.
   */
  public void activate() {
    SocketAuctionService.addSessionListListener(sessionListUpdateListener);
  }

  /**
   * Deactivates session-list notifications when leaving the auction step.
   */
  public void deactivate() {
    SocketAuctionService.removeSessionListListener(sessionListUpdateListener);
    sessionLoadVersion.incrementAndGet();
  }

  /**
   * Sets the item category and loads matching auction sessions.
   *
   * @param category selected item category
   */
  public void setCategory(String category) {
    String newCategory = switch (category) {
      case "Art" -> "ART";
      case "Jewelry" -> "JEWELRY";
      case "Vehicles" -> "VEHICLE";
      default -> "";
    };

    boolean categoryChanged =
        !newCategory.equals(selectedCategory);

    selectedCategory = newCategory;

    selectedCategoryLabel.setText("Category: " + category);

    if (categoryChanged) {
      selectedSession = null;
      sessionToggleGroup.selectToggle(null);
      auctionDatePicker.setValue(null);
    }

    loadSessions();
  }

  private void loadSessions() {
    long version = sessionLoadVersion.incrementAndGet();

    Task<List<AuctionSession>> task = new Task<>() {
      @Override
      protected List<AuctionSession> call() throws Exception {
        return sessionService.listSessions();
      }
    };

    task.setOnSucceeded(event -> {
      if (version != sessionLoadVersion.get()) {
        return;
      }

      allSessions = task.getValue();
      renderSessions();
    });

    task.setOnFailed(event -> {
      if (version != sessionLoadVersion.get()) {
        return;
      }

      allSessions = List.of();
      renderSessions();
      showMessage("Unable to load auction sessions.");
    });

    Thread loader = new Thread(task, "auction-session-loader");
    loader.setDaemon(true);
    loader.start();
  }

  private List<AuctionSession> getMatchingSessions() {
    return allSessions.stream()
        .filter(session ->
            session.category().equals(selectedCategory))
        .filter(AuctionSession::isSubmissionOpen)
        .sorted(Comparator.comparing(
            AuctionSession::startTimeUtc))
        .toList();
  }

  private LocalDate getSessionDate(AuctionSession session) {
    return session.startTimeUtc()
        .atZone(ZONE)
        .toLocalDate();
  }

  private void setupDatePicker() {
    auctionDatePicker.setEditable(false);

    auctionDatePicker.setDayCellFactory(picker ->
        new DateCell() {
          @Override
          public void updateItem(LocalDate date, boolean empty) {
            super.updateItem(date, empty);

            getStyleClass().remove("auction-available-day");

            setDisable(empty || date == null
                || date.isBefore(LocalDate.now()));

            if (!empty && date != null) {
              boolean hasSessions = getMatchingSessions()
                  .stream()
                  .anyMatch(session ->
                      getSessionDate(session).equals(date));

              if (hasSessions) {
                getStyleClass().add("auction-available-day");
              }
            }
          }
        });
  }

  private void setupSelectionListener() {
    sessionToggleGroup.selectedToggleProperty().addListener(
        (observable, oldToggle, newToggle) -> {
          selectedSession = newToggle == null
              ? null
              : (AuctionSession) newToggle.getUserData();

          updateSelectedSession();
        });
  }

  private void renderSessions() {
    final Long previousId = selectedSession == null
        ? null : selectedSession.id();

    sessionToggleGroup.selectToggle(null);
    sessionToggleGroup.getToggles().clear();
    sessionListBox.getChildren().clear();

    LocalDate selectedDate = auctionDatePicker.getValue();

    List<AuctionSession> filteredSessions =
        getMatchingSessions().stream()
            .filter(session -> selectedDate == null
                || getSessionDate(session).equals(selectedDate))
            .toList();

    int count = filteredSessions.size();

    sessionCountLabel.setText(count
        + (count == 1
        ? " auction session found"
        : " auction sessions found"));

    if (filteredSessions.isEmpty()) {
      showMessage("No auction sessions available for this date.");
      return;
    }

    for (AuctionSession session : filteredSessions) {
      try {
        FXMLLoader loader = new FXMLLoader(
            getClass().getResource(
                "/com/auction/fxml/auction-session-card.fxml"));

        Parent card = loader.load();

        AuctionSessionCardController controller =
            loader.getController();

        controller.setSession(session, sessionToggleGroup);

        sessionListBox.getChildren().add(card);

      } catch (IOException exception) {
        exception.printStackTrace();
        showMessage("Unable to display an auction session.");
      }
    }

    if (previousId != null) {
      sessionToggleGroup.getToggles().stream()
          .filter(toggle ->
              toggle.getUserData() instanceof AuctionSession session
                  && session.id() == previousId
                  && session.isSelectable())
          .findFirst()
          .ifPresent(sessionToggleGroup::selectToggle);
    }
  }

  private void updateSelectedSession() {
    boolean hasSelection = selectedSession != null;

    selectedSessionBox.setVisible(hasSelection);
    selectedSessionBox.setManaged(hasSelection);

    if (hasSelection) {
      selectedSessionNameLabel.setText(selectedSession.name());

      selectedSessionDateLabel.setText(
          DATE_FORMAT.format(selectedSession.startTimeUtc()));
    }
  }

  private void showMessage(String message) {
    Label label = new Label(message);

    label.setWrapText(true);
    label.setStyle(
        "-fx-font-family: 'Inter 18pt';"
            + "-fx-font-size: 14px;"
            + "-fx-text-fill: #888888;"
            + "-fx-padding: 24 0 24 0;");

    sessionListBox.getChildren().add(label);
  }

  public AuctionSession getSelectedSession() {
    return selectedSession;
  }

  public boolean isValid() {
    return selectedSession != null
        && selectedSession.isSelectable();
  }
}