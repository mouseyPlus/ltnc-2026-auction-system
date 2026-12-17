package com.auction.model;

/**
 * Immutable seller contact details collected for an auction listing.
 *
 * @param fullName contact full name
 * @param email contact email address
 * @param countryCode international dialing prefix starting with {@code +}
 * @param phone contact phone number
 */
public record ListingContact(
    String fullName,
    String email,
    String countryCode,
    String phone) {}
