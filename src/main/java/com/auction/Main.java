package com.auction;

import com.auction.ui.navigation.NavigationManager;
import com.auction.ui.service.SocketClientManager;
import com.auction.ui.session.UserSession;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.text.Font;
import javafx.stage.Stage;

/** JavaFX application entry point for the online auction desktop client. */
public class Main extends Application {
  private void loadFonts() {
    String[] fonts = {
        "BodoniModa_28pt-Regular.ttf",
        "BodoniModa_28pt-Medium.ttf",
        "CormorantGaramond-Regular.ttf",
        "CormorantGaramond-SemiBold.ttf",
        "Inter_18pt-Regular.ttf",
        "Inter_18pt-Medium.ttf",
        "Inter_18pt-SemiBold.ttf",
        "Inter_18pt-Italic.ttf",
        "BodoniModa_28pt-SemiBold.ttf",
        "BodoniModa_28pt-Bold.ttf",
    };

    for (String font : fonts) {
      Font loadedFont = Font.loadFont(
          getClass().getResourceAsStream(
              "/com/auction/fonts/" + font
          ), 16
      );

      if (loadedFont != null) {
        System.out.println(
            "Loaded: " + loadedFont.getName()
                + " | Family: " + loadedFont.getFamily()
        );
      } else {
        System.out.println("Failed: " + font);
      }
    }
  }

  @Override
  public void start(Stage stage) throws Exception {
    loadFonts();
    FXMLLoader loader = new FXMLLoader(
        Main.class.getResource("/com/auction/fxml/home.fxml")
    );

    Scene scene = new Scene(loader.load(), 1440, 900);

    scene.getStylesheets().add(
        Main.class.getResource("/com/auction/css/style.css")
            .toExternalForm()
    );

    stage.setTitle("Online Auction System");
    stage.setScene(scene);
    NavigationManager.initialize(stage);
    stage.setMinWidth(700);
    stage.setMinHeight(500);
    stage.setTitle("Online Auction - Home");
    stage.setResizable(true);
    stage.setMaximized(true);
    stage.show();
  }

  @Override
  public void stop() {
    UserSession.logout();
    NavigationManager.clearPendingNavigation();
    SocketClientManager.disconnect();
  }
}
