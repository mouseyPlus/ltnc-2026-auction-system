package com.auction.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Driver-level regression tests for SQLite immediate transactions and lock cleanup. */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class SqliteTransactionSupportTest {

  @TempDir
  Path tempDirectory;

  private ConnectionProvider baseProvider;

  @BeforeEach
  void setUp() throws Exception {
    String jdbcUrl =
        "jdbc:sqlite:" + tempDirectory.resolve("transaction_support.db").toAbsolutePath();
    baseProvider = () -> {
      Connection connection = DriverManager.getConnection(jdbcUrl);
      try (Statement statement = connection.createStatement()) {
        statement.execute("PRAGMA foreign_keys = ON");
        statement.execute("PRAGMA busy_timeout = 0");
      }
      return connection;
    };
    try (Connection connection = baseProvider.getConnection();
         Statement statement = connection.createStatement()) {
      statement.executeUpdate(
          "CREATE TABLE records (id INTEGER PRIMARY KEY, value TEXT NOT NULL)");
    }
  }

  @Test
  void commitReleasesImmediateWriteLockBeforeConnectionClose() throws Exception {
    AtomicBoolean closeCalled = new AtomicBoolean();
    AtomicBoolean lockAvailableBeforeClose = new AtomicBoolean();
    AtomicReference<Throwable> probeFailure = new AtomicReference<>();
    ConnectionProvider provider = () -> interceptClose(
        baseProvider.getConnection(),
        probeImmediateLockOnClose(closeCalled, lockAvailableBeforeClose, probeFailure));

    String result = SqliteTransactionSupport.executeInImmediateTransaction(
        provider,
        "Commit lock release test",
        connection -> {
          assertFalse(connection.getAutoCommit());
          insertRecord(connection, 1, "committed");
          return "committed-result";
        });

    assertEquals("committed-result", result);
    assertTrue(closeCalled.get());
    assertTrue(
        lockAvailableBeforeClose.get(),
        () -> "IMMEDIATE write lock remained before close: " + probeFailure.get());
    assertEquals("committed", findValue(1));
  }

  @Test
  void rollbackReleasesImmediateWriteLockBeforeConnectionClose() throws Exception {
    AtomicBoolean closeCalled = new AtomicBoolean();
    AtomicBoolean lockAvailableBeforeClose = new AtomicBoolean();
    AtomicReference<Throwable> probeFailure = new AtomicReference<>();
    ConnectionProvider provider = () -> interceptClose(
        baseProvider.getConnection(),
        probeImmediateLockOnClose(closeCalled, lockAvailableBeforeClose, probeFailure));

    SQLException failure = assertThrows(
        SQLException.class,
        () -> SqliteTransactionSupport.executeInImmediateTransaction(
            provider,
            "Rollback lock release test",
            connection -> {
              insertRecord(connection, 2, "rolled-back");
              throw new SQLException("simulated work failure");
            }));

    assertEquals("simulated work failure", failure.getMessage());
    assertTrue(closeCalled.get());
    assertTrue(
        lockAvailableBeforeClose.get(),
        () -> "IMMEDIATE write lock remained before close: " + probeFailure.get());
    assertNull(findValue(2));
  }

  @Test
  void shouldCommitFalseRollsBackAndReleasesWriteLockBeforeClose() throws Exception {
    AtomicBoolean closeCalled = new AtomicBoolean();
    AtomicBoolean lockAvailableBeforeClose = new AtomicBoolean();
    AtomicReference<Throwable> probeFailure = new AtomicReference<>();
    ConnectionProvider provider = () -> interceptClose(
        baseProvider.getConnection(),
        probeImmediateLockOnClose(closeCalled, lockAvailableBeforeClose, probeFailure));

    String result = SqliteTransactionSupport.executeInImmediateTransaction(
        provider,
        "Skipped commit lock release test",
        connection -> {
          insertRecord(connection, 3, "skipped");
          return "skip";
        },
        "commit"::equals);

    assertEquals("skip", result);
    assertTrue(closeCalled.get());
    assertTrue(
        lockAvailableBeforeClose.get(),
        () -> "IMMEDIATE write lock remained before close: " + probeFailure.get());
    assertNull(findValue(3));
  }

  @Test
  void overlappingImmediateLockBlocksWorkUntilFreshConnectionAttemptSucceeds() throws Exception {
    CountDownLatch firstBeginFailed = new CountDownLatch(1);
    CountDownLatch releaseFirstAttempt = new CountDownLatch(1);
    CountDownLatch workEntered = new CountDownLatch(1);
    AtomicInteger opened = new AtomicInteger();
    AtomicInteger workInvocations = new AtomicInteger();
    AtomicReference<SQLException> firstFailure = new AtomicReference<>();
    List<Connection> delegates = new ArrayList<>();
    Connection lockHolder = baseProvider.getConnection();
    boolean holderLockReleased = false;
    try {
      try (Statement statement = lockHolder.createStatement()) {
        statement.execute("BEGIN IMMEDIATE");
        statement.executeUpdate("INSERT INTO records (id, value) VALUES (1, 'holder')");
      }
      ConnectionProvider provider = () -> {
        Connection delegate = baseProvider.getConnection();
        delegates.add(delegate);
        boolean firstAttempt = opened.incrementAndGet() == 1;
        return interceptFirstImmediateBegin(
            delegate, firstAttempt, firstBeginFailed, releaseFirstAttempt, firstFailure);
      };

      ExecutorService executor = Executors.newSingleThreadExecutor();
      try {
        Future<String> future = executor.submit(() ->
            SqliteTransactionSupport.executeInImmediateTransaction(
                provider,
                "Overlapping lock test",
                connection -> {
                  workInvocations.incrementAndGet();
                  workEntered.countDown();
                  insertRecord(connection, 2, "second");
                  return "committed";
                }));

        assertTrue(firstBeginFailed.await(5, TimeUnit.SECONDS));
        assertEquals(1, opened.get());
        assertEquals(1, workEntered.getCount());
        assertEquals(0, workInvocations.get());
        assertTrue(SqliteTransactionSupport.isBusy(firstFailure.get()));

        try (Statement statement = lockHolder.createStatement()) {
          statement.execute("ROLLBACK");
        }
        holderLockReleased = true;
        releaseFirstAttempt.countDown();

        assertEquals("committed", future.get(5, TimeUnit.SECONDS));
      } finally {
        releaseFirstAttempt.countDown();
        executor.shutdownNow();
        executor.awaitTermination(5, TimeUnit.SECONDS);
      }
    } finally {
      releaseFirstAttempt.countDown();
      if (!holderLockReleased) {
        try {
          try (Statement statement = lockHolder.createStatement()) {
            statement.execute("ROLLBACK");
          }
        } catch (SQLException ignored) {
          // Best-effort cleanup; the primary test failure is reported separately.
        }
      }
      try {
        lockHolder.close();
      } catch (SQLException ignored) {
        // Best-effort cleanup; the primary test failure is reported separately.
      }
    }

    assertEquals(2, opened.get());
    assertEquals(2, delegates.size());
    assertNotSame(delegates.get(0), delegates.get(1));
    assertEquals(1, workInvocations.get());
    assertEquals(0, workEntered.getCount());
    assertNull(findValue(1));
    assertEquals("second", findValue(2));
  }

  private Consumer<Connection> probeImmediateLockOnClose(
      AtomicBoolean closeCalled,
      AtomicBoolean lockAvailableBeforeClose,
      AtomicReference<Throwable> probeFailure) {
    return delegate -> {
      closeCalled.set(true);
      try (Connection probe = baseProvider.getConnection()) {
        try (Statement statement = probe.createStatement()) {
          statement.execute("BEGIN IMMEDIATE");
        }
        lockAvailableBeforeClose.set(true);
        try (Statement statement = probe.createStatement()) {
          statement.execute("ROLLBACK");
        }
      } catch (SQLException | RuntimeException failure) {
        probeFailure.set(failure);
      }
    };
  }

  private static Connection interceptClose(
      Connection delegate, Consumer<Connection> beforeClose) {
    return (Connection) Proxy.newProxyInstance(
        Connection.class.getClassLoader(),
        new Class<?>[] {Connection.class},
        (proxy, method, args) -> {
          if ("close".equals(method.getName())) {
            beforeClose.accept(delegate);
          }
          try {
            return method.invoke(delegate, args);
          } catch (InvocationTargetException invocation) {
            throw invocation.getCause();
          }
        });
  }

  private static Connection interceptFirstImmediateBegin(
      Connection delegate,
      boolean firstAttempt,
      CountDownLatch firstBeginFailed,
      CountDownLatch releaseFirstAttempt,
      AtomicReference<SQLException> firstFailure) {
    return (Connection) Proxy.newProxyInstance(
        Connection.class.getClassLoader(),
        new Class<?>[] {Connection.class},
        (proxy, method, args) -> {
          if (firstAttempt
              && "setAutoCommit".equals(method.getName())
              && args != null
              && args.length == 1
              && Boolean.FALSE.equals(args[0])) {
            try {
              return method.invoke(delegate, args);
            } catch (InvocationTargetException invocation) {
              Throwable cause = invocation.getCause();
              if (cause instanceof SQLException sqlFailure) {
                if (firstFailure.compareAndSet(null, sqlFailure)) {
                  firstBeginFailed.countDown();
                  awaitGate(releaseFirstAttempt);
                }
                throw sqlFailure;
              }
              throw cause;
            }
          }
          try {
            return method.invoke(delegate, args);
          } catch (InvocationTargetException invocation) {
            throw invocation.getCause();
          }
        });
  }

  private static void awaitGate(CountDownLatch latch) throws SQLException {
    try {
      if (!latch.await(5, TimeUnit.SECONDS)) {
        throw new SQLException("Timed out waiting for deterministic test gate");
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new SQLException("Interrupted waiting for deterministic test gate", interrupted);
    }
  }

  private static void insertRecord(Connection connection, long id, String value)
      throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(
        "INSERT INTO records (id, value) VALUES (?, ?)")) {
      statement.setLong(1, id);
      statement.setString(2, value);
      statement.executeUpdate();
    }
  }

  private String findValue(long id) throws SQLException {
    try (Connection connection = baseProvider.getConnection();
         PreparedStatement statement = connection.prepareStatement(
             "SELECT value FROM records WHERE id = ?")) {
      statement.setLong(1, id);
      try (ResultSet resultSet = statement.executeQuery()) {
        return resultSet.next() ? resultSet.getString(1) : null;
      }
    }
  }
}
