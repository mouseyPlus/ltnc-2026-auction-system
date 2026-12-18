package com.auction.controller;

import java.util.Objects;
import javafx.fxml.FXML;
import javafx.scene.control.Button;

/** Controls the simplified header on auction detail screens. */
public class AuctionHeaderController {

  @FXML private Button backButton;

  /**
   * Configures the action performed when Back is pressed.
   *
   * @param action navigation callback
   */
  public void setOnBack(Runnable action) {
    Objects.requireNonNull(action);
    backButton.setOnAction(event -> action.run());
  }

  /**
   * Enables or disables navigation during an operation.
   *
   * @param disabled whether Back should be disabled
   */
  public void setBackDisabled(boolean disabled) {
    backButton.setDisable(disabled);
  }
}