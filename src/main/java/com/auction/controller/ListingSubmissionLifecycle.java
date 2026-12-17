package com.auction.controller;

import java.util.Objects;
import javafx.concurrent.Task;

/**
 * Tracks the active listing submission task and guards Task callbacks with a generation token.
 *
 * <p>All state transitions and callback guards are expected to run on the JavaFX Application
 * Thread.
 */
final class ListingSubmissionLifecycle {

  enum Phase {
    IDLE,
    UPLOADING,
    SUBMITTING,
    CLOSED
  }

  private long generation;
  private Phase phase = Phase.IDLE;
  private Task<?> activeTask;
  private Runnable uploadCancelHook;

  /**
   * Starts tracking a gallery upload task.
   *
   * @param task upload task that may be cancelled when the form closes
   * @return generation token for the active upload
   */
  long beginUpload(Task<?> task) {
    Objects.requireNonNull(task, "task");
    return beginTask(task, null, Phase.UPLOADING);
  }

  /**
   * Starts tracking an upload with a cancellation hook for tests without a JavaFX toolkit.
   *
   * @param cancelAction action invoked when the form closes during upload
   * @return generation token for the active upload
   */
  long beginUpload(Runnable cancelAction) {
    Objects.requireNonNull(cancelAction, "cancelAction");
    return beginTask(null, cancelAction, Phase.UPLOADING);
  }

  /**
   * Starts tracking the final create-listing task.
   *
   * @param task create-listing task that must not be treated as cancellable by closing the form
   * @return generation token for the active submission
   */
  long beginSubmit(Task<?> task) {
    Objects.requireNonNull(task, "task");
    return beginTask(task, null, Phase.SUBMITTING);
  }

  private long beginTask(Task<?> task, Runnable cancelAction, Phase nextPhase) {
    if (phase != Phase.IDLE) {
      throw new IllegalStateException("A listing task is already active.");
    }
    generation++;
    activeTask = task;
    uploadCancelHook = cancelAction;
    phase = nextPhase;
    return generation;
  }

  /**
   * Checks whether a callback token still belongs to the active controller task.
   *
   * @param token generation token captured when the task started
   * @return whether the callback is still current
   */
  boolean isActive(long token) {
    return phase != Phase.IDLE
        && phase != Phase.CLOSED
        && token == generation;
  }

  /**
   * Runs an action only when the callback token is still current.
   *
   * @param token generation token captured when the task started
   * @param action UI or state update guarded by the token
   * @return whether the action ran
   */
  boolean runIfActive(long token, Runnable action) {
    Objects.requireNonNull(action, "action");
    if (!isActive(token)) {
      return false;
    }
    action.run();
    return true;
  }

  /**
   * Finishes the active task and invalidates its token so late callbacks are ignored.
   *
   * @param token generation token captured when the task started
   * @return whether the token was current
   */
  boolean finish(long token) {
    if (!isActive(token)) {
      return false;
    }
    activeTask = null;
    uploadCancelHook = null;
    generation++;
    phase = Phase.IDLE;
    return true;
  }

  /**
   * Checks whether closing the form is currently allowed.
   *
   * @return {@code true} while idle or uploading, {@code false} during final submission or after
   *     closure
   */
  boolean canClose() {
    return phase == Phase.IDLE || phase == Phase.UPLOADING;
  }

  /**
   * Marks the lifecycle closed and cancels any active upload task.
   *
   * <p>Closing is refused while the final create-listing request is in flight because the server
   * may already commit that request.
   *
   * @return whether the lifecycle transitioned to closed
   */
  boolean close() {
    if (!canClose()) {
      return false;
    }
    generation++;
    final Task<?> task = activeTask;
    final Runnable cancelAction = uploadCancelHook;
    activeTask = null;
    uploadCancelHook = null;
    phase = Phase.CLOSED;
    if (task != null) {
      task.cancel(true);
    } else if (cancelAction != null) {
      cancelAction.run();
    }
    return true;
  }

  boolean isClosed() {
    return phase == Phase.CLOSED;
  }

  boolean isBusy() {
    return phase == Phase.UPLOADING || phase == Phase.SUBMITTING;
  }

  boolean isSubmitting() {
    return phase == Phase.SUBMITTING;
  }
}
