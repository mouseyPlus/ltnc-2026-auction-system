package com.auction.controller;

import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.session.UserSession;
import java.io.IOException;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;

/** Controller for the selling introduction page. */
public class SellController {

  @FXML
  private HeaderController headerController;

  @FXML
  private void initialize() {
    headerController.setCurrentPage(
        "sell.fxml", "Online Auction - Sell");
  }

  @FXML
  private void handleStartSubmission(ActionEvent event) {
    try {
      if (UserSession.isLoggedIn()) {
        NavigationManager.navigate(
            "sell-form.fxml",
            "Online Auction - Submit a Lot");
      } else {
        NavigationManager.navigateProtected(
            "sell.fxml",
            "Online Auction - Sell",
            "sell.fxml",
            "Online Auction - Sell");
      }
    } catch (IOException e) {
      throw new IllegalStateException(
          "Cannot start submission.", e);
    }
  }
}