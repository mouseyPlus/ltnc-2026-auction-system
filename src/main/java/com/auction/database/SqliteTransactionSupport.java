package com.auction.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;

/** Shared SQLite immediate-transaction and bounded busy-retry support. */
public final class SqliteTransactionSupport {

  private static final int MAX_BUSY_ATTEMPTS = 3;
  private static final long BASE_BACKOFF_MILLIS = 25L;
  private static final String COMMIT_SQL = "COMMIT";
  private static final String ROLLBACK_SQL = "ROLLBACK";

  private SqliteTransactionSupport() {}

  /** Work executed using a caller-managed transaction connection. */
  @FunctionalInterface
  public interface TransactionWork<T> {

    /**
     * Executes transactional database work.
     *
     * @param connection active transaction connection
     * @return work result
     * @throws SQLException if database access fails
     */
    T execute(Connection connection) throws SQLException;
  }

  /**
   * Executes work inside an immediate SQLite transaction and commits on success.
   *
   * <p>The transaction is rolled back on any failure. Only recognized SQLite busy or locked
   * failures are retried, each attempt using a fresh connection and transaction.</p>
   *
   * @param connectionProvider provider supplying fresh connections
   * @param operation operation label used in terminal failure messages
   * @param work transactional work to execute
   * @param <T> work result type
   * @return work result after a successful commit
   * @throws SQLException if work fails, or if busy contention exhausts bounded retries
   */
  public static <T> T executeInImmediateTransaction(
      ConnectionProvider connectionProvider,
      String operation,
      TransactionWork<T> work) throws SQLException {
    return executeInImmediateTransaction(
        connectionProvider, operation, work, result -> true);
  }

  /**
   * Executes work inside an immediate SQLite transaction.
   *
   * <p>When the commit predicate evaluates to {@code false}, the transaction is rolled back
   * and the work result is returned without retrying.</p>
   *
   * @param connectionProvider provider supplying fresh connections
   * @param operation operation label used in terminal failure messages
   * @param work transactional work to execute
   * @param shouldCommit decides whether a returned result should be committed
   * @param <T> work result type
   * @return work result
   * @throws SQLException if work fails, or if busy contention exhausts bounded retries
   */
  public static <T> T executeInImmediateTransaction(
      ConnectionProvider connectionProvider,
      String operation,
      TransactionWork<T> work,
      Predicate<T> shouldCommit) throws SQLException {
    Objects.requireNonNull(connectionProvider, "connectionProvider");
    Objects.requireNonNull(operation, "operation");
    Objects.requireNonNull(work, "work");
    Objects.requireNonNull(shouldCommit, "shouldCommit");

    SQLException lastBusyFailure = null;
    for (int attempt = 0; attempt < MAX_BUSY_ATTEMPTS; attempt++) {
      try {
        return executeAttempt(connectionProvider, operation, work, shouldCommit);
      } catch (SQLException failure) {
        if (!isBusy(failure)) {
          throw failure;
        }
        lastBusyFailure = failure;
        if (attempt == MAX_BUSY_ATTEMPTS - 1) {
          break;
        }
        sleepBeforeRetry(operation, failure, attempt + 1);
      }
    }
    throw new SQLException(
        operation + " failed after " + MAX_BUSY_ATTEMPTS
            + " attempts due to SQLite contention",
        lastBusyFailure);
  }

  /**
   * Begins an immediate SQLite transaction on the supplied connection.
   *
   * @param connection SQLite connection
   * @throws SQLException if the transaction cannot be started
   */
  public static void beginImmediate(Connection connection) throws SQLException {
    Objects.requireNonNull(connection, "connection");
    if (connection.isWrapperFor(SQLiteConnection.class)) {
      SQLiteConnection sqliteConnection = connection.unwrap(SQLiteConnection.class);
      sqliteConnection.getConnectionConfig()
          .setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
    }
    connection.setAutoCommit(false);
  }

  /**
   * Returns whether a failure represents recognized SQLite busy or locked contention.
   *
   * @param failure database exception to inspect
   * @return {@code true} only for recognized SQLite contention failures
   */
  public static boolean isBusy(SQLException failure) {
    return failure != null
        && !(failure instanceof NonRetryableTransactionException)
        && isBusyFailure(failure, newIdentitySet());
  }

  private static <T> T executeAttempt(
      ConnectionProvider connectionProvider,
      String operation,
      TransactionWork<T> work,
      Predicate<T> shouldCommit) throws SQLException {
    Connection connection = null;
    T result;
    try {
      connection = connectionProvider.getConnection();
      beginImmediate(connection);
    } catch (SQLException | RuntimeException failure) {
      closeSuppressing(connection, failure);
      throw failure;
    }
    try {
      result = work.execute(connection);
    } catch (SQLException | RuntimeException failure) {
      rollbackSuppressing(connection, failure);
      closeSuppressing(connection, failure);
      throw failure;
    }
    boolean commitRequested;
    try {
      commitRequested = shouldCommit.test(result);
    } catch (RuntimeException failure) {
      rollbackSuppressing(connection, failure);
      closeSuppressing(connection, failure);
      throw failure;
    }
    if (!commitRequested) {
      rollbackWithoutCommit(connection, operation);
      closeAfterUncommittedTransaction(connection, operation);
      return result;
    }
    commitOrFailAmbiguous(connection, operation);
    closeAfterCommittedTransaction(connection, operation);
    return result;
  }

  private static void commitOrFailAmbiguous(Connection connection, String operation)
      throws SQLException {
    try {
      executeTransactionControl(connection, COMMIT_SQL);
    } catch (SQLException | RuntimeException commitFailure) {
      rollbackSuppressing(connection, commitFailure);
      closeSuppressing(connection, commitFailure);
      throw new NonRetryableTransactionException(
          operation
              + " commit outcome is unknown (transaction may or may not have committed);"
              + " operation was not retried",
          commitFailure);
    }
  }

  private static void rollbackWithoutCommit(Connection connection, String operation)
      throws SQLException {
    try {
      executeTransactionControl(connection, ROLLBACK_SQL);
    } catch (SQLException | RuntimeException rollbackFailure) {
      closeSuppressing(connection, rollbackFailure);
      throw new NonRetryableTransactionException(
          operation + " rollback failed before transaction completion",
          rollbackFailure);
    }
  }

  private static void closeAfterUncommittedTransaction(Connection connection, String operation)
      throws SQLException {
    try {
      connection.close();
    } catch (SQLException | RuntimeException closeFailure) {
      throw new NonRetryableTransactionException(
          operation + " rolled back but connection cleanup failed",
          closeFailure);
    }
  }

  private static void closeAfterCommittedTransaction(Connection connection, String operation)
      throws SQLException {
    try {
      connection.close();
    } catch (SQLException | RuntimeException closeFailure) {
      throw new NonRetryableTransactionException(
          operation + " committed but connection cleanup failed; operation was not retried",
          closeFailure);
    }
  }

  private static void executeTransactionControl(Connection connection, String sql)
      throws SQLException {
    // Explicit SQL avoids SQLiteConnection.commit()/rollback(), which immediately execute
    // transactionPrefix() again. The Statement path calls ensureAutoCommit(false), which is
    // a no-op while JDBC autoCommit remains false.
    try (Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private static void rollbackSuppressing(Connection connection, Throwable failure) {
    try {
      executeTransactionControl(connection, ROLLBACK_SQL);
    } catch (SQLException | RuntimeException rollbackFailure) {
      failure.addSuppressed(rollbackFailure);
    }
  }

  private static void closeSuppressing(Connection connection, Throwable failure) {
    if (connection == null) {
      return;
    }
    try {
      connection.close();
    } catch (SQLException | RuntimeException closeFailure) {
      failure.addSuppressed(closeFailure);
    }
  }

  private static void sleepBeforeRetry(
      String operation, SQLException busyFailure, int attempt) throws SQLException {
    try {
      Thread.sleep(BASE_BACKOFF_MILLIS * attempt);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      SQLException failure = new SQLException(
          operation + " was interrupted while retrying after SQLite contention",
          busyFailure);
      failure.addSuppressed(interrupted);
      throw failure;
    }
  }

  private static Set<Throwable> newIdentitySet() {
    return Collections.newSetFromMap(new IdentityHashMap<>());
  }

  private static boolean isBusyFailure(Throwable failure, Set<Throwable> visited) {
    if (failure == null || !visited.add(failure)) {
      return false;
    }
    if (failure instanceof SQLException sqlFailure) {
      int primaryCode = sqlFailure.getErrorCode() & 0xff;
      if (primaryCode == 5 || primaryCode == 6) {
        return true;
      }
      if (isBusyFailure(sqlFailure.getNextException(), visited)) {
        return true;
      }
    }
    String message = failure.getMessage();
    if (message != null) {
      String lower = message.toLowerCase(Locale.ROOT);
      if (lower.contains("database is locked")
          || lower.contains("database table is locked")
          || lower.contains("database is busy")
          || lower.contains("sqlite_busy")
          || lower.contains("busy_snapshot")) {
        return true;
      }
    }
    return isBusyFailure(failure.getCause(), visited);
  }

  private static final class NonRetryableTransactionException extends SQLException {

    private static final long serialVersionUID = 1L;

    private NonRetryableTransactionException(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
