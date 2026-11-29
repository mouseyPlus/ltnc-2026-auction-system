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

public class HomeController {

    @FXML
    private VBox monthSidebar;

    private String username;

    private YearMonth startMonth = YearMonth.now();
    private YearMonth selectedMonth = YearMonth.now();

    private static final int MONTH_COUNT = 7;

    private static final DateTimeFormatter MONTH_FORMAT =
            DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH);

    @FXML
    private void initialize() {
        renderMonths();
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
            });

            monthSidebar.getChildren().add(row);

        } catch (IOException e) {
            throw new IllegalStateException(
                    "Cannot load month-row.fxml", e
            );
        }
    }
}
