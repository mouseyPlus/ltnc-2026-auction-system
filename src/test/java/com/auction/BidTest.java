package com.auction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.model.Bid;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class BidTest {

    private static final Instant BID_TIME =
            Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void allowsNewBidWithoutIdAndExposesPersistedFields() {
        Bid bid = new Bid(null, 10L, 20L, 100L, BID_TIME);

        assertNull(bid.getBidId());
        assertEquals(10L, bid.getBidderId());
        assertEquals(20L, bid.getAuctionId());
        assertEquals(100L, bid.getAmount());
        assertEquals(BID_TIME, bid.getTimestamp());
    }

    @Test
    void constructorRejectsInvalidIdsAmountAndTimestamp() {
        // bidId must be positive when provided
        assertThrows(
            IllegalArgumentException.class,
            () -> new Bid(0L, 10L, 20L, 100L, BID_TIME));

        // Required fields cannot be null
        assertThrows(
            IllegalArgumentException.class,
            () -> new Bid(null, null, 20L, 100L, BID_TIME));

        assertThrows(
            IllegalArgumentException.class,
            () -> new Bid(null, 10L, null, 100L, BID_TIME));

        assertThrows(
            IllegalArgumentException.class,
            () -> new Bid(null, 10L, 20L, null, BID_TIME));

        // Negative values are invalid
        assertThrows(
            IllegalArgumentException.class,
            () -> new Bid(null, 10L, -1L, 100L, BID_TIME));

        assertThrows(
            IllegalArgumentException.class,
            () -> new Bid(null, 10L, 20L, -1L, BID_TIME));

        // Timestamp cannot be null
        assertThrows(
            IllegalArgumentException.class,
            () -> new Bid(null, 10L, 20L, 100L, null));
    }

    @Test
    void constructorAcceptsZeroIdsAndAmount() {
        // bidderId = 0
        Bid bid1 = new Bid(null, 0L, 20L, 100L, BID_TIME);
        assertEquals(0L, bid1.getBidderId());

        // auctionId = 0
        Bid bid2 = new Bid(null, 10L, 0L, 100L, BID_TIME);
        assertEquals(0L, bid2.getAuctionId());

        // amount = 0
        Bid bid3 = new Bid(null, 10L, 20L, 0L, BID_TIME);
        assertEquals(0L, bid3.getAmount());
    }

    @Test
    void generatedIdMustBePositiveAndAssignedOnlyOnce() {
        Bid bid = new Bid(null, 10L, 20L, 100L, BID_TIME);

        assertThrows(
                IllegalArgumentException.class,
                () -> bid.assignGeneratedId(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> bid.assignGeneratedId(0L));
        assertThrows(
                IllegalArgumentException.class,
                () -> bid.assignGeneratedId(-1L));

        bid.assignGeneratedId(42L);

        assertEquals(42L, bid.getBidId());
        assertThrows(
                IllegalStateException.class,
                () -> bid.assignGeneratedId(43L));
    }

    @Test
    void concurrentGeneratedIdAssignmentsAllowExactlyOneWinner()
            throws Exception {
        Bid bid = new Bid(null, 10L, 20L, 100L, BID_TIME);
        int assignmentCount = 8;
        CountDownLatch ready = new CountDownLatch(assignmentCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Long> attemptedIds = new ArrayList<>();
        ExecutorService executor = Executors.newFixedThreadPool(assignmentCount);
        List<Future<Boolean>> assignments = new ArrayList<>();

        try {
            for (int index = 0; index < assignmentCount; index++) {
                long generatedId = index + 1L;
                attemptedIds.add(generatedId);
                assignments.add(
                        executor.submit(
                                () -> {
                                    ready.countDown();
                                    if (!start.await(5, TimeUnit.SECONDS)) {
                                        throw new IllegalStateException(
                                                "Timed out waiting to start ID assignments");
                                    }
                                    try {
                                        bid.assignGeneratedId(generatedId);
                                        return true;
                                    } catch (IllegalStateException alreadyAssigned) {
                                        return false;
                                    }
                                }));
            }

            if (!ready.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException(
                        "Timed out waiting for ID assignment tasks");
            }
            start.countDown();

            int successfulAssignments = 0;
            for (Future<Boolean> assignment : assignments) {
                if (assignment.get(5, TimeUnit.SECONDS)) {
                    successfulAssignments++;
                }
            }

            assertEquals(1, successfulAssignments);
            assertTrue(attemptedIds.contains(bid.getBidId()));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }
}
