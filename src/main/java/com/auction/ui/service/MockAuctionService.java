package com.auction.ui.service;

import com.auction.ui.model.Auction;

import java.time.LocalDateTime;
import java.util.List;

public class MockAuctionService {

    private static final String IMAGE_PATH =
            "/com/auction/image/auctions/";

    private final LocalDateTime now = LocalDateTime.now();

    private final List<Auction> auctions = List.of(

            new Auction(
                    10001,
                    "Magnificent Jewels",
                    "Hanoi",
                    "Jewelry",
                    IMAGE_PATH + "jewel1.jpg",
                    now.minusDays(5),
                    now.plusDays(3)
            ),

            new Auction(
                    10002,
                    "Modern & Contemporary Art",
                    "Ho Chi Minh City",
                    "Art",
                    IMAGE_PATH + "art1.jpg",
                    now.plusDays(2),
                    now.plusDays(10)
            ),

            new Auction(
                    10003,
                    "Rare and Exceptional Watches",
                    "Da Nang",
                    "Watches",
                    IMAGE_PATH + "watch1.jpg",
                    now.minusDays(10),
                    now.minusDays(2)
            ),

            new Auction(
                    10004,
                    "The Fine Art Collection",
                    "Hai Phong",
                    "Art",
                    IMAGE_PATH + "art2.jpg",
                    now.plusMonths(1),
                    now.plusMonths(1).plusDays(7)
            ),

            new Auction(
                    10005,
                    "Timeless Elegance",
                    "Can Tho",
                    "Jewelry",
                    IMAGE_PATH + "jewel2.jpg",
                    now.plusMonths(1).plusDays(3),
                    now.plusMonths(1).plusDays(12)
            ),

            new Auction(
                    10006,
                    "Important Watches",
                    "Hanoi",
                    "Watches",
                    IMAGE_PATH + "watch2.jpg",
                    now.plusMonths(2),
                    now.plusMonths(2).plusDays(10)
            )
    );

    public List<Auction> getAllAuctions() {
        return auctions;
    }
}
