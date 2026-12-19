package com.auction.controller;

import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import com.auction.ui.model.AuctionSession;
import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.ServerConfig;
import com.auction.ui.service.SocketAuctionService;
import com.auction.ui.service.SocketClientManager;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.ParallelTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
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

  private final Set<String> selectedStatuses = new HashSet<>();
  private final Set<String> selectedLocations = new HashSet<>();
  private final Set<String> selectedCategories = new HashSet<>();

  private List<AuctionSession> allSessions = List.of();
  private String searchKeyword = "";
  private boolean loadingSessions;
  private boolean sessionLoadFailed;
  private Consumer<AuctionSession> sessionBrowseHandler;
  private final AtomicLong reloadSequence = new AtomicLong(0);
  private long pendingReloadSequence = 0;
  private boolean reloadScheduled = false;

  /** Listener duy nhất cho {@code SESSION_LIST_UPDATED}; tái sử dụng để tránh đăng ký trùng. */
  private final Consumer<AuctionMessage> sessionUpdateListener = event -> scheduleReload();

  private YearMonth startMonth = YearMonth.now();
  private YearMonth selectedMonth = YearMonth.now();

  private static final int MONTH_COUNT = 7;

  private static final DateTimeFormatter MONTH_FORMAT =
      DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH);

  @FXML
  private void initialize() {
    setupBanner();

    // Đăng ký điều hướng Browse trước khi renderSessions() tạo các card,
    // để nút Browse trên mọi card được kích hoạt ngay từ đầu.
    setSessionBrowseHandler(this::openSessionDetail);

    setupFilters();
    renderMonths();
    renderSessions();
    setupStickyScroll();

    headerController.setCurrentPage(
        "home.fxml", "Online Auction - Home");
    headerController.setSearchHandler(this::applySearch);

    loadSessions();
    registerSessionUpdateListener();
    setupSceneDisposeCleanup();
  }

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
        renderSessions();
      });

      monthSidebar.getChildren().add(row);

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot load month-row.fxml", e
      );
    }
  }

  private void renderSessions() {
    auctionGrid.getChildren().clear();

    if (loadingSessions) {
      showSessionMessage("Loading auction sessions...");
      return;
    }

    if (sessionLoadFailed) {
      showSessionMessage("Unable to load auction sessions. Please try again.");
      return;
    }

    List<AuctionSession> visibleSessions =
        HomeSessionCatalog.visibleSessions(allSessions).stream()
            .filter(this::matchesSearch)
            .toList();

    List<AuctionSession> sessions = HomeSessionCatalog.filterSessions(
        visibleSessions,
        selectedMonth,
        selectedStatuses,
        selectedLocations,
        selectedCategories,
        ZoneId.systemDefault());

    for (int i = 0; i < sessions.size(); i++) {
      VBox card = createSessionCard(sessions.get(i));

      auctionGrid.add(card, i % 2, i / 2);
    }

    if (sessions.isEmpty()) {
      Label emptyLabel = new Label(
          visibleSessions.isEmpty()
              ? "No auction sessions are available."
              : "No auction sessions match your selection."
      );

      emptyLabel.setStyle(
          "-fx-font-size: 16px;"
              + "-fx-text-fill: #888888;"
              + "-fx-padding: 30px;"
      );

      auctionGrid.add(emptyLabel, 0, 0, 2, 1);
    }
  }

  private VBox createSessionCard(AuctionSession session) {
    try {
      FXMLLoader loader = new FXMLLoader(
          getClass().getResource(
              "/com/auction/fxml/session-card.fxml"
          )
      );

      final VBox card = loader.load();

      final SessionHomeCardController cardController =
          loader.getController();

      final ImageView imageView = (ImageView)
          loader.getNamespace().get("sessionImageView");

      cardController.setSession(session);
      cardController.setOnBrowse(sessionBrowseHandler);

      Image image = imageView.getImage();

      card.setMinWidth(0);
      card.setMaxWidth(Double.MAX_VALUE);

      if (image == null) {
        return card;
      }

      card.widthProperty().addListener(
          (observable, oldWidth, newWidth) -> {
            double width = newWidth.doubleValue()
                - card.getInsets().getLeft()
                - card.getInsets().getRight();

            if (width > 0) {
              fitSessionImage(imageView, image, width);
            }
          }
      );

      fitSessionImage(imageView, image, 508);

      return card;

    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot load session-card.fxml", e
      );
    }
  }

  private void fitSessionImage(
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
        "Open", "OPEN", selectedStatuses);

    addFilterOption(statusMenuButton, "Filters",
        "Closed", "CLOSED", selectedStatuses);

    addFilterOption(statusMenuButton, "Filters",
        "Completed", "COMPLETED", selectedStatuses);

    addFilterOption(statusMenuButton, "Filters",
        "Canceled", "CANCELED", selectedStatuses);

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

    for (String location : HomeSessionCatalog.locationOptions(allSessions)) {
      String normalized = HomeSessionCatalog.normalizeLocation(location);
      boolean previouslyChosen = previouslySelected.stream()
          .anyMatch(selected -> normalized.equals(
              HomeSessionCatalog.normalizeLocation(selected)));

      if (previouslyChosen) {
        selectedLocations.add(location);
      }

      addFilterOption(locationMenuButton, "Location",
          location, location, selectedLocations);
    }

    updateFilterButtonText(
        locationMenuButton, "Location", selectedLocations);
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

          updateFilterButtonText(menuButton, defaultText, selectedValues);

          renderSessions();
        }
    );

    menuButton.getItems().add(item);
  }

  private <T> void updateFilterButtonText(
      MenuButton menuButton,
      String defaultText,
      Set<T> selectedValues
  ) {
    menuButton.setText(
        selectedValues.isEmpty()
            ? defaultText
            : defaultText + " (" + selectedValues.size() + ")"
    );
  }

  /**
   * Mở trang chi tiết Auction Session cho đợt đấu giá được chọn từ card Home.
   *
   * @param session đợt đấu giá người dùng chọn Browse
   */
  private void openSessionDetail(AuctionSession session) {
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

  /**
   * Registers the callback invoked when a buyer selects Browse on a session
   * card. Until a handler is registered, Browse remains disabled.
   *
   * @param handler callback receiving the selected session
   */
  public void setSessionBrowseHandler(Consumer<AuctionSession> handler) {
    this.sessionBrowseHandler = handler;
  }

  /** Applies the keyword typed in the header search box to the session catalog. */
  public void applySearch(String keyword) {
    searchKeyword = keyword == null ? "" : keyword.strip();
    headerController.setSearchText(searchKeyword);
    renderSessions();
  }

  private String normalizeSearch(String value) {
    if (value == null) {
      return "";
    }
    String normalized = java.text.Normalizer.normalize(
        value, java.text.Normalizer.Form.NFD);
    return normalized.replaceAll("\\p{M}", "").toLowerCase(Locale.ENGLISH).strip();
  }

  private boolean matchesSearch(AuctionSession session) {
    String keyword = normalizeSearch(searchKeyword);
    if (keyword.isEmpty()) {
      return true;
    }
    String name = normalizeSearch(session.name());
    String category = normalizeSearch(session.category());
    String location = normalizeSearch(session.location());
    return name.contains(keyword)
        || category.contains(keyword)
        || location.contains(keyword);
  }

  private void loadSessions() {
    loadingSessions = true;
    sessionLoadFailed = false;
    renderSessions();

    Task<List<AuctionSession>> task = new Task<>() {
      @Override
      protected List<AuctionSession> call() throws Exception {
        var endpoint = ServerConfig.endpoint();
        SocketClientManager.connect(endpoint.host(), endpoint.port());

        return fetchSessions();
      }
    };

    task.setOnSucceeded(event -> {
      List<AuctionSession> loaded = task.getValue();
      allSessions = (loaded == null) ? List.of() : loaded;
      loadingSessions = false;
      refreshLocationFilter();
      renderSessions();
      registerSessionUpdateListener();
    });

    task.setOnFailed(event -> {
      loadingSessions = false;
      sessionLoadFailed = true;
      task.getException().printStackTrace();
      renderSessions();
    });

    Thread thread = new Thread(task, "session-list-loader");
    thread.setDaemon(true);
    thread.start();
  }

  static List<AuctionSession> fetchSessions()
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return SocketAuctionService.listAuctionSessions();
  }

  static List<AuctionSession> fetchSessions(AuctionClient client)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    return SocketAuctionService.listAuctionSessions(client);
  }

  /**
   * Đăng ký listener lắng nghe sự kiện {@code SESSION_LIST_UPDATED} từ server.
   * Khi nhận được sự kiện, tải lại danh sách đợt đấu giá bất đồng bộ.
   */
  private void registerSessionUpdateListener() {
    try {
      SocketAuctionService.addSessionListListener(sessionUpdateListener);
    } catch (IllegalStateException _) {
      // Client chưa kết nối; listener sẽ được đăng ký sau khi connect thành công
      // thông qua loadSessions() -> SocketClientManager.connect().
    }
  }

  /**
   * Lên lịch tải lại danh sách session. Tránh reload lặp đi lặp lại khi nhiều sự kiện
   * đến liên tiếp bằng cách chỉ thực hiện reload một lần cho chuỗi sự kiện gần nhau.
   */
  private void scheduleReload() {
    if (reloadScheduled) {
      return;
    }
    reloadScheduled = true;

    // Chờ một khoảng ngắn để gộp các sự kiện liên tiếp, sau đó thực hiện reload.
    new java.util.Timer().schedule(new java.util.TimerTask() {
      @Override
      public void run() {
        reloadScheduled = false;
        reloadSessions();
      }
    }, 300L);
  }

  /**
   * Tải lại danh sách đợt đấu giá từ server trên luồng nền.
   * Chỉ cập nhật UI nếu đây là yêu cầu reload mới nhất (tránh ghi đè dữ liệu mới).
   */
  private void reloadSessions() {
    long currentSequence = reloadSequence.incrementAndGet();
    pendingReloadSequence = currentSequence;

    Task<List<AuctionSession>> task = new Task<>() {
      @Override
      protected List<AuctionSession> call() throws Exception {
        var endpoint = ServerConfig.endpoint();
        SocketClientManager.connect(endpoint.host(), endpoint.port());
        return fetchSessions();
      }
    };

    task.setOnSucceeded(event -> {
      if (currentSequence != pendingReloadSequence) {
        return; // Yêu cầu cũ, bỏ qua để tránh ghi đè dữ liệu mới hơn
      }
      List<AuctionSession> loaded = task.getValue();
      allSessions = (loaded == null) ? List.of() : loaded;
      loadingSessions = false;
      sessionLoadFailed = false;
      refreshLocationFilter();
      renderSessions();
      registerSessionUpdateListener();
    });

    task.setOnFailed(event -> {
      if (currentSequence != pendingReloadSequence) {
        return; // Yêu cầu cũ, bỏ qua
      }
      loadingSessions = false;
      sessionLoadFailed = true;
      task.getException().printStackTrace();
      renderSessions();
    });

    Thread thread = new Thread(task, "session-reload-loader");
    thread.setDaemon(true);
    thread.start();
  }

  /**
   * Đăng ký dọn dẹp listener khi màn hình Home bị dispose (scene trở thành null),
   * tuân theo quy ước vòng đời hiện có.
   */
  private void setupSceneDisposeCleanup() {
    if (bannerStackPane.getScene() == null) {
      return;
    }
    bannerStackPane.getScene().windowProperty().addListener((obs, oldWindow, newWindow) -> {
      if (newWindow == null) {
        SocketAuctionService.removeSessionListListener(sessionUpdateListener);
      }
    });
  }

  private void showSessionMessage(String message) {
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
}