package com.auction.ui.session;

import com.auction.network.AuctionServiceGateway.UserProfile;
import java.util.List;
import java.util.Objects;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.image.Image;

/** Manages the current authenticated user session. */
public final class UserSession {

  private static final ReadOnlyObjectWrapper<UserProfile> profile =
      new ReadOnlyObjectWrapper<>();

  private static final ReadOnlyBooleanWrapper loggedIn =
      new ReadOnlyBooleanWrapper(false);

  private static final ReadOnlyStringWrapper displayName =
      new ReadOnlyStringWrapper("");

  private static final ReadOnlyObjectWrapper<Image> avatar =
      new ReadOnlyObjectWrapper<>();

  private UserSession() {}

  /**
   * Starts a session using the authenticated user's profile.
   *
   * @param userProfile the profile returned by the server
   */
  public static void login(UserProfile userProfile) {
    Objects.requireNonNull(userProfile, "userProfile");

    avatar.set(null);
    profile.set(userProfile);
    displayName.set(userProfile.displayName());
    loggedIn.set(true);
  }

  /** Updates the profile without resetting the authenticated session. */
  public static void updateProfile(UserProfile userProfile) {
    Objects.requireNonNull(userProfile, "userProfile");
    if (!isLoggedIn() || !Objects.equals(getUserId(), userProfile.userId())) {
      throw new IllegalStateException("Profile does not match the current user.");
    }
    profile.set(userProfile);
    displayName.set(userProfile.displayName());
  }

  /** Clears all locally stored session information. */
  public static void logout() {
    loggedIn.set(false);
    profile.set(null);
    displayName.set("");
    avatar.set(null);
  }

  public static boolean isLoggedIn() {
    return loggedIn.get();
  }

  /** Returns the read-only login status property. */
  public static ReadOnlyBooleanProperty loggedInProperty() {
    return loggedIn.getReadOnlyProperty();
  }

  public static UserProfile getProfile() {
    return profile.get();
  }

  /** Returns the read-only user profile property. */
  public static ReadOnlyObjectProperty<UserProfile> profileProperty() {
    return profile.getReadOnlyProperty();
  }

  public static Long getUserId() {
    return profile.get() == null ? null : profile.get().userId();
  }

  public static String getUsername() {
    return profile.get() == null ? "" : profile.get().username();
  }

  public static String getDisplayName() {
    return displayName.get();
  }

  /** Returns the read-only display name property. */
  public static ReadOnlyStringProperty displayNameProperty() {
    return displayName.getReadOnlyProperty();
  }

  public static String getEmail() {
    return profile.get() == null ? "" : profile.get().email();
  }

  public static String getPhone() {
    return profile.get() == null ? "" : profile.get().phone();
  }

  public static List<String> getRoles() {
    return profile.get() == null ? List.of() : profile.get().roles();
  }

  /**
   * Checks whether the current user has the specified role.
   *
   * @param role the role to check
   * @return true if the current user has the role
   */
  public static boolean hasRole(String role) {
    return getRoles().contains(role);
  }

  public static Image getAvatar() {
    return avatar.get();
  }

  /**
   * Updates the avatar of the current authenticated user.
   *
   * @param image the selected avatar image
   */
  public static void setAvatar(Image image) {
    if (isLoggedIn()) {
      avatar.set(image);
    }
  }

  /** Returns the read-only user avatar property. */
  public static ReadOnlyObjectProperty<Image> avatarProperty() {
    return avatar.getReadOnlyProperty();
  }
}
