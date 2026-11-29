package com.auction;

import com.auction.enums.AuctionStatus;
import com.auction.enums.PaymentStatus;
import com.auction.exceptions.AuctionClosedException;
import com.auction.exceptions.InvalidBidException;
import com.auction.model.Auction;
import com.auction.model.Bid;
import com.auction.pattern.Observer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
class AuctionTest {
    private Auction auction;
    @BeforeEach
    void setup() {
        auction = new Auction(
                1L,
                100L,
                10L,
                1_000_000L,
                Instant.now(),
                Instant.now().plusSeconds(3600),
                AuctionStatus.RUNNING
        );
    }
    @Test
    void shouldAcceptValidBid() {
        Bid bid = new Bid(
                null,
                1L,
                1L,
                1_010_000L,
                Instant.now());
        assertDoesNotThrow(() -> auction.placeBid(bid));
    }

    @Test
    void shouldRejectBidWhenAuctionIsOpenWithoutChangingAuctionState() {
        Instant startTime = Instant.now().minusSeconds(1);
        Auction openAuction =
                new Auction(
                        null,
                        100L,
                        10L,
                        1_000L,
                        startTime,
                        startTime.plusSeconds(3_600),
                        AuctionStatus.OPEN);
        openAuction.assignGeneratedId(1L);
        Bid bid = new Bid(null, 1L, 1L, 1_010L, Instant.now());
        AtomicInteger observerUpdates = new AtomicInteger();
        openAuction.addObserver(ignored -> observerUpdates.incrementAndGet());

        assertThrows(
                AuctionClosedException.class,
                () -> openAuction.placeBid(bid));

        assertTrue(openAuction.getBids().isEmpty());
        assertEquals(1_000L, openAuction.getCurrentPrice());
        assertEquals(0, observerUpdates.get());
    }

    @Test
    void shouldRejectSellerBid() {
        Bid sellerBid = new Bid(
                null,
                10L,
                1L,
                1_010_000L,
                Instant.now()
        );
        assertThrows(
                InvalidBidException.class, () -> auction.placeBid(sellerBid)
        );
    }
    @Test
    void shouldRejectWrongAuctionBid() {
        Bid wrongAuctionBid = new Bid(
                null,
                1L,
                999L,
                1_010_000L,
                Instant.now()
        );
        assertThrows(InvalidBidException.class, () -> auction.placeBid(wrongAuctionBid)
        );
    }
    @Test
    void shouldRejectClosedAuction() {
        auction.finishAuction();
        Bid bid = new Bid(
                null,
                1L,
                1L,
                1_010_000L,
                Instant.now()
        );
        assertThrows(
                AuctionClosedException.class,
                () -> auction.placeBid(bid)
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
        Bid bid = new Bid(
                null,
                1L,
                1L,
                1_010_000L,
                Instant.now()
        );
        assertThrows(
                AuctionClosedException.class,
                () -> expiredAuction.placeBid(bid)
        );
    }

    @Test
    void shouldRejectBidAtAuctionEndTime() {
        Instant endTime = Instant.now();
        Auction endingAuction =
                new Auction(
                        1L,
                        100L,
                        10L,
                        1_000_000L,
                        endTime.minusSeconds(3600),
                        endTime,
                        AuctionStatus.RUNNING);
        Bid bid = new Bid(null, 1L, 1L, 1_010_000L, Instant.now());

        assertThrows(
                AuctionClosedException.class,
                () -> endingAuction.placeBid(bid));
    }
    @Test
    void shouldRejectBidBelowMinimumIncrement() {
        Bid bid = new Bid(
                null,
                1L,
                1L,
                1_005_000L,
                Instant.now()
        );
        assertThrows(
                InvalidBidException.class,
                () -> auction.placeBid(bid)
        );
    }

    @Test
    void startingPrice100RequiresMinimumBid101() {
        Auction price100Auction = auctionWithStartingPrice(100L);

        assertThrows(
                InvalidBidException.class,
                () -> price100Auction.placeBid(new Bid(
                        null, 1L, 1L, 100L, Instant.now())));
        assertTrue(price100Auction.placeBid(new Bid(
                null, 1L, 1L, 101L, Instant.now())));
    }

    @Test
    void startingPrice101RequiresMinimumBid103() {
        Auction price101Auction = auctionWithStartingPrice(101L);

        assertThrows(
                InvalidBidException.class,
                () -> price101Auction.placeBid(new Bid(
                        null, 1L, 1L, 102L, Instant.now())));
        assertTrue(price101Auction.placeBid(new Bid(
                null, 1L, 1L, 103L, Instant.now())));
    }

    @Test
    void startingPrice200RequiresMinimumBid202() {
        Auction price200Auction = auctionWithStartingPrice(200L);

        assertThrows(
                InvalidBidException.class,
                () -> price200Auction.placeBid(new Bid(
                        null, 1L, 1L, 201L, Instant.now())));
        assertTrue(price200Auction.placeBid(new Bid(
                null, 1L, 1L, 202L, Instant.now())));
    }

    @Test
    void maximumStartingPriceRejectsBidInsteadOfOverflowingMinimum() {
        Auction maxPriceAuction =
                auctionWithStartingPrice(Long.MAX_VALUE);

        assertThrows(
                InvalidBidException.class,
                () -> maxPriceAuction.placeBid(new Bid(
                        null,
                        1L,
                        1L,
                        Long.MAX_VALUE,
                        Instant.now())));
        assertEquals(Long.MAX_VALUE, maxPriceAuction.getCurrentPrice());
        assertTrue(maxPriceAuction.getBids().isEmpty());
    }

    @Test
    void allowsZeroStartingPriceAndNullGeneratedId() {
        Auction newAuction =
                new Auction(
                        null,
                        100L,
                        10L,
                        0L,
                        Instant.now(),
                        Instant.now().plusSeconds(60),
                        AuctionStatus.OPEN);

        assertNull(newAuction.getId());
        assertEquals(0L, newAuction.getStartingPrice());
        assertEquals(0L, newAuction.getCurrentPrice());
    }

    @Test
    void constructorRejectsInvalidRequiredFields() {
        Instant startTime = Instant.parse("2026-01-01T00:00:00Z");
        Instant endTime = Instant.parse("2026-01-02T00:00:00Z");

        assertThrows(
                IllegalArgumentException.class,
                () -> new Auction(0L, 100L, 10L, 0L, startTime, endTime, AuctionStatus.OPEN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Auction(null, null, 10L, 0L, startTime, endTime, AuctionStatus.OPEN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Auction(null, 100L, 0L, 0L, startTime, endTime, AuctionStatus.OPEN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Auction(null, 100L, 10L, -1L, startTime, endTime, AuctionStatus.OPEN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Auction(null, 100L, 10L, null, startTime, endTime, AuctionStatus.OPEN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Auction(null, 100L, 10L, 0L, null, endTime, AuctionStatus.OPEN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Auction(null, 100L, 10L, 0L, startTime, startTime, AuctionStatus.OPEN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Auction(null, 100L, 10L, 0L, startTime, endTime, null));
    }

    @Test
    void settersRejectInvalidRequiredFields() {
        Auction newAuction = createNewAuction();

        assertThrows(IllegalArgumentException.class, () -> newAuction.setItemId(null));
        assertThrows(IllegalArgumentException.class, () -> newAuction.setItemId(0L));
        assertThrows(IllegalArgumentException.class, () -> newAuction.setSellerId(null));
        assertThrows(IllegalArgumentException.class, () -> newAuction.setSellerId(0L));
        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.setStartingPrice(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.setStartingPrice(-1L));
        assertThrows(IllegalArgumentException.class, () -> newAuction.setStatus(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.setStartTimeUtc(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.setEndTimeUtc(newAuction.getStartTimeUtc()));
    }

    @Test
    void generatedIdMustBePositiveAndAssignedOnlyOnce() {
        Auction newAuction = createNewAuction();

        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.assignGeneratedId(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.assignGeneratedId(0L));
        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.assignGeneratedId(-1L));

        newAuction.assignGeneratedId(42L);

        assertEquals(42L, newAuction.getId());
        assertThrows(
                IllegalStateException.class,
                () -> newAuction.assignGeneratedId(43L));
    }

    @Test
    void restoreBidsPreservesOrderWithoutNotifyingOrExposingMutableHistory() {
        Auction newAuction = createNewAuction();
        newAuction.assignGeneratedId(1L);
        Instant earlierTime = Instant.parse("2026-01-01T00:00:00Z");
        Instant laterTime = Instant.parse("2026-01-02T00:00:00Z");
        Bid earlierBid = new Bid(1L, 21L, 1L, 100L, earlierTime);
        Bid laterBid = new Bid(2L, 20L, 1L, 200L, laterTime);
        List<Bid> sourceBids = new ArrayList<>(List.of(earlierBid, laterBid));
        AtomicInteger observerUpdates = new AtomicInteger();
        newAuction.addObserver(bid -> observerUpdates.incrementAndGet());

        newAuction.restoreBids(sourceBids);
        sourceBids.clear();

        assertEquals(List.of(earlierBid, laterBid), newAuction.getBids());
        assertEquals(0, observerUpdates.get());
        List<Bid> restoredBids = newAuction.getBids();
        assertThrows(
                UnsupportedOperationException.class,
                () -> restoredBids.add(earlierBid));
        assertEquals(List.of(earlierBid, laterBid), newAuction.getBids());
        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.restoreBids(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.restoreBids(java.util.Arrays.asList(earlierBid, null)));
        assertEquals(List.of(earlierBid, laterBid), newAuction.getBids());
    }

    @Test
    void restoreBidsRejectsBidsFromAnotherAuctionWithoutChangingHistory() {
        Auction newAuction = createNewAuction();
        newAuction.assignGeneratedId(1L);
        Bid existingBid = new Bid(1L, 21L, 1L, 100L, Instant.now());
        Bid foreignBid = new Bid(2L, 22L, 2L, 200L, Instant.now());
        newAuction.restoreBids(List.of(existingBid));

        assertThrows(
                IllegalArgumentException.class,
                () -> newAuction.restoreBids(List.of(foreignBid)));
        assertEquals(List.of(existingBid), newAuction.getBids());
    }

    @Test
    void lifecycleMethodsPreserveAllowedTransitions() {
        Auction lifecycleAuction = createNewAuction();

        lifecycleAuction.startAuction();
        assertEquals(AuctionStatus.RUNNING, lifecycleAuction.getStatus());
        lifecycleAuction.finishAuction();
        assertEquals(AuctionStatus.FINISHED, lifecycleAuction.getStatus());
        assertThrows(IllegalStateException.class, lifecycleAuction::cancelAuction);
        assertThrows(IllegalStateException.class, lifecycleAuction::finishAuction);

        Auction cancellableAuction = createNewAuction();
        cancellableAuction.cancelAuction();
        assertEquals(AuctionStatus.CANCELED, cancellableAuction.getStatus());
        assertThrows(IllegalStateException.class, cancellableAuction::startAuction);

        cancellableAuction.setStatus(AuctionStatus.OPEN);
        cancellableAuction.startAuction();
        cancellableAuction.cancelAuction();
        assertEquals(AuctionStatus.CANCELED, cancellableAuction.getStatus());
    }

    @Test
    void auctionAndPaymentStatusesHaveSeparateValues() {
        assertEquals(
                List.of(
                        AuctionStatus.OPEN,
                        AuctionStatus.RUNNING,
                        AuctionStatus.FINISHED,
                        AuctionStatus.CANCELED),
                List.of(AuctionStatus.values()));
        assertEquals(
                List.of(
                        PaymentStatus.PENDING,
                        PaymentStatus.PAID,
                        PaymentStatus.EXPIRED),
                List.of(PaymentStatus.values()));
    }

    @Test
    void slowObserverDoesNotBlockAuctionClosure() throws Exception {
        Instant startTime = Instant.now().minusSeconds(1);
        Auction concurrentAuction =
                new Auction(
                        null,
                        100L,
                        10L,
                        1_000L,
                        startTime,
                        startTime.plusSeconds(60),
                        AuctionStatus.RUNNING);
        concurrentAuction.assignGeneratedId(1L);
        CountDownLatch observerEntered = new CountDownLatch(1);
        CountDownLatch allowObserverToReturn = new CountDownLatch(1);
        concurrentAuction.addObserver(
                bid -> {
                    observerEntered.countDown();
                    try {
                        if (!allowObserverToReturn.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to release bid observer");
                        }
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(
                                "Bid observer was interrupted", exception);
                    }
                });

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> bidResult =
                    executor.submit(
                            () ->
                                    concurrentAuction.placeBid(
                                            new Bid(
                                                    null,
                                                    20L,
                                                    1L,
                                                    1_100L,
                                                    Instant.now())));
            assertTrue(observerEntered.await(5, TimeUnit.SECONDS));

            Future<?> closureResult =
                    executor.submit(concurrentAuction::finishAuction);
            closureResult.get(1, TimeUnit.SECONDS);
            assertEquals(AuctionStatus.FINISHED, concurrentAuction.getStatus());

            allowObserverToReturn.countDown();
            assertTrue(bidResult.get(5, TimeUnit.SECONDS));
            assertEquals(1, concurrentAuction.getBids().size());
            assertThrows(
                    AuctionClosedException.class,
                    () ->
                            concurrentAuction.placeBid(
                                    new Bid(
                                            null,
                                            21L,
                                            1L,
                                            1_200L,
                                            Instant.now())));
        } finally {
            allowObserverToReturn.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void observerFailureDoesNotFailAcceptedBidOrSkipOtherObservers() {
        Auction auctionWithObservers = createActiveAuctionWithId();
        AtomicInteger successfulObserverCalls = new AtomicInteger();
        auctionWithObservers.addObserver(
                bid -> {
                    throw new IllegalStateException("observer failed");
                });
        auctionWithObservers.addObserver(
                bid -> successfulObserverCalls.incrementAndGet());

        assertTrue(
                auctionWithObservers.placeBid(
                        new Bid(null, 20L, 1L, 1_100L, Instant.now())));
        assertEquals(1, successfulObserverCalls.get());
        assertEquals(1, auctionWithObservers.getBids().size());
    }

    @Test
    void observerNotificationsPreserveBidAcceptanceOrder() throws Exception {
        Auction orderedAuction = createActiveAuctionWithId();
        CountDownLatch firstObserverEntered = new CountDownLatch(1);
        CountDownLatch allowFirstObserverToReturn = new CountDownLatch(1);
        List<Long> observedAmounts = new ArrayList<>();
        orderedAuction.addObserver(
                bid -> {
                    observedAmounts.add(bid.getAmount());
                    if (bid.getAmount() == 1_010L) {
                        firstObserverEntered.countDown();
                        try {
                            if (!allowFirstObserverToReturn.await(
                                    5, TimeUnit.SECONDS)) {
                                throw new IllegalStateException(
                                        "Timed out waiting to release bid observer");
                            }
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(
                                    "Bid observer was interrupted", exception);
                        }
                    }
                });

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> firstBid =
                    executor.submit(
                            () ->
                                    orderedAuction.placeBid(
                                            new Bid(
                                                    null,
                                                    20L,
                                                    1L,
                                                    1_010L,
                                                    Instant.now())));
            assertTrue(firstObserverEntered.await(5, TimeUnit.SECONDS));

            assertTrue(
                    orderedAuction.placeBid(
                            new Bid(
                                    null,
                                    21L,
                                    1L,
                                    1_021L,
                                    Instant.now())));
            assertEquals(
                    List.of(1_010L, 1_021L),
                    orderedAuction.getBids().stream()
                            .map(Bid::getAmount)
                            .toList());

            allowFirstObserverToReturn.countDown();
            assertTrue(firstBid.get(5, TimeUnit.SECONDS));
            assertEquals(List.of(1_010L, 1_021L), observedAmounts);
        } finally {
            allowFirstObserverToReturn.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void observerRegistrationAndRemovalAreThreadSafeDuringBidding()
            throws Exception {
        Auction concurrentAuction = createActiveAuctionWithId();
        CountDownLatch start = new CountDownLatch(1);
        Observer observer = bid -> {};
        ExecutorService executor = Executors.newFixedThreadPool(3);

        try {
            Future<?> additions =
                    executor.submit(
                            () -> {
                                await(start);
                                for (int index = 0; index < 500; index++) {
                                    concurrentAuction.addObserver(observer);
                                }
                            });
            Future<?> removals =
                    executor.submit(
                            () -> {
                                await(start);
                                for (int index = 0; index < 500; index++) {
                                    concurrentAuction.removeObserver(observer);
                                }
                            });
            Future<?> bids =
                    executor.submit(
                            () -> {
                                await(start);
                                concurrentAuction.placeBid(
                                        new Bid(
                                                null,
                                                20L,
                                                1L,
                                                1_100L,
                                                Instant.now()));
                            });
            start.countDown();
            additions.get(5, TimeUnit.SECONDS);
            removals.get(5, TimeUnit.SECONDS);
            bids.get(5, TimeUnit.SECONDS);
            assertEquals(1, concurrentAuction.getBids().size());
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for test start");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test task was interrupted", exception);
        }
    }

    private Auction createActiveAuctionWithId() {
        Instant startTime = Instant.now().minusSeconds(1);
        Auction activeAuction =
                new Auction(
                        null,
                        100L,
                        10L,
                        1_000L,
                        startTime,
                        startTime.plusSeconds(3_600),
                        AuctionStatus.RUNNING);
        activeAuction.assignGeneratedId(1L);
        return activeAuction;
    }

    private Auction auctionWithStartingPrice(Long startingPrice) {
        Instant startTime = Instant.now().minusSeconds(1);
        return new Auction(
                1L,
                100L,
                10L,
                startingPrice,
                startTime,
                startTime.plusSeconds(3_600),
                AuctionStatus.RUNNING);
    }

    private Auction createNewAuction() {
        return new Auction(
                null,
                100L,
                10L,
                1_000L,
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-02T00:00:00Z"),
                AuctionStatus.OPEN);
    }
}