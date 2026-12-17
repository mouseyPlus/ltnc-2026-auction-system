package com.auction.ui.model;

/**
 * Represents a winning lot awaiting payment.
 *
 * @param id the lot identifier
 * @param name the item name
 * @param category the item category
 * @param sessionName the auction session name
 * @param imagePath the item image path
 * @param winningPrice the winning bid in VND
 */
public record CartItem(
    long id,
    String name,
    String category,
    String sessionName,
    String imagePath,
    long winningPrice
) {
}