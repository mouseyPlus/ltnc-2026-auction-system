package com.auction.ui.model;

import java.time.LocalDateTime;

public record Auction(
        int id,
        String title,
        String location,
        String category,
        String imagePath,
        LocalDateTime startTime,
        LocalDateTime endTime
) {
    public boolean isHappeningNow() {
        LocalDateTime now = LocalDateTime.now();

        return !now.isBefore(startTime)
                && now.isBefore(endTime);
    }

    public boolean isUpcoming() {
        return LocalDateTime.now().isBefore(startTime);
    }

    public boolean isPast() {
        return !LocalDateTime.now().isBefore(endTime);
    }
}

