package com.auction.model;

import com.auction.enums.Role;

import java.time.Instant;
import java.util.Set;

/** User subclass with the administrator role. */
public class Admin extends User {

  /**
   * Creates an administrator while retaining the supplied roles.
   *
   * @param id persisted ID, or null for a new user
   * @param username account username
   * @param phone account phone number
   * @param password password hash
   * @param email account email
   * @param displayName account display name
   * @param isActive whether the account is active
   * @param createdAtUtc account creation time
   * @param roles existing account roles
   */
  public Admin(Long id,
      String username,
      String phone,
      String password,
      String email,
      String displayName,
      boolean isActive,
      Instant createdAtUtc,
      Set<Role> roles) {
    super(id, username, phone, password, email, displayName, isActive, createdAtUtc, roles);
    addRole(Role.ADMIN);
  }
}