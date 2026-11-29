package com.auction.ui.model;

import com.auction.enums.AuctionStatus;

import java.time.LocalDateTime;

public record Auction(
        int id,
        String title,
        String location,
        String category,
        String imagePath,
        LocalDateTime startTime,
        LocalDateTime endTime,
        AuctionStatus status
) {
    public boolean isHappeningNow() {
        return status == AuctionStatus.RUNNING;
    }

    public boolean isUpcoming() {
        return status == AuctionStatus.OPEN;
    }

    public boolean isPast() {
        return status == AuctionStatus.FINISHED
                || status == AuctionStatus.FINISHED;
    }
}
