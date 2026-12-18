package com.auction.controller;

import com.auction.enums.AuctionStatus;
import com.auction.ui.model.AuctionSession;
import com.auction.ui.service.SessionFavoritesService;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketClientManager;
import java.io.IOException;
import java.text.Normalizer;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.ParallelTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.CustomMenuItem;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelReader;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

/**
 * Handles the auction home screen, calendar, and filtering.
 */
public class HomeController {

  @FXML
  private VBox monthSidebar;

  @FXML
  private GridPane auctionGrid;

  @FXML
  private ScrollPane mainScrollPane;

  @FXML
  private VBox pageContent;

  @FXML
  private VBox heroSection;

  @FXML
  private HBox filterBar;

  @FXML
  private StackPane bannerStackPane;

  @FXML
  private ImageView bannerImageView;

  @FXML
  private VBox bannerTextBox;

  @FXML
  private Label bannerTitleLabel;

  @FXML
  private Label bannerDescriptionLabel;

  @FXML
  private Button bannerPreviousButton;

  @FXML
  private Button bannerNextButton;

  @FXML
  private Circle bannerDot1;

  @FXML
  private Circle bannerDot2;

  @FXML
  private Circle bannerDot3;

  @FXML
  private HBox auctionContent;

  @FXML
  private MenuButton statusMenuButton;

  @FXML
  private MenuButton locationMenuButton;

  @FXML
  private MenuButton categoryMenuButton;

  @FXML
  private HeaderController headerController;

  @FXML
  private Region bannerGradient;

  @FXML
  private ImageView bannerSecondImageView;

  @FXML
  private Region bannerSecondGradient;

  private final Set<AuctionStatus> selectedStatuses = new HashSet<>();
  private final Set<String> selectedLocations = new HashSet<>();
  private final Set<String> selectedCategories = new HashSet<>();

  private List<AuctionSession> allAuctions = List.of();
  private boolean loadingAuctions;
  private boolean auctionLoadFailed;
  private List<AuctionStatus> renderedStatuses = List.of();

  private static final DateTimeFormatter DATE_FORMAT =
      DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

  private YearMonth startMonth = YearMonth.now();
  private YearMonth selectedMonth = YearMonth.now();

  private static final int MONTH_COUNT = 7;

  private static final DateTimeFormatter MONTH_FORMAT =
      DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH);

  @FXML
  private void initialize() {
    setupBanner();

    setupFilters();
    renderMonths();
    renderAuctions();
    setupStickyScroll();

    headerController.setCurrentPage(
        "home.fxml", "Online Auction - Home");
    loadAuctions();

    headerController.setSearchHandler(this::applySearch);
    Timeline statusTimer = new Timeline(new KeyFrame(Duration.seconds(1), event -> {
      if (!renderedStatuses.equals(currentStatuses())) {
        renderAuctions();
      }
    }));
    statusTimer.setCycleCount(Timeline.INDEFINITE);
    auctionGrid.sceneProperty().addListener((obs, oldScene, newScene) -> {
      if (newScene == null) {
        statusTimer.stop();
      } else {
        renderAuctions();
        statusTimer.play();
      }
    });
    if (auctionGrid.getScene() != null) {
      statusTimer.play();
    }
  }

  private String searchKeyword = "";

  private void setupBanner() {
    bannerImages = new Image[BANNER_IMAGES.length];
    bannerGradients = new LinearGradient[BANNER_IMAGES.length];

    for (int i = 0; i < BANNER_IMAGES.length; i++) {
      bannerImages[i] = new Image(
          getClass().getResource(
              BANNER_IMAGES[i]
          ).toExternalForm()
      );

      bannerGradients[i] = createBannerGradient(
          bannerImages[i]
      );
    }

    bannerImageView.setManaged(false);
    bannerImageView.setPreserveRatio(false);
    bannerImageView.setSmooth(true);

    bannerSecondImageView.setManaged(false);
    bannerSecondImageView.setPreserveRatio(false);
    bannerSecondImageView.setSmooth(true);
    bannerSecondImageView.setOpacity(0);

    bannerSecondGradient.setOpacity(0);

    bannerImageView.setOpacity(1);
    bannerGradient.setOpacity(1);

    bannerImageView.setMouseTransparent(true);
    bannerSecondImageView.setMouseTransparent(true);

    bannerGradient.setMouseTransparent(true);
    bannerSecondGradient.setMouseTransparent(true);

    bannerPreviousButton.setOnAction(event ->
        changeBanner(currentBannerIndex - 1)
    );

    bannerNextButton.setOnAction(event ->
        changeBanner(currentBannerIndex + 1)
    );

    bannerDot1.setOnMouseClicked(event -> changeBanner(0));
    bannerDot2.setOnMouseClicked(event -> changeBanner(1));
    bannerDot3.setOnMouseClicked(event -> changeBanner(2));

    bannerStackPane.widthProperty().addListener(
        (obs, oldWidth, newWidth) -> fitBannerImage()
    );

    bannerStackPane.heightProperty().addListener(
        (obs, oldHeight, newHeight) -> fitBannerImage()
    );

    showBanner(0);

    setupBannerTimeline();
  }

  private void renderMonths() {
    monthSidebar.getChildren().clear();

    Button previousButton = new Button("‹");
    Button nextButton = new Button("›");

    previousButton.setStyle(
        "-fx-background-color: transparent;"
            + "-fx-font-size: 24px;"
            + "-fx-cursor: hand;"
    );

    nextButton.setStyle(
        "-fx-background-color: transparent;"
            + "-fx-font-size: 24px;"
            + "-fx-cursor: hand;"
    );

    Label calendarLabel = new Label("Auction calendar");

    calendarLabel.setStyle(
        "-fx-font-size: 12px;"
            + "-fx-text-fill: #888888;"
    );

    HBox navigation = new HBox(
        15, previousButton, calendarLabel, nextButton
    );

    navigation.setAlignment(Pos.CENTER);

    previousButton.setOnAction(event -> {
      startMonth = startMonth.minusMonths(1);
      renderMonths();
    });

    nextButton.setOnAction(event -> {
      startMonth = startMonth.plusMonths(1);
      renderMonths();
    });

    monthSidebar.getChildren().add(navigation);

    for (int i = 0; i < MONTH_COUNT; i++) {
      YearMonth month = startMonth.plusMonths(i);
      addMonthRow(month, i);
    }


  }

  private void addMonthRow(YearMonth month, int index) {
    try {
      FXMLLoader loader = new FXMLLoader(
          getClass().getResource(
              "/com/auction/fxml/month-row.fxml"
          )
      );

      final HBox row = loader.load();

      Label monthLabel = (Label)
          loader.getNamespace().get("monthLabel");

      Label yearLabel = (Label)
          loader.getNamespace().get("yearLabel");

      Region indicator = (Region)
          loader.getNamespace().get("selectionIndicator");

      monthLabel.setText(month.format(MONTH_FORMAT));

      yearLabel.setText(
          index == 0 || month.getMonthValue() == 1
              ? String.valueOf(month.getYear())
              : ""
      );

      boolean selected = month.equals(selectedMonth);

      indicator.setStyle(
          selected
              ? "-fx-background-color: #142B50;"
              : "-fx-background-color: transparent;"
      );

      monthLabel.setTextFill(
          javafx.scene.paint.Color.web(
              selected ? "#171717" : "#888888"
          )
      );

      row.setCursor(Cursor.HAND);

      row.setOnMouseClicked(event -> {
        selectedMonth = month;
        renderMonths();
        renderAuctions();
      });

      monthSidebar.getChildren().add(row);

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot load month-row.fxml", e
      );
    }
  }

  private List<AuctionStatus> currentStatuses() {
    return allAuctions.stream().map(AuctionSession::displayStatus).toList();
  }

  private void renderAuctions() {
    renderedStatuses = currentStatuses();
    auctionGrid.getChildren().clear();

    if (loadingAuctions) {
      showAuctionMessage("Loading auctions...");
      return;
    }

    if (auctionLoadFailed) {
      showAuctionMessage(
          "Unable to load auctions. Please try again.");
      return;
    }

    ZoneId zone = ZoneId.systemDefault();

    List<AuctionSession> sessions = allAuctions.stream()
        .filter(session ->
            session.startTimeUtc().isBefore(
                selectedMonth.plusMonths(1)
                    .atDay(1)
                    .atStartOfDay(zone)
                    .toInstant())
                &&
                session.endTimeUtc().isAfter(
                    selectedMonth.atDay(1)
                        .atStartOfDay(zone)
                        .toInstant()))
        .filter(session ->
            selectedStatuses.isEmpty()
                || selectedStatuses.stream().anyMatch(
                status -> status == session.displayStatus()))
        .filter(session ->
            selectedCategories.isEmpty()
                || selectedCategories.contains(
                formatCategory(session.category())))
        .filter(this::matchesLocation)
        .filter(this::matchesSearch)
        .toList();

    for (int i = 0; i < sessions.size(); i++) {
      VBox card = BuyerSessionCardFactory.createCard(
          sessions.get(i));

      auctionGrid.add(card, i % 2, i / 2);
    }

    if (sessions.isEmpty()) {
      showAuctionMessage(
          "No auctions match your selection.");
    }
  }

  private void setupStickyScroll() {
    filterBar.setViewOrder(-2);
    monthSidebar.setViewOrder(-1);

    mainScrollPane.vvalueProperty().addListener(
        (obs, oldValue, newValue) -> updateStickyScroll()
    );

    mainScrollPane.viewportBoundsProperty().addListener(
        (obs, oldValue, newValue) -> updateStickyScroll()
    );

    pageContent.heightProperty().addListener(
        (obs, oldValue, newValue) -> updateStickyScroll()
    );
  }

  private void updateStickyScroll() {
    double scrollableHeight = Math.max(
        0,
        pageContent.getHeight()
            - mainScrollPane.getViewportBounds().getHeight()
    );

    double scrollY = mainScrollPane.getVvalue()
        * scrollableHeight;

    double filterY = filterBar.getLayoutY();

    filterBar.setTranslateY(
        Math.max(0, scrollY - filterY)
    );

    double sidebarY = auctionContent.getLayoutY()
        + monthSidebar.getLayoutY();

    double sidebarOffset = Math.max(
        0,
        scrollY + filterBar.getHeight() + 40 - sidebarY
    );

    monthSidebar.setTranslateY(sidebarOffset);
  }

  private void setupFilters() {
    statusMenuButton.getItems().clear();
    locationMenuButton.getItems().clear();
    categoryMenuButton.getItems().clear();

    addFilterOption(statusMenuButton, "Filters",
        "Upcoming", AuctionStatus.OPEN, selectedStatuses);

    addFilterOption(statusMenuButton, "Filters",
        "Happening now", AuctionStatus.RUNNING, selectedStatuses);

    addFilterOption(statusMenuButton, "Filters",
        "Ended", AuctionStatus.FINISHED, selectedStatuses);

    addFilterOption(statusMenuButton, "Filters",
        "Cancelled", AuctionStatus.CANCELED, selectedStatuses);

    for (String location : List.of(
        "Hanoi",
        "Ho Chi Minh City",
        "Hai Phong",
        "Da Nang",
        "Can Tho"
    )) {
      addFilterOption(locationMenuButton, "Location",
          location, location, selectedLocations);
    }

    locationMenuButton.setDisable(false);
    locationMenuButton.setOpacity(1.0);

    for (String category : List.of(
        "Art", "Jewelry", "Vehicles"
    )) {
      addFilterOption(categoryMenuButton, "Category",
          category, category, selectedCategories);
    }

    refreshLocationFilter();
  }

  private void refreshLocationFilter() {
    Set<String> previouslySelected = Set.copyOf(selectedLocations);

    locationMenuButton.getItems().clear();
    selectedLocations.clear();

    for (String location : locationOptions(allAuctions)) {
      String normalized = normalizeLocation(location);
      boolean previouslyChosen = previouslySelected.stream()
          .anyMatch(selected -> normalized.equals(
              normalizeLocation(selected)));

      if (previouslyChosen) {
        selectedLocations.add(location);
      }

      addFilterOption(locationMenuButton, "Location",
          location, location, selectedLocations);
    }

    updateFilterButtonText(
        locationMenuButton, "Location", selectedLocations);
  }

  /**
   * Builds the location filter options from locations actually present in the
   * sessions returned by the server. Multiple locations in one field may be
   * separated by commas, semicolons, slashes, or vertical bars.
   */
  private List<String> locationOptions(List<AuctionSession> sessions) {
    Set<String> locations = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    if (sessions == null) {
      return List.of();
    }

    for (AuctionSession session : sessions) {
      if (session == null || session.location() == null
          || session.location().isBlank()) {
        continue;
      }
      for (String part : session.location().split("[,;/|]")) {
        String location = part.strip();
        if (!location.isEmpty()) {
          locations.add(location);
        }
      }
    }
    return List.copyOf(locations);
  }

  /** Normalizes a location so equivalent spellings compare consistently. */
  private String normalizeLocation(String value) {
    if (value == null) {
      return "";
    }
    return Normalizer.normalize(value, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "")
        .toLowerCase(Locale.ROOT)
        .replace('đ', 'd')
        .strip();
  }

  /** Updates a filter button label while preserving its default label. */
  private <T> void updateFilterButtonText(
      MenuButton menuButton, String defaultText, Set<T> selectedValues) {
    menuButton.setText(selectedValues.isEmpty()
        ? defaultText
        : defaultText + " (" + selectedValues.size() + ")");
  }

  private <T> void addFilterOption(
      MenuButton menuButton,
      String defaultText,
      String text,
      T value,
      Set<T> selectedValues
  ) {
    CheckBox checkBox = new CheckBox(text);

    checkBox.getStyleClass().add("filter-checkbox");

    checkBox.setMaxWidth(Double.MAX_VALUE);
    checkBox.setSelected(selectedValues.contains(value));

    HBox row = new HBox(checkBox);

    row.setAlignment(Pos.CENTER_LEFT);
    row.setPrefWidth(300);
    row.getStyleClass().add("filter-option");

    CustomMenuItem item = new CustomMenuItem(row);

    item.setHideOnClick(false);
    item.getStyleClass().add("filter-menu-item");

    checkBox.selectedProperty().addListener(
        (obs, oldValue, selected) -> {
          if (selected) {
            selectedValues.add(value);
          } else {
            selectedValues.remove(value);
          }

          menuButton.setText(
              selectedValues.isEmpty()
                  ? defaultText
                  : defaultText + " ("
                  + selectedValues.size() + ")"
          );

          renderAuctions();
        }
    );

    menuButton.getItems().add(item);
  }

  private void loadAuctions() {
    loadingAuctions = true;
    auctionLoadFailed = false;
    renderAuctions();

    Task<List<AuctionSession>> task = new Task<>() {
      @Override
      protected List<AuctionSession> call() throws Exception {
        SocketClientManager.connect(
            System.getProperty("auction.host", "127.0.0.1"),
            Integer.getInteger("auction.port", 8080));

        return SocketAuctionService.listAuctionSessions();
      }
    };

    task.setOnSucceeded(event -> {
      allAuctions = task.getValue();
      refreshLocationFilter();

      SessionFavoritesService.refreshSessions(allAuctions);

      loadingAuctions = false;
      auctionLoadFailed = false;
      renderAuctions();
    });

    task.setOnFailed(event -> {
      loadingAuctions = false;
      auctionLoadFailed = true;
      task.getException().printStackTrace();
      renderAuctions();
    });

    Thread thread = new Thread(task);
    thread.setDaemon(true);
    thread.start();
  }

  private void showAuctionMessage(String message) {
    Label label = new Label(message);

    label.setStyle(
        "-fx-font-family: 'Inter 18pt';"
            + "-fx-font-size: 16px;"
            + "-fx-text-fill: #888888;"
            + "-fx-padding: 30px;"
    );

    auctionGrid.add(label, 0, 0, 2, 1);
  }

  private static final String[] BANNER_IMAGES = {
      "/com/auction/image/banners/banner1.jpg",
      "/com/auction/image/banners/banner2.jpg",
      "/com/auction/image/banners/banner3.jpg"
  };

  private static final String[] BANNER_TITLES = {
      "Exceptional Art, Jewelry\nand Collectibles",
      "Timeless Beauty,\nExtraordinary Craftsmanship",
      "Icons of\nAutomotive History"
  };

  private static final String[] BANNER_DESCRIPTIONS = {
      "Discover and bid on rare works from around the world, "
          + "curated for passionate collectors.",

      "Discover exceptional jewelry and treasures "
          + "that transcend generations.",

      "Explore remarkable vehicles and "
          + "the stories behind them."
  };

  private int currentBannerIndex = 0;

  private Timeline bannerTimeline;

  private ParallelTransition bannerTransition;

  private boolean bannerTransitionRunning = false;

  private Image[] bannerImages;

  private LinearGradient[] bannerGradients;

  private void showBanner(int index) {
    currentBannerIndex = index;

    bannerImageView.setImage(bannerImages[index]);

    applyBannerGradient(
        bannerGradient,
        bannerGradients[index]
    );

    bannerTitleLabel.setText(BANNER_TITLES[index]);

    bannerDescriptionLabel.setText(
        BANNER_DESCRIPTIONS[index]
    );

    fitBannerImage();
    updateBannerDots();
  }

  private void updateBannerDots() {
    Circle[] dots = {
        bannerDot1,
        bannerDot2,
        bannerDot3
    };

    for (int i = 0; i < dots.length; i++) {
      dots[i].setFill(
          i == currentBannerIndex
              ? Color.WHITE
              : Color.TRANSPARENT
      );

      dots[i].setStroke(Color.WHITE);
    }
  }

  private void fitBannerImage() {
    fitBannerImageView(bannerImageView);
    fitBannerImageView(bannerSecondImageView);
  }

  private void changeBanner(int index) {
    int nextIndex = Math.floorMod(
        index, BANNER_IMAGES.length
    );

    if (nextIndex == currentBannerIndex
        || bannerTransitionRunning) {
      return;
    }

    bannerTransitionRunning = true;

    bannerSecondImageView.setImage(
        bannerImages[nextIndex]
    );

    applyBannerGradient(
        bannerSecondGradient,
        bannerGradients[nextIndex]
    );

    fitBannerImageView(bannerSecondImageView);

    bannerSecondImageView.setOpacity(0);
    bannerSecondGradient.setOpacity(0);

    FadeTransition imageFade = new FadeTransition(
        Duration.millis(1000),
        bannerSecondImageView
    );

    imageFade.setFromValue(0);
    imageFade.setToValue(1);
    imageFade.setInterpolator(Interpolator.EASE_BOTH);

    FadeTransition gradientFade = new FadeTransition(
        Duration.millis(1000),
        bannerSecondGradient
    );

    gradientFade.setFromValue(0);
    gradientFade.setToValue(1);
    gradientFade.setInterpolator(Interpolator.EASE_BOTH);

    SequentialTransition textTransition =
        createBannerTextTransition(nextIndex);

    bannerTransition = new ParallelTransition(
        imageFade,
        gradientFade,
        textTransition
    );

    bannerTransition.setOnFinished(event -> {
      showBanner(nextIndex);

      bannerSecondImageView.setOpacity(0);
      bannerSecondGradient.setOpacity(0);

      bannerTextBox.setOpacity(1);
      bannerTextBox.setTranslateY(0);

      bannerTransitionRunning = false;
    });

    bannerTransition.play();
  }

  private Color extractBannerColor(Image image) {
    PixelReader reader = image.getPixelReader();

    if (reader == null) {
      return Color.web("#0B2338");
    }

    int width = (int) image.getWidth();
    int height = (int) image.getHeight();

    double red = 0;
    double green = 0;
    double blue = 0;

    int count = 0;

    for (int x = (int) (width * 0.40);
         x < width * 0.55; x += 5) {

      for (int y = (int) (height * 0.15);
           y < height * 0.85; y += 5) {

        Color color = reader.getColor(x, y);

        red += color.getRed();
        green += color.getGreen();
        blue += color.getBlue();

        count++;
      }
    }

    if (count == 0) {
      return Color.web("#0B2338");
    }

    Color averageColor = new Color(
        red / count,
        green / count,
        blue / count,
        1.0
    );

    return averageColor.interpolate(Color.BLACK, 0.40);
  }

  private LinearGradient createBannerGradient(Image image) {
    Color baseColor = extractBannerColor(image);

    return new LinearGradient(
        0, 0,
        1, 0,
        true,
        CycleMethod.NO_CYCLE,

        new Stop(0.00, baseColor),
        new Stop(0.35, baseColor),

        new Stop(0.42, new Color(
            baseColor.getRed(),
            baseColor.getGreen(),
            baseColor.getBlue(),
            0.95
        )),

        new Stop(0.55, new Color(
            baseColor.getRed(),
            baseColor.getGreen(),
            baseColor.getBlue(),
            0.65
        )),

        new Stop(0.75, new Color(
            baseColor.getRed(),
            baseColor.getGreen(),
            baseColor.getBlue(),
            0.15
        )),

        new Stop(1.00, Color.TRANSPARENT)
    );
  }

  private void applyBannerGradient(
      Region region, LinearGradient gradient) {

    region.setStyle("");

    region.setBackground(
        new Background(
            new BackgroundFill(
                gradient,
                CornerRadii.EMPTY,
                Insets.EMPTY
            )
        )
    );
  }

  private void fitBannerImageView(ImageView imageView) {
    Image image = imageView.getImage();

    double width = bannerStackPane.getWidth();
    double height = bannerStackPane.getHeight();

    if (image == null || image.isError()
        || width <= 0 || height <= 0) {
      return;
    }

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

    double x = imageWidth - cropWidth;
    double y = (imageHeight - cropHeight) / 2;

    imageView.setViewport(
        new Rectangle2D(x, y, cropWidth, cropHeight)
    );

    imageView.setFitWidth(width);
    imageView.setFitHeight(height);

    imageView.relocate(0, 0);
  }

  private SequentialTransition createBannerTextTransition(
      int nextIndex) {

    FadeTransition fadeOut = new FadeTransition(
        Duration.millis(250),
        bannerTextBox
    );

    fadeOut.setFromValue(1);
    fadeOut.setToValue(0);
    fadeOut.setInterpolator(Interpolator.EASE_BOTH);

    fadeOut.setOnFinished(event -> {
      bannerTitleLabel.setText(
          BANNER_TITLES[nextIndex]
      );

      bannerDescriptionLabel.setText(
          BANNER_DESCRIPTIONS[nextIndex]
      );

      bannerTextBox.setTranslateY(10);
    });

    FadeTransition fadeIn = new FadeTransition(
        Duration.millis(500),
        bannerTextBox
    );

    fadeIn.setFromValue(0);
    fadeIn.setToValue(1);
    fadeIn.setInterpolator(Interpolator.EASE_BOTH);

    TranslateTransition slideUp = new TranslateTransition(
        Duration.millis(500),
        bannerTextBox
    );

    slideUp.setFromY(10);
    slideUp.setToY(0);
    slideUp.setInterpolator(Interpolator.EASE_BOTH);

    ParallelTransition revealText =
        new ParallelTransition(fadeIn, slideUp);

    return new SequentialTransition(
        fadeOut,
        revealText
    );
  }

  private void setupBannerTimeline() {
    bannerTimeline = new Timeline(
        new KeyFrame(
            Duration.seconds(6),
            event -> changeBanner(currentBannerIndex + 1)
        )
    );

    bannerTimeline.setCycleCount(Timeline.INDEFINITE);

    bannerStackPane.setOnMouseEntered(event ->
        bannerTimeline.pause()
    );

    bannerStackPane.setOnMouseExited(event -> {
      if (bannerStackPane.getScene() != null) {
        bannerTimeline.playFromStart();
      }
    });

    bannerStackPane.sceneProperty().addListener(
        (obs, oldScene, newScene) -> {
          if (newScene == null) {
            bannerTimeline.stop();

            if (bannerTransition != null) {
              bannerTransition.stop();
            }

            bannerTransitionRunning = false;

            bannerSecondImageView.setOpacity(0);
            bannerSecondGradient.setOpacity(0);

            bannerTextBox.setOpacity(1);
            bannerTextBox.setTranslateY(0);

            showBanner(currentBannerIndex);

          } else {
            bannerTimeline.playFromStart();
          }
        }
    );

    if (bannerStackPane.getScene() != null) {
      bannerTimeline.play();
    }
  }

  private String formatCategory(String category) {
    return switch (category) {
      case "ART" -> "Art";
      case "JEWELRY" -> "Jewelry";
      case "VEHICLE" -> "Vehicles";
      default -> category;
    };
  }

  private boolean matchesLocation(AuctionSession session) {
    if (selectedLocations.isEmpty()) {
      return true;
    }

    String location = session.location();

    if (location == null || location.isBlank()) {
      return false;
    }

    for (String city : location.split("[,;/|]")) {
      for (String selected : selectedLocations) {
        if (city.trim().equalsIgnoreCase(selected)) {
          return true;
        }
      }
    }

    return false;
  }

  /** Applies the search keyword and refreshes the auction list. */
  public void applySearch(String keyword) {
    searchKeyword = keyword == null ? "" : keyword.strip();
    headerController.setSearchText(searchKeyword);
    renderAuctions();
  }

  private String normalizeSearch(String value) {
    if (value == null) {
      return "";
    }

    return Normalizer.normalize(
            value, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "")
        .toLowerCase(Locale.ROOT)
        .replace('đ', 'd')
        .strip();
  }

  private boolean matchesSearch(AuctionSession session) {
    if (searchKeyword.isBlank()) {
      return true;
    }

    String keyword = normalizeSearch(searchKeyword);

    String name = normalizeSearch(session.name());

    String code = normalizeSearch(
        String.format(Locale.ROOT, "AF-%03d", session.id()));

    return name.contains(keyword)
        || code.contains(keyword);
  }
}