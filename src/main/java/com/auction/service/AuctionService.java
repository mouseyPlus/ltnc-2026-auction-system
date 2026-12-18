package com.auction.service;

import com.auction.database.SessionDAO;
import com.auction.enums.ItemType;
import com.auction.model.Auction;
import com.auction.model.Bid;
import com.auction.model.Item;
import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Định nghĩa các nghiệp vụ cốt lõi quản lý phiên đấu giá và lượt đặt giá. */
public interface AuctionService {

  // CURRENT TOTAL: 14 METHODS

  /**
   * Tạo mới và lưu trữ một đợt đấu giá (auction session). Chỉ admin được phép tạo.
   *
   * @param session đợt đấu giá cần tạo (mã ID phải là null)
   * @return mã ID của đợt đấu giá vừa được tạo
   */
  Long createAuctionSession(SessionDAO.AuctionSession session);

  /**
   * Đặt một lượt trả giá mới cho phiên đấu giá.
   *
   * @param auction phiên đấu giá mục tiêu
   * @param bid thông tin lượt đặt giá cần xử lý
   * @return {@code true} nếu lượt đặt giá hợp lệ và được ghi nhận
   */
  boolean placeBid(Auction auction, Bid bid);

  /**
   * Chuyển phiên đấu giá từ trạng thái mở sang đang diễn ra.
   *
   * @param auction phiên đấu giá cần bắt đầu
   */
  void startAuction(Auction auction);

  /**
   * Kết thúc phiên đấu giá khi hết giờ hoặc hoàn tất.
   *
   * @param auction phiên đấu giá cần kết thúc
   */
  void finishAuction(Auction auction);

  /**
   * Tạo mới và lưu trữ một phiên đấu giá.
   *
   * @param auction phiên đấu giá cần tạo
   */
  void createAuction(Auction auction);

  /** Creates an item, its media gallery, and its auction atomically and idempotently. */
  ListingResult createListing(long sellerId, ListingCommand command);

  /**
   * Tìm phiên đấu giá theo mã định danh.
   *
   * @param auctionId mã định danh của phiên đấu giá
   * @return phiên đấu giá tìm thấy, hoặc {@code null} nếu không tồn tại
   */
  Auction findAuction(Long auctionId);

  /**
   * Lấy danh sách toàn bộ phiên đấu giá hiện có trong hệ thống.
   *
   * @return danh sách phiên đấu giá; trả về danh sách rỗng nếu chưa có phiên nào
   */
  List<Auction> getAllAuctions();

  /**
   * Lists every item owned by a seller with its auction history.
   *
   * @param ownerId authenticated seller user ID
   * @return owned inventory with zero or more seller-owned auctions per item
   */
  List<SellerInventoryItem> listSellerInventory(long ownerId);

  /** Adds an item to a user's favorites; returns false when it was already saved. */
  boolean addFavorite(long userId, long itemId);

  /** Removes an item from a user's favorites; returns false when it was not saved. */
  boolean removeFavorite(long userId, long itemId);

  /** Lists the current items saved by a user, including inactive items. */
  List<FavoriteEntry> listFavorites(long userId);

  /** Adds an auction session to a user's favorites; returns false when already saved. */
  boolean addSessionFavorite(long userId, long sessionId);

  /** Removes an auction session from a user's favorites; returns false when not saved. */
  boolean removeSessionFavorite(long userId, long sessionId);

  /** Lists the publicly visible auction sessions saved by a user. */
  List<SessionFavoriteEntry> listSessionFavorites(long userId);

  /** Lists finished auctions won by the supplied authenticated user. */
  List<WonLotEntry> listWonLots(long bidderId);

  /**
   * Returns all persisted auction sessions.
   *
   * @return list of auction sessions, or empty list if none exist
   */
  List<SessionDAO.AuctionSession> getAllSessions();

  /**
   * Returns the current lot count for each auction session.
   *
   * @return map of {@code sessionId -> currentLots}
   */
  Map<Long, Integer> getSessionLotCounts();

  /**
   * Tìm thông tin sản phẩm theo mã định danh.
   *
   * @param itemId mã định danh của sản phẩm
   * @return đối tượng {@code Item} tìm thấy, hoặc {@code null} nếu không tồn tại
   */
  Item findItem(Long itemId);

  /**
   * Finds the cover media ID assigned to an item.
   *
   * @param itemId persisted item ID
   * @return cover media ID, or {@code null} if no cover is assigned
   */
  default Long findCoverMediaId(Long itemId) {
    return null;
  }

  /**
   * Creates and persists a new item.
   *
   * @param item the new item to persist (must have a {@code null} ID)
   * @return the persisted {@link Item} with its generated ID assigned
   */
  Item createItem(Item item);

  /**
   * Updates editable fields of an active item owned by the authenticated seller.
   *
   * <p>Ownership is strictly enforced: administrator accounts receive no ownership bypass.</p>
   *
   * @param ownerId authenticated seller user ID
   * @param itemId persisted item ID
   * @param update replacement editable item fields
   * @return the updated persisted item
   * @throws ItemNotFoundException if the item does not exist
   * @throws SecurityException if the item belongs to another user
   * @throws ItemConflictException if the item is inactive or tied to auction integrity
   */
  Item updateItem(long ownerId, long itemId, ItemUpdate update);

  /**
   * Safely deactivates an active item owned by the authenticated seller.
   *
   * <p>Deactivation is soft-deletion: the row is preserved for referential integrity.
   * Ownership is strictly enforced: administrator accounts receive no ownership bypass.</p>
   *
   * @param ownerId authenticated seller user ID
   * @param itemId persisted item ID
   * @return the deactivated persisted item
   * @throws ItemNotFoundException if the item does not exist
   * @throws SecurityException if the item belongs to another user
   * @throws ItemConflictException if the item is inactive or tied to auction integrity
   */
  Item deleteItem(long ownerId, long itemId);

  /** Editable fields supplied by a seller product update request. */
  record ItemUpdate(
      String name,
      String description,
      ItemType category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone) {}

  /** Normalized fields for one logical listing submission. */
  record ListingCommand(
      String submissionId,
      String name,
      String description,
      ItemType category,
      String location,
      List<Long> mediaIds,
      long coverMediaId,
      long startingPrice,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Long sessionId,
      ItemDetails details,
      ListingContact contact) {
    public ListingCommand {
      mediaIds = mediaIds == null
          ? null
          : Collections.unmodifiableList(new ArrayList<>(mediaIds));
    }

    /** Creates a listing command without optional item details or contact. */
    public ListingCommand(
        String submissionId,
        String name,
        String description,
        ItemType category,
        String location,
        List<Long> mediaIds,
        long coverMediaId,
        long startingPrice,
        Instant startTimeUtc,
        Instant endTimeUtc,
        Long sessionId) {
      this(
          submissionId,
          name,
          description,
          category,
          location,
          mediaIds,
          coverMediaId,
          startingPrice,
          startTimeUtc,
          endTimeUtc,
          sessionId,
          null,
          null);
    }
  }

  /** Persisted models returned by the composite listing operation. */
  record ListingResult(String submissionId, Item item, Auction auction) {}

  /** Raised when a submission key is reused for different effective data. */
  final class ListingConflictException extends RuntimeException {
    public ListingConflictException() {
      super("submissionId was already used for a different listing payload");
    }
  }

  /**
   * Ghi nhận lượt đặt giá đã lưu vào lịch sử bộ nhớ của phiên.
   *
   * @param auction phiên đấu giá mục tiêu
   * @param bid lượt đặt giá đã được lưu trữ
   */
  void recordPersistedBid(Auction auction, Bid bid);

  /**
   * Thông báo cho các observer khi một lượt đặt giá được chấp nhận.
   *
   * @param auction phiên đấu giá mục tiêu
   * @param bid lượt đặt giá vừa được chấp nhận
   */
  void publishBidAccepted(Auction auction, Bid bid);

  /**
   * Tính bước giá tối thiểu hợp lệ tiếp theo của phiên đấu giá.
   *
   * @param auction phiên đấu giá cần tính bước giá
   * @return bước giá tối thiểu tính theo VND
   */
  long calculateMinimumIncrement(Auction auction);

  /**
   * Lấy mức giá hiện tại của phiên đấu giá.
   *
   * @param auction phiên đấu giá cần tra cứu
   * @return giá cao nhất hiện tại, hoặc giá khởi điểm nếu chưa có lượt đặt
   */
  Long getCurrentPrice(Auction auction);

  /**
   * Lấy lượt đặt giá cao nhất của phiên đấu giá.
   *
   * @param auction phiên đấu giá cần tra cứu
   * @return lượt đặt giá cao nhất, hoặc {@code null} nếu chưa có lượt đặt
   */
  Bid getHighestBid(Auction auction);

  /** Listener nhận thông báo ngay sau khi lượt đặt giá được commit thành công. */
  @FunctionalInterface
  interface BidCommitListener {

    /**
     * Xử lý sự kiện một lượt đặt giá vừa được commit.
     *
     * @param auction phiên đấu giá tương ứng
     * @param bid lượt đặt giá vừa commit
     * @param committedPrice mức giá đã chốt tại thời điểm commit
     */
    void onBidCommitted(Auction auction, Bid bid, long committedPrice);
  }

  /** One seller-owned item and its associated auction history. */
  record SellerInventoryItem(Item item, List<Auction> auctions) {
    public SellerInventoryItem {
      Objects.requireNonNull(item, "item");
      auctions = List.copyOf(auctions);
    }
  }

  /** One favorited item and its original favorite timestamp. */
  record FavoriteEntry(Item item, String favoritedAtUtc) {
    public FavoriteEntry {
      Objects.requireNonNull(item, "item");
      Objects.requireNonNull(favoritedAtUtc, "favoritedAtUtc");
    }
  }

  /** One favorited auction session and its original favorite timestamp. */
  record SessionFavoriteEntry(
      SessionDAO.AuctionSession session, String favoritedAtUtc) {
    public SessionFavoriteEntry {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(favoritedAtUtc, "favoritedAtUtc");
    }
  }

  /** A finished auction won by the supplied user, with its winning bid summary. */
  record WonLotEntry(
      Auction auction, Item item, long winningAmountVnd, Instant winningBidTimeUtc) {
    public WonLotEntry {
      Objects.requireNonNull(auction, "auction");
      Objects.requireNonNull(item, "item");
      Objects.requireNonNull(winningBidTimeUtc, "winningBidTimeUtc");
    }
  }

  /** Indicates that a favorite operation referenced a missing item. */
  final class ItemNotFoundException extends IllegalArgumentException {
    public ItemNotFoundException(long itemId) {
      super("Item " + itemId + " does not exist.");
    }
  }

  /** Indicates that a session favorite operation referenced a missing session. */
  final class SessionNotFoundException extends IllegalArgumentException {
    public SessionNotFoundException(long sessionId) {
      super("Auction session " + sessionId + " does not exist.");
    }
  }

  /** Indicates that an item mutation conflicts with item state or auction integrity. */
  final class ItemConflictException extends IllegalStateException {
    public ItemConflictException(String message) {
      super(message);
    }
  }

  /** Indicates that SQLite write contention exhausted bounded retries. */
  final class ServerBusyException extends IllegalStateException {
    /** Creates a busy failure preserving the underlying database exception. */
    public ServerBusyException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /**
   * Đăng ký listener lắng nghe sự kiện commit lượt đặt giá.
   *
   * @param listener listener cần đăng ký
   * @return {@code true} nếu service hỗ trợ và đã đăng ký listener
   */
  default boolean registerBidCommitListener(BidCommitListener listener) {
    return false;
  }
}