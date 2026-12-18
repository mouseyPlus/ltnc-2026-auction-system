
package com.auction.ui.navigation;

import com.auction.ui.session.UserSession;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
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

  private static PageState loginOrigin;
  private static Runnable pendingAction;

  private NavigationManager() {}

  private static final Deque<PageState> HISTORY =
      new ArrayDeque<>();

  private record PageState(Parent root, String title) {}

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
  /** Opens a protected destination after authentication. */
  public static void navigateProtected(
      String page,
      String title,
      String previousPage,
      String previousTitle) throws IOException {

    if (UserSession.isLoggedIn()) {
      navigate(page, title);
      return;
    }

    clearPendingNavigation();

    pendingPage = page;
    pendingTitle = title;

    returnPage = previousPage;
    returnTitle = previousTitle;

    loginOrigin = new PageState(
        stage.getScene().getRoot(),
        stage.getTitle());

    try {
      navigate(
          "login.fxml",
          "Online Auction - Sign In");

    } catch (IOException e) {
      clearPendingNavigation();
      throw e;
    }
  }

  /** Completes login and resumes the requested action. */
  public static void completeLogin() throws IOException {

    String page = pendingPage;
    String title = pendingTitle;

    PageState origin = loginOrigin;
    Runnable action = pendingAction;

    clearPendingNavigation();

    if (origin != null && action != null) {

      stage.getScene().setRoot(origin.root());
      stage.setTitle(origin.title());

      action.run();

      return;
    }

    if (page != null) {
      navigate(page, title);
      return;
    }

    if (origin != null) {
      stage.getScene().setRoot(origin.root());
      stage.setTitle(origin.title());
      return;
    }

    navigate(
        "home.fxml",
        "Online Auction - Home");
  }

  /** Cancels login and restores the original page. */
  public static void cancelLogin() throws IOException {

    PageState origin = loginOrigin;

    String page = returnPage;
    String title = returnTitle;

    clearPendingNavigation();

    if (origin != null) {

      stage.getScene().setRoot(origin.root());
      stage.setTitle(origin.title());

      return;
    }

    if (page != null) {
      navigate(page, title);
      return;
    }

    navigate(
        "home.fxml",
        "Online Auction - Home");
  }

  /** Clears pending authentication navigation. */
  public static void clearPendingNavigation() {

    pendingPage = null;
    pendingTitle = null;

    returnPage = null;
    returnTitle = null;

    loginOrigin = null;
    pendingAction = null;
  }

  /** Opens a child page while preserving the current page. */
  public static <T> void push(
      String page,
      String title,
      Consumer<T> controllerSetup) throws IOException {

    if (stage == null || stage.getScene() == null) {
      throw new IllegalStateException(
          "NavigationManager is not initialized.");
    }

    PageState previousPage = new PageState(
        stage.getScene().getRoot(),
        stage.getTitle());

    navigate(page, title, controllerSetup);

    HISTORY.push(previousPage);
  }

  /** Opens a child page without controller configuration. */
  public static void push(String page, String title)
      throws IOException {

    push(page, title, null);
  }

  /** Returns to the immediately preceding page. */
  public static void goBack() {
    PageState previousPage = HISTORY.pop();

    stage.getScene().setRoot(previousPage.root());
    stage.setTitle(previousPage.title());
  }

  /** Checks whether a previous page exists. */
  public static boolean canGoBack() {
    return !HISTORY.isEmpty();
  }

  /** Clears the navigation history. */
  public static void clearHistory() {
    HISTORY.clear();
  }

  /**
   * Requires authentication before performing an action
   * on the current page.
   */
  public static void requireLogin(Runnable action)
      throws IOException {

    Objects.requireNonNull(action, "action");

    if (UserSession.isLoggedIn()) {
      action.run();
      return;
    }

    clearPendingNavigation();

    loginOrigin = new PageState(
        stage.getScene().getRoot(),
        stage.getTitle());

    pendingAction = action;

    try {
      navigate(
          "login.fxml",
          "Online Auction - Sign In");

    } catch (IOException e) {
      clearPendingNavigation();
      throw e;
    }
  }
}
