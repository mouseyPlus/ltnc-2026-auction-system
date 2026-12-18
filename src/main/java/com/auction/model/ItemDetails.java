package com.auction.model;

/**
 * Immutable optional category-specific details for an item.
 *
 * @param categoryDetail optional category-specific detail text
 * @param signature optional signature status ({@code SIGNED}, {@code UNSIGNED}, or
 *     {@code NOT_SURE})
 * @param provenance optional provenance description
 * @param condition optional item condition description
 */
public record ItemDetails(
    String categoryDetail,
    String signature,
    String provenance,
    String condition) {}
