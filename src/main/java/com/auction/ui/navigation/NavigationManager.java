
package com.auction.ui.navigation;

import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Consumer;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

/** Manages navigation between application screens. */
public final class NavigationManager {

  private static Stage stage;
  private static String pendingPage;
  private static String pendingTitle;
  private static String returnPage;
  private static String returnTitle;

  private NavigationManager() {}

  /**
   * Initializes navigation with the primary application stage.
   *
   * @param primaryStage the primary application stage
   */
  public static void initialize(Stage primaryStage) {
    stage = Objects.requireNonNull(primaryStage);
  }

  /**
   * Navigates to the requested page.
   *
   * @param page the FXML file
   * @param title the window title
   * @throws IOException if the page cannot be loaded
   */
  public static void navigate(String page, String title)
      throws IOException {
    navigate(page, title, null);
  }

  /**
   * Navigates to a page and configures its controller.
   *
   * @param <T> the controller type
   * @param page the FXML file
   * @param title the window title
   * @param controllerSetup the controller configuration
   * @throws IOException if the page cannot be loaded
   */
  public static <T> void navigate(
      String page,
      String title,
      Consumer<T> controllerSetup
  ) throws IOException {
    if (stage == null || stage.getScene() == null) {
      throw new IllegalStateException(
          "NavigationManager is not initialized."
      );
    }

    FXMLLoader loader = new FXMLLoader(
        NavigationManager.class.getResource(
            "/com/auction/fxml/" + page
        )
    );

    Parent root = loader.load();

    if (controllerSetup != null) {
      controllerSetup.accept(loader.getController());
    }

    Scene scene = stage.getScene();
    scene.setRoot(root);
    stage.setTitle(title);
  }

  /**
   * Navigates to a screen that requires authentication.
   *
   * @param page the destination FXML file name
   * @param title the destination window title
   * @param previousPage the screen to return to if login is cancelled
   * @param previousTitle the previous screen window title
   * @throws IOException if the FXML cannot be loaded
   */
  public static void navigateProtected(
      String page,
      String title,
      String previousPage,
      String previousTitle) throws IOException {

    if (UserSession.isLoggedIn()) {
      navigate(page, title);
      return;
    }

    pendingPage = page;
    pendingTitle = title;
    returnPage = previousPage;
    returnTitle = previousTitle;

    try {
      navigate("login.fxml", "Online Auction - Sign In");
    } catch (IOException e) {
      clearPendingNavigation();
      throw e;
    }
  }

  /**
   * Opens the requested destination after successful login.
   *
   * @throws IOException if the FXML cannot be loaded
   */
  public static void completeLogin() throws IOException {
    String page = pendingPage;
    String title = pendingTitle;

    clearPendingNavigation();

    if (page != null) {
      navigate(page, title);
    } else {
      navigate("home.fxml", "Online Auction - Home");
    }
  }

  /**
   * Cancels login and returns to the previous screen.
   *
   * @throws IOException if the FXML cannot be loaded
   */
  public static void cancelLogin() throws IOException {
    String page = returnPage;
    String title = returnTitle;

    clearPendingNavigation();

    if (page != null) {
      navigate(page, title);
    } else {
      navigate("home.fxml", "Online Auction - Home");
    }
  }

  /** Clears the pending destination and return screen. */
  public static void clearPendingNavigation() {
    pendingPage = null;
    pendingTitle = null;
    returnPage = null;
    returnTitle = null;
  }
}
