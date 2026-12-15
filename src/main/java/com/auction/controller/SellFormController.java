package com.auction.controller;

import java.io.IOException;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.layout.VBox;
import javafx.event.ActionEvent;
import javafx.scene.Node;
import javafx.scene.Scene;

/** Controller for the selling submission form. */
public class SellFormController {

  @FXML
  private VBox stepContentBox;

  private SellTypeController sellTypeController;

  @FXML
  private void initialize() throws IOException {
    loadTypeStep();
  }

  private void loadTypeStep() throws IOException {
    FXMLLoader loader = new FXMLLoader(
        getClass().getResource("/com/auction/fxml/sell-type.fxml"));

    Parent content = loader.load();
    sellTypeController = loader.getController();

    stepContentBox.getChildren().setAll(content);
  }

  @FXML
  private void handleClose(ActionEvent event) throws IOException {
    FXMLLoader loader = new FXMLLoader(
        getClass().getResource("/com/auction/fxml/sell.fxml"));

    Parent root = loader.load();
    Scene scene = ((Node) event.getSource()).getScene();
    scene.setRoot(root);
  }
}
