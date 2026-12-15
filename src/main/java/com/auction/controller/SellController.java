package com.auction.controller;

import java.io.IOException;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;

/** Controller for the selling introduction page. */
public class SellController {

  @FXML
  private void handleAuctions(ActionEvent event) throws IOException {
    FXMLLoader loader = new FXMLLoader(
        getClass().getResource("/com/auction/fxml/home.fxml"));

    Parent root = loader.load();
    Scene scene = ((Node) event.getSource()).getScene();
    scene.setRoot(root);
  }

  @FXML
  private void handleStartSubmission(ActionEvent event) {
    System.out.println("START SUBMISSION CLICKED");

    try {
      FXMLLoader loader = new FXMLLoader(
          getClass().getResource("/com/auction/fxml/sell-form.fxml"));

      System.out.println("Loading sell-form.fxml...");

      Parent root = loader.load();

      System.out.println("FXML loaded successfully");

      Scene scene = ((Node) event.getSource()).getScene();
      scene.setRoot(root);

      System.out.println("Navigation successful");

    } catch (Exception e) {
      e.printStackTrace();
    }
  }
}