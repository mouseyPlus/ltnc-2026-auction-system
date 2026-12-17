package com.auction.controller;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import javafx.concurrent.Task;
import org.junit.jupiter.api.Test;

class ListingSubmissionLifecycleTest {

  @Test
  void closingDuringUploadCancelsActiveTaskAndBlocksStaleSuccessCallback() {
    ListingSubmissionLifecycle lifecycle = new ListingSubmissionLifecycle();
    AtomicBoolean cancelled = new AtomicBoolean(false);
    long token = lifecycle.beginUpload(() -> cancelled.set(true));
    assertTrue(lifecycle.isBusy());
    assertTrue(lifecycle.canClose());

    assertTrue(lifecycle.close());

    assertTrue(cancelled.get());
    assertTrue(lifecycle.isClosed());
    assertFalse(lifecycle.canClose());
    assertFalse(lifecycle.isActive(token));

    AtomicBoolean startedListing = new AtomicBoolean(false);
    assertFalse(lifecycle.runIfActive(token, () -> startedListing.set(true)));
    assertFalse(startedListing.get());
    assertThrows(
        IllegalStateException.class,
        () -> lifecycle.beginSubmit(newTask()));
  }

  @Test
  void closingDuringUploadBlocksStaleFailureAlertAndNavigation() {
    ListingSubmissionLifecycle lifecycle = new ListingSubmissionLifecycle();
    long token = lifecycle.beginUpload(() -> {});
    assertTrue(lifecycle.close());

    AtomicBoolean alertShown = new AtomicBoolean(false);
    AtomicBoolean navigated = new AtomicBoolean(false);
    boolean executed = lifecycle.runIfActive(token, () -> {
      alertShown.set(true);
      navigated.set(true);
    });

    assertFalse(executed);
    assertFalse(alertShown.get());
    assertFalse(navigated.get());
  }

  @Test
  void closingIsRejectedWhileCreateListingIsInFlight() {
    ListingSubmissionLifecycle lifecycle = new ListingSubmissionLifecycle();
    Task<Void> submitTask = newTask();
    long token = lifecycle.beginSubmit(submitTask);
    assertTrue(lifecycle.isBusy());
    assertTrue(lifecycle.isSubmitting());
    assertFalse(lifecycle.canClose());

    assertFalse(lifecycle.close());
    assertFalse(submitTask.isCancelled());
    assertTrue(lifecycle.isActive(token));

    assertTrue(lifecycle.finish(token));
    assertFalse(lifecycle.isBusy());
    assertTrue(lifecycle.canClose());
    assertFalse(lifecycle.isActive(token));
    assertTrue(lifecycle.close());
    assertTrue(lifecycle.isClosed());
  }

  @Test
  void staleCallbackAfterTaskFinishedCannotShowAlertOrNavigate() {
    ListingSubmissionLifecycle lifecycle = new ListingSubmissionLifecycle();
    long token = lifecycle.beginSubmit(newTask());
    assertTrue(lifecycle.finish(token));

    AtomicBoolean alertShown = new AtomicBoolean(false);
    AtomicBoolean navigated = new AtomicBoolean(false);
    boolean executed = lifecycle.runIfActive(token, () -> {
      alertShown.set(true);
      navigated.set(true);
    });

    assertFalse(executed);
    assertFalse(alertShown.get());
    assertFalse(navigated.get());
    assertFalse(lifecycle.finish(token));
  }

  @Test
  void newTaskInvalidatesPreviousGenerationToken() {
    ListingSubmissionLifecycle lifecycle = new ListingSubmissionLifecycle();
    AtomicBoolean firstCancelled = new AtomicBoolean(false);
    AtomicBoolean secondCancelled = new AtomicBoolean(false);
    long firstToken = lifecycle.beginUpload(() -> firstCancelled.set(true));
    assertTrue(lifecycle.finish(firstToken));

    long secondToken = lifecycle.beginUpload(() -> secondCancelled.set(true));
    assertFalse(lifecycle.isActive(firstToken));
    assertFalse(lifecycle.runIfActive(firstToken, () -> {
      throw new AssertionError("Stale callback must not run.");
    }));

    assertTrue(lifecycle.close());
    assertTrue(lifecycle.isClosed());
    assertTrue(secondToken != firstToken);
    assertFalse(firstCancelled.get());
    assertTrue(secondCancelled.get());
  }

  private static Task<Void> newTask() {
    return new Task<>() {
      @Override
      protected Void call() {
        return null;
      }
    };
  }
}
