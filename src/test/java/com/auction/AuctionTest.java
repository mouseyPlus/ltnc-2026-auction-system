package com.auction;
import com.auction.pattern.BidObserver;
import com.auction.enums.AuctionStatus;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.InvalidBidException;
import com.auction.model.*;
import com.auction.service.AuctionService;
import com.auction.service.AuctionServiceImplement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static org.junit.jupiter.api.Assertions.*;
class AuctionTest {
    private Auction auction;
    AuctionService auctionService = new AuctionServiceImplement();
    private static class TestBidObserver implements BidObserver {
        private int notificationCount = 0;
        private Bid lastBid;
        @Override
        public void update(Bid bid) {
            notificationCount++;
            lastBid = bid;
        }
        public int getNotificationCount() {
            return notificationCount;
        }
        public Bid getLastBid() {
            return lastBid;
        }
    }
    @BeforeEach
    void setup() {
        auction = new Auction(
                1L,
                100L,
                10L,
                1_000_000L,
                Instant.now(),
                Instant.now().plusSeconds(3600),
                AuctionStatus.OPEN
        );
        auctionService.startAuction(auction);
    }
    @Test
    void shouldAcceptValidBid() {
        Bid bid = new Bid(
                1L,
                1L,
                auction.getId(),
                1_010_000L,
                Instant.now()
        );
        assertDoesNotThrow(() -> auctionService.placeBid(auction,bid));
    }
    @Test
    void shouldRejectSellerBid() {
        Bid sellerBid = new Bid(
                1L,
                1L,
                10L,
                1_010_000L,
                Instant.now()
        );
        assertThrows(
                InvalidBidException.class, () -> auctionService.placeBid(auction, sellerBid)
        );
    }
    @Test
    void shouldRejectWrongAuctionBid() {
        Bid wrongAuctionBid = new Bid(
                1L,
                999L,
                20L,
                1_010_000L,
                Instant.now()
        );
        assertThrows(InvalidBidException.class, () -> auctionService.placeBid(auction, wrongAuctionBid)
        );
    }
    @Test
    void shouldRejectClosedAuction() {
        auctionService.finishAuction(auction);
        Bid bid = new Bid(
                1L,
                1L,
                20L,
                1_010_000L,
                Instant.now()
        );
        assertThrows(
                AuctionClosedException.class,
                () -> auctionService.placeBid(auction, bid)
        );
    }
    @Test
    void shouldRejectExpiredAuction() {
        Auction expiredAuction = new Auction(
                1L,
                100L,
                10L,
                1_000_000L,
                Instant.now().minusSeconds(7200),
                Instant.now().minusSeconds(3600),
                AuctionStatus.RUNNING
        );
        AuctionServiceImplement aucServiceImpl2 = new AuctionServiceImplement();
        Bid bid = new Bid(
                1L,
                1L,
                20L,
                1_010_000L,
                Instant.now()
        );
        assertThrows(
                AuctionClosedException.class,
                () -> aucServiceImpl2.placeBid(expiredAuction, bid)
        );
    }
    @Test
    void shouldRejectBidBelowMinimumIncrement() {
        Bid bid = new Bid(
                1L,
                1L,
                20L,
                1_005_000L,
                Instant.now()
        );
        assertThrows(
                InvalidBidException.class,
                () -> auctionService.placeBid(auction, bid)
        );
    }
    @Test
    void concurrentBidShouldNotLoseUpdates()
            throws InterruptedException {
        int threadCount = 50;
        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch =
                new CountDownLatch(threadCount);
        for (int i = 0; i < threadCount; i++) {
            long bidderId = 1000L + i;
            long amount = 1_010_000L + (i * 20_000L);
            executor.submit(() -> {
                try {
                    Bid bid = new Bid(
                            System.nanoTime(),
                            bidderId,
                            auction.getId(),
                            amount,
                            Instant.now()
                    );

                    auctionService.placeBid(
                            auction,
                            bid
                    );

                    auctionService.recordPersistedBid(
                            auction,
                            bid
                    );
                } catch (Exception e) {
                    fail(e);

                } finally {
                    latch.countDown();
                }
            });
        }
        assertTrue(
                latch.await(10, TimeUnit.SECONDS)
        );
        executor.shutdown();
        assertEquals(
                threadCount,
                auction.getBids().size()
        );
    }
    @Test
    void observerShouldBeNotifiedWhenBidPlaced() {
        TestBidObserver observer =
                new TestBidObserver();
        auction.addObserver(observer);
        Bid bid = new Bid(
                1L,
                1L,
                20L,
                1_010_000L,
                Instant.now()
        );
        assertDoesNotThrow(
                () -> auctionService.placeBid(auction,bid)
        );
        assertEquals(
                1,
                observer.getNotificationCount()
        );
        assertEquals(
                bid,
                observer.getLastBid()
        );
    }
}