package com.auction.service;

import com.auction.database.AuctionDAO;
import com.auction.enums.AuctionStatus;
import com.auction.model.Auction;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Bộ lập lịch tự động chuyển trạng thái OPEN -> RUNNING -> FINISHED theo thời gian UTC. */
public class AuctionScheduler implements AutoCloseable {
  private static final long DEFAULT_PERIOD_MS = 1000L;

  private final AuctionService auctionService;
  private final AuctionDAO auctionDao;
  private volatile LifecycleListener listener;
  private ScheduledExecutorService executor;

  /** Callback nhận thông báo khi một phiên vừa chuyển sang RUNNING hoặc FINISHED. */
  public interface LifecycleListener {

    /** Gọi ngay sau khi phiên chuyển từ OPEN sang RUNNING. */
    void onAuctionStarted(Auction auction, Instant startedAt);

    /** Gọi ngay sau khi phiên chuyển sang FINISHED. */
    void onAuctionClosed(Auction auction, Instant closedAt);
  }

  /**
   * Khởi tạo bộ lập lịch vòng đời phiên đấu giá.
   *
   * @param auctionService dịch vụ xử lý chuyển trạng thái và cache phiên
   * @param auctionDao DAO truy vấn các phiên đang OPEN hoặc RUNNING
   */
  public AuctionScheduler(AuctionService auctionService, AuctionDAO auctionDao) {
    this.auctionService = Objects.requireNonNull(auctionService, "auctionService");
    this.auctionDao = Objects.requireNonNull(auctionDao, "auctionDao");
  }

  /** Đăng ký đối tượng lắng nghe sự kiện mở/đóng phiên (thường là Gateway). */
  public void setListener(LifecycleListener listener) {
    this.listener = listener;
  }

  /** Bắt đầu quét nền với chu kỳ mặc định 1 giây. */
  public void start() {
    start(DEFAULT_PERIOD_MS);
  }

  /** Bắt đầu quét nền với chu kỳ tùy chỉnh (tính bằng mili-giây). */
  public synchronized void start(long periodMs) {
    // Kiểm tra chu kỳ trước khi tạo executor để tránh rò rỉ luồng
    if (periodMs <= 0) {
      throw new IllegalArgumentException("periodMs must be positive: " + periodMs);
    }
    if (executor != null) {
      return;
    }

    executor = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "auction-scheduler");
      t.setDaemon(true);
      return t;
    });

    executor.scheduleAtFixedRate(this::pollSafe, periodMs, periodMs, TimeUnit.MILLISECONDS);
  }

  /**
   * Quét một lượt toàn bộ phiên OPEN và RUNNING trong DB (có thể gọi trực tiếp khi viết test).
   */
  public void pollOnce() {
    try {
      for (Auction open : auctionDao.findByStatus(AuctionStatus.OPEN)) {
        syncAuctionById(open.getId());
      }
      for (Auction running : auctionDao.findByStatus(AuctionStatus.RUNNING)) {
        syncAuctionById(running.getId());
      }
    } catch (SQLException _) {
      // Thử lại ở chu kỳ quét kế tiếp
    }
  }

  /**
   * Kiểm tra và chuyển trạng thái ngay lập tức cho một phiên cụ thể nếu đã đến hạn.
   *
   * @param auction phiên đấu giá đang được quản lý
   */
  public void syncIfDue(Auction auction) {
    if (auction == null) {
      return;
    }

    Instant now = Instant.now();
    AuctionStatus status = auction.getStatus();

    if (status == AuctionStatus.OPEN) {
      if (!now.isBefore(auction.getEndTimeUtc())) {
        tryFinish(auction, now);
      } else if (!now.isBefore(auction.getStartTimeUtc())) {
        tryStart(auction, now);
      }
    } else if (status == AuctionStatus.RUNNING && !now.isBefore(auction.getEndTimeUtc())) {
      tryFinish(auction, now);
    }
  }

  @Override
  public synchronized void close() {
    if (executor == null) {
      return;
    }
    executor.shutdownNow();
    try {
      boolean terminated = executor.awaitTermination(
              5,
              TimeUnit.SECONDS
      );
      if (!terminated) {
        throw new IllegalStateException(
                "AuctionScheduler did not terminate in time"
        );
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      executor = null;
    }
  }

  private void pollSafe() {
    try {
      pollOnce();
    } catch (RuntimeException _) {
      // Giữ luồng scheduler sống kể cả khi gặp lỗi tạm thời
    }
  }

  private void syncAuctionById(Long auctionId) {
    try {
      Auction managed = auctionService.findAuction(auctionId);
      if (managed != null) {
        syncIfDue(managed);
      }
    } catch (RuntimeException _) {
      // Thử lại phiên này ở chu kỳ quét kế tiếp
    }
  }

  private void tryStart(Auction auction, Instant now) {
    try {
      auctionService.startAuction(auction);
    } catch (IllegalStateException _) {
      // Luồng khác đã chuyển trạng thái trước
      return;
    }

    LifecycleListener currentListener = listener;
    if (currentListener != null) {
      try {
        currentListener.onAuctionStarted(auction, now);
      } catch (IllegalStateException _) {
        // Không để lỗi phía listener ảnh hưởng vòng quét scheduler
      }
    }
  }

  private void tryFinish(Auction auction, Instant now) {
    try {
      auctionService.finishAuction(auction);
    } catch (IllegalStateException ignored) {
      // Luồng khác đã chuyển trạng thái trước
      return;
    }

    LifecycleListener currentListener = listener;
    if (currentListener != null) {
      try {
        currentListener.onAuctionClosed(auction, now);
      } catch (RuntimeException _) {
        // Không để lỗi phía listener ảnh hưởng vòng quét scheduler
      }
    }
  }
}