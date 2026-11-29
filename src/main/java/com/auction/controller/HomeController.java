package com.auction.controller;

import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import com.auction.ui.model.Auction;
import com.auction.ui.service.MockAuctionService;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.shape.Rectangle;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.ScrollPane;
import com.auction.enums.AuctionStatus;
import javafx.scene.control.MenuButton;
import javafx.scene.control.CheckBox;
import javafx.scene.control.CustomMenuItem;
import java.util.HashSet;
import java.util.Set;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.util.List;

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
    private HBox auctionContent;

    @FXML
    private MenuButton statusMenuButton;

    @FXML
    private MenuButton locationMenuButton;

    @FXML
    private MenuButton categoryMenuButton;

    @FXML
    private Button accountButton;

    private final Set<AuctionStatus> selectedStatuses = new HashSet<>();
    private final Set<String> selectedLocations = new HashSet<>();
    private final Set<String> selectedCategories = new HashSet<>();

    private final MockAuctionService auctionService =
            new MockAuctionService();

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private String username;

    private YearMonth startMonth = YearMonth.now();
    private YearMonth selectedMonth = YearMonth.now();

    private static final int MONTH_COUNT = 7;

    private static final DateTimeFormatter MONTH_FORMAT =
            DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH);

    @FXML
    private void initialize() {
        setupFilters();
        renderMonths();
        renderAuctions();
        setupStickyScroll();

        accountButton.setOnAction(event -> handleAccount());
    }

    public void setUsername(String username) {
        this.username = username;
    }

    private void renderMonths() {
        monthSidebar.getChildren().clear();

        Button previousButton = new Button("‹");
        Button nextButton = new Button("›");

        previousButton.setStyle(
                "-fx-background-color: transparent;" +
                        "-fx-font-size: 24px;" +
                        "-fx-cursor: hand;"
        );

        nextButton.setStyle(
                "-fx-background-color: transparent;" +
                        "-fx-font-size: 24px;" +
                        "-fx-cursor: hand;"
        );

        Label calendarLabel = new Label("Auction calendar");

        calendarLabel.setStyle(
                "-fx-font-size: 12px;" +
                        "-fx-text-fill: #888888;"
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

            HBox row = loader.load();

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


    private void renderAuctions() {
        auctionGrid.getChildren().clear();

        List<Auction> auctions = auctionService.getAllAuctions()
                .stream()
                .filter(auction ->
                        auction.startTime().isBefore(
                                selectedMonth.plusMonths(1)
                                        .atDay(1).atStartOfDay()
                        )
                                &&
                                auction.endTime().isAfter(
                                        selectedMonth.atDay(1).atStartOfDay()
                                )
                )
                .filter(auction ->
                        selectedStatuses.isEmpty()
                                || selectedStatuses.contains(auction.status())
                )
                .filter(auction ->
                        selectedLocations.isEmpty()
                                || selectedLocations.contains(auction.location())
                )
                .filter(auction ->
                        selectedCategories.isEmpty()
                                || selectedCategories.contains(auction.category())
                )
                .toList();

        for (int i = 0; i < auctions.size(); i++) {
            VBox card = createAuctionCard(auctions.get(i));

            auctionGrid.add(card, i % 2, i / 2);
        }

        if (auctions.isEmpty()) {
            Label emptyLabel = new Label(
                    "No auctions match your selection."
            );

            emptyLabel.setStyle(
                    "-fx-font-size: 16px;" +
                            "-fx-text-fill: #888888;" +
                            "-fx-padding: 30px;"
            );

            auctionGrid.add(emptyLabel, 0, 0, 2, 1);
        }
    }


    private VBox createAuctionCard(Auction auction) {
        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource(
                            "/com/auction/fxml/auction-card.fxml"
                    )
            );

            VBox card = loader.load();

            ImageView imageView = (ImageView)
                    loader.getNamespace().get("auctionImageView");

            Label statusLabel = (Label)
                    loader.getNamespace().get("statusLabel");

            Label codeLabel = (Label)
                    loader.getNamespace().get("auctionCodeLabel");

            Label dateLabel = (Label)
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
                            + " – " +
                            auction.endTime().format(DATE_FORMAT)
            );

            statusLabel.setVisible(auction.isHappeningNow());
            statusLabel.setManaged(auction.isHappeningNow());

            Image image = new Image(
                    getClass().getResource(
                            auction.imagePath()
                    ).toExternalForm()
            );

            imageView.setImage(image);

            card.setMinWidth(0);
            card.setMaxWidth(Double.MAX_VALUE);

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

            return card;

        } catch (IOException e) {
            throw new IllegalStateException(
                    "Cannot load auction-card.fxml", e
            );
        }
    }


    private void fitAuctionImage(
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
                "Open", AuctionStatus.OPEN, selectedStatuses);

        addFilterOption(statusMenuButton, "Filters",
                "Happening now", AuctionStatus.RUNNING, selectedStatuses);

        addFilterOption(statusMenuButton, "Filters",
                "Finished", AuctionStatus.FINISHED, selectedStatuses);

        addFilterOption(statusMenuButton, "Filters",
                "Canceled", AuctionStatus.CANCELED, selectedStatuses);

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

        for (String category : List.of(
                "Art", "Jewelry", "Vehicles"
        )) {
            addFilterOption(categoryMenuButton, "Category",
                    category, category, selectedCategories);
        }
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
                                    : defaultText + " (" +
                                    selectedValues.size() + ")"
                    );

                    renderAuctions();
                }
        );

        menuButton.getItems().add(item);
    }


    @FXML
    private void handleAccount() {
        if (username != null && !username.isBlank()) {
            System.out.println("Logged in as: " + username);
            return;
        }

        try {
            FXMLLoader loader = new FXMLLoader(
                    getClass().getResource(
                            "/com/auction/fxml/login.fxml"
                    )
            );

            Scene scene = new Scene(loader.load());

            scene.getStylesheets().add(
                    getClass().getResource(
                            "/com/auction/css/style.css"
                    ).toExternalForm()
            );

            Stage stage = (Stage)
                    accountButton.getScene().getWindow();

            stage.setScene(scene);
            stage.setTitle("Online Auction - Sign In");

        } catch (IOException e) {
            throw new IllegalStateException(
                    "Cannot load login.fxml", e
            );
        }
    }

}
