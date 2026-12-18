package com.auction.network;

import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Cổng giao tiếp giữa tầng mạng (Network) và tầng dịch vụ nghiệp vụ đấu giá (Backend).
 */
public interface AuctionServiceGateway {

  // CURRENT TOTAL: 29

  /**
   * Đăng ký tài khoản người dùng mới.
   *
   * @param username tên đăng nhập
   * @param phone số điện thoại
   * @param email địa chỉ email
   * @param password mật khẩu
   * @return kết quả xử lý đăng ký tài khoản
   * @throws ServiceException nếu xảy ra lỗi trong quá trình xử lý ở tầng dịch vụ
   */
  RegisterResult register(String username, String phone, String email, String password)
      throws ServiceException;

  /**
   * Xác thực thông tin đăng nhập của người dùng.
   *
   * @param username tên đăng nhập
   * @param password mật khẩu tài khoản
   * @return kết quả xác thực chứa thông tin phiên hoặc mã lỗi từ chối
   * @throws ServiceException nếu xảy ra lỗi hệ thống trong quá trình xác thực
   */
  AuthResult authenticate(String username, String password) throws ServiceException;

  /**
   * Creates and persists a new item owned by the authenticated user.
   *
   * @param ownerId authenticated owner's user ID
   * @param name item display name
   * @param description optional item description
   * @param category item category name
   * @param location optional item location
   * @param imagePath optional cover image path
   * @return snapshot of the persisted item
   * @throws ServiceException if validation fails or persistence encounters an error
   */
  ItemSnapshot createItem(
      long ownerId,
      String name,
      String description,
      String category,
      String location,
      String imagePath)
      throws ServiceException;

  /**
   * Creates an item and returns it with the supplied owner profile fields.
   *
   * @param ownerId authenticated owner's user ID
   * @param name item display name
   * @param description optional item description
   * @param category item category name
   * @param location optional item location
   * @param imagePath optional cover image path
   * @param ownerName owner display name
   * @param ownerEmail owner email address
   * @param ownerPhone owner phone number
   * @return snapshot of the persisted item including owner profile fields
   * @throws ServiceException if validation fails or persistence encounters an error
   */
  ItemSnapshot createItem(
      long ownerId,
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone)
      throws ServiceException;

  /**
   * Updates editable fields of an item owned by the authenticated seller.
   *
   * @param ownerId authenticated owner's user ID
   * @param itemId persisted item ID
   * @param name replacement item display name
   * @param description optional replacement description
   * @param category replacement item category name
   * @param location optional replacement location
   * @param imagePath optional replacement cover image path
   * @param ownerName replacement owner display name
   * @param ownerEmail replacement owner email address
   * @param ownerPhone replacement owner phone number
   * @return snapshot of the updated item
   * @throws ServiceException if validation, ownership, state, or persistence checks fail
   */
  ItemSnapshot updateItem(
      long ownerId,
      long itemId,
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone)
      throws ServiceException;

  /**
   * Safely deactivates an active item owned by the authenticated seller.
   *
   * @param ownerId authenticated owner's user ID
   * @param itemId persisted item ID
   * @return snapshot of the deactivated item
   * @throws ServiceException if validation, ownership, state, or persistence checks fail
   */
  ItemSnapshot deleteItem(long ownerId, long itemId) throws ServiceException;

  /**
   * Creates a new auction, optionally submitting it to a specific auction session.
   *
   * @param sellerId authenticated seller user ID
   * @param itemId persisted item ID owned by the seller
   * @param sessionId optional auction session ID, or {@code null} for a standalone auction
   * @param startingPrice non-negative starting price
   * @param startTimeUtc start timestamp in ISO-8601 UTC format
   * @param endTimeUtc end timestamp in ISO-8601 UTC format
   * @return snapshot of the newly created auction
   * @throws ServiceException if validation fails, session is full/closed, or persistence fails
   */
  AuctionSnapshot createAuction(
      long sellerId,
      long itemId,
      Long sessionId,
      long startingPrice,
      String startTimeUtc,
      String endTimeUtc)
      throws ServiceException;

  /** Creates an item, its uploaded-media gallery, and its auction atomically. */
  ListingSnapshot createListing(
      long sellerId,
      String submissionId,
      String name,
      String description,
      String category,
      String location,
      List<Long> mediaIds,
      long coverMediaId,
      long startingPrice,
      String startTimeUtc,
      String endTimeUtc,
      Long sessionId)
      throws ServiceException;

  /** Creates an item, optional details, gallery, auction, and contact atomically. */
  ListingSnapshot createListing(
      long sellerId,
      String submissionId,
      String name,
      String description,
      String category,
      String location,
      List<Long> mediaIds,
      long coverMediaId,
      long startingPrice,
      String startTimeUtc,
      String endTimeUtc,
      Long sessionId,
      ItemDetails details,
      ListingContact contact)
      throws ServiceException;

  /**
   * Lấy trạng thái hiện tại của một phiên đấu giá theo mã định danh.
   *
   * @param auctionId mã phiên đấu giá cần truy vấn
   * @return ảnh chụp trạng thái hiện tại của phiên đấu giá
   * @throws ServiceException nếu không tìm thấy phiên đấu giá hoặc xảy ra lỗi hệ thống
   */
  AuctionSnapshot getAuction(long auctionId) throws ServiceException;

  /**
   * Lấy danh sách toàn bộ phiên đấu giá để hiển thị trên màn hình chính.
   *
   * @return danh sách thông tin tóm tắt của các phiên đấu giá (rỗng nếu chưa có dữ liệu)
   * @throws ServiceException nếu xảy ra lỗi trong quá trình truy vấn ở tầng dịch vụ
   */
  List<AuctionListItem> listAuctions() throws ServiceException;

  /**
   * Lists every item owned by the authenticated seller with its auction history.
   *
   * @param ownerId authenticated user ID from the active session
   * @return owned inventory, including items without auctions
   * @throws ServiceException if querying inventory fails
   */
  List<MySellingItem> listMySelling(long ownerId) throws ServiceException;

  /**
   * Retrieves public lot details for the specified auction.
   */
  PublicLotDetail getPublicLotDetail(long auctionId) throws ServiceException;

  /**
   * Retrieves the chronological bid history of an auction.
   *
   * @param auctionId auction identifier
   * @return accepted bids ordered from oldest to newest
   * @throws ServiceException if the auction does not exist or retrieval fails
   */
  List<BidHistoryEntry> getBidHistory(long auctionId) throws ServiceException;

  /** Adds an item to the authenticated user's favorites. */
  boolean addFavorite(long userId, long itemId) throws ServiceException;

  /** Removes an item from the authenticated user's favorites. */
  boolean removeFavorite(long userId, long itemId) throws ServiceException;

  /** Lists the authenticated user's favorites, including inactive items. */
  List<MyFavoriteItem> listMyFavorites(long userId) throws ServiceException;

  /** Lists finished auctions won by the authenticated user's session identity. */
  List<MyWonLot> listMyWonLots(long userId) throws ServiceException;

  /**
   * Lists all auction sessions with their current lot capacity and schedule.
   *
   * @return list of auction session snapshots (empty if none exist)
   * @throws ServiceException if querying sessions fails
   */
  List<AuctionSessionSnapshot> listAuctionSessions() throws ServiceException;

  /**
   * Creates and persists a new auction session. Admin-only operation.
   *
   * @param name session display name
   * @param description optional session description
   * @param location optional session-level location
   * @param viewingTime optional session-level viewing-time information
   * @param category session category name
   * @param startTimeUtc scheduled start time in ISO-8601 UTC format
   * @param endTimeUtc scheduled end time in ISO-8601 UTC format
   * @param submissionDeadlineUtc lot submission deadline in ISO-8601 UTC format
   * @param maxLots maximum number of lots allowed in the session, or null for default
   * @param status session status (e.g. {@code OPEN}, {@code DRAFT})
   * @return the created auction session snapshot
   * @throws ServiceException if validation fails or persistence encounters an error
   */
  AuctionSessionSnapshot createAuctionSession(
      String name,
      String description,
      String location,
      String viewingTime,
      String category,
      String startTimeUtc,
      String endTimeUtc,
      String submissionDeadlineUtc,
      Integer maxLots,
      String status)
      throws ServiceException;

  /**
   * Thực hiện đặt giá cho một phiên đấu giá đang diễn ra.
   *
   * @param auctionId mã phiên đấu giá
   * @param bidderId mã người đặt giá lấy từ phiên đã xác thực
   * @param amount số tiền đặt giá
   * @return kết quả chấp nhận hoặc từ chối lượt đặt giá
   * @throws ServiceException nếu xảy ra lỗi hệ thống trong quá trình xử lý đặt giá
   */
  BidResult placeBid(long auctionId, long bidderId, long amount) throws ServiceException;

  /**
   * Retrieves the profile of the currently authenticated user.
   *
   * @param userId authenticated user ID from the active session
   * @return profile snapshot with user ID, username, display name, email, phone, and roles
   * @throws ServiceException if the user does not exist or a service error occurs
   */
  UserProfile getCurrentUserProfile(long userId) throws ServiceException;

  /**
   * Updates profile fields for the authenticated user.
   *
   * @param userId authenticated user ID from the active session
   * @param displayName new display name
   * @return updated profile snapshot
   * @throws ServiceException if validation or persistence fails
   */
  UserProfile updateCurrentUserProfile(long userId, String displayName)
      throws ServiceException;

  /**
   * Updates editable profile fields for the authenticated user.
   *
   * @param userId authenticated user ID from the active session
   * @param displayName optional new display name, or {@code null} to keep current
   * @param email optional new email address, or {@code null} to keep current
   * @param phone optional new phone number, or {@code null} to keep current
   * @param avatarMediaId optional new avatar media ID, or {@code null} to keep current
   * @return updated profile snapshot
   * @throws ServiceException if validation, uniqueness checks, or persistence fail
   */
  UserProfile updateCurrentUserProfile(
      long userId,
      String displayName,
      String email,
      String phone,
      Long avatarMediaId)
      throws ServiceException;

  /**
   * Changes the authenticated user's login username.
   *
   * @param userId authenticated user ID from the active session
   * @param newUsername replacement unique username
   * @return updated profile snapshot
   * @throws ServiceException if validation, uniqueness, or persistence fails
   */
  UserProfile changeUsername(long userId, String newUsername) throws ServiceException;

  /**
   * Changes the authenticated user's password.
   *
   * @param userId authenticated user ID from the active session
   * @param currentPassword current raw password
   * @param newPassword replacement raw password
   * @return {@code true} if changed, {@code false} if a concurrent update won
   * @throws ServiceException if credentials are invalid or persistence fails
   */
  boolean changePassword(long userId, String currentPassword, String newPassword)
      throws ServiceException;

  /**
   * Updates the authenticated user's avatar to an already-uploaded READY media object.
   *
   * @param userId authenticated user ID from the active session
   * @param avatarMediaId verified media ID owned by the authenticated user
   * @return updated profile snapshot
   * @throws ServiceException if ownership, media state, or persistence checks fail
   */
  UserProfile updateCurrentUserAvatar(long userId, long avatarMediaId)
      throws ServiceException;

  /**
   * Starts image storage for the authenticated seller.
   *
   * @param userId authenticated session user ID
   * @param expectedSizeBytes declared image size
   * @return upload identifiers and initial offset
   * @throws ServiceException if authorization or storage initialization fails
   */
  MediaUploadSession startMediaUpload(long userId, long expectedSizeBytes)
      throws ServiceException;

  /**
   * Appends a raw upload chunk for the authenticated seller.
   *
   * @param userId authenticated session user ID
   * @param uploadId opaque server-generated upload ID
   * @param byteOffset required byte offset
   * @param bytes raw uploaded bytes
   * @return committed upload progress
   * @throws ServiceException if ownership, offset, or storage validation fails
   */
  MediaChunkProgress appendMediaChunk(
      long userId, String uploadId, long byteOffset, byte[] bytes) throws ServiceException;

  /**
   * Completes and verifies an uploaded image.
   *
   * @param userId authenticated session user ID
   * @param uploadId opaque server-generated upload ID
   * @return verified media metadata
   * @throws ServiceException if ownership, image validation, or storage fails
   */
  CompletedMedia completeMediaUpload(long userId, String uploadId) throws ServiceException;

  /**
   * Retrieves authorized READY media metadata for an item.
   *
   * @param itemId item identifier
   * @param requestingUserId authenticated session ID, or null for a public request
   * @param requestingRole authenticated role, or null for a public request
   * @return gallery entries ordered by position
   * @throws ServiceException if the item is invalid, missing, or storage metadata fails
   */
  List<GalleryMedia> getItemMediaGallery(
      long itemId, Long requestingUserId, String requestingRole) throws ServiceException;

  /**
   * Retrieves one authorized fixed-size chunk from managed media storage.
   *
   * @param mediaId media identifier
   * @param offset byte offset
   * @param requestingUserId authenticated session ID, or null for a public request
   * @param requestingRole authenticated role, or null for a public request
   * @return media chunk
   * @throws ServiceException if access or storage validation fails
   */
  MediaDownloadChunk downloadMediaChunk(
      long mediaId, long offset, Long requestingUserId, String requestingRole)
      throws ServiceException;

  // SUPPORTING CLASSES

  /** Upload initialization DTO returned by the service gateway. */
  record MediaUploadSession(
      long mediaId, String uploadId, long expectedSizeBytes, long nextOffset) {
  }

  /** Committed chunk progress DTO returned by the service gateway. */
  record MediaChunkProgress(String uploadId, long nextOffset) {
  }

  /** Verified media metadata DTO returned by the service gateway. */
  record CompletedMedia(
      long mediaId, String uploadId, long sizeBytes, String contentType, String sha256) {
  }

  /** Authorized gallery metadata returned without internal storage identifiers. */
  record GalleryMedia(
      long mediaId,
      int position,
      boolean isCover,
      String contentType,
      long sizeBytes,
      String sha256) {
  }

  /** One sequential media download chunk. */
  record MediaDownloadChunk(long mediaId, long offset, long nextOffset, byte[] data) {
  }

  // [SỬA] Khôi phục 2 phương thức đăng ký/hủy listener bị mất khỏi interface
  /**
   * Đăng ký listener lắng nghe sự kiện realtime của một phiên đấu giá.
   *
   * @param auctionId mã phiên đấu giá cần theo dõi
   * @param listener đối tượng nhận thông báo sự kiện
   */
  void addEventListener(long auctionId, AuctionEventListener listener);

  /**
   * Gỡ bỏ listener khỏi danh sách theo dõi của một phiên đấu giá.
   *
   * @param auctionId mã phiên đấu giá cần hủy theo dõi
   * @param listener đối tượng cần gỡ bỏ khỏi danh sách nhận thông báo
   */
  void removeEventListener(long auctionId, AuctionEventListener listener);

  /**
   * Giao diện lắng nghe các sự kiện đấu giá realtime phát ra từ tầng dịch vụ.
   */
  interface AuctionEventListener {

    /**
     * Xử lý sự kiện khi có lượt đặt giá mới được chấp nhận.
     *
     * @param event dữ liệu sự kiện cập nhật giá
     */
    void onBidUpdate(BidUpdateEvent event);

    /**
     * Xử lý sự kiện khi phiên đấu giá bắt đầu diễn ra.
     *
     * @param event dữ liệu sự kiện bắt đầu phiên
     */
    void onAuctionStarted(AuctionStartedEvent event);

    /**
     * Xử lý sự kiện khi phiên đấu giá kết thúc.
     *
     * @param event dữ liệu sự kiện đóng phiên
     */
    void onAuctionClosed(AuctionClosedEvent event);
  }

  /**
   * Ngoại lệ biểu diễn lỗi nghiệp vụ hoặc lỗi hệ thống trả về từ tầng dịch vụ.
   */
  final class ServiceException extends Exception {
    private final String errorCode;

    public ServiceException(String errorCode, String message) {
      super(message);
      this.errorCode = errorCode;
    }

    public String getErrorCode() {
      return errorCode;
    }
  }

  /** Kết quả xử lý yêu cầu đăng ký tài khoản từ tầng dịch vụ. */
  final class RegisterResult {
    private final boolean registered;
    private final Long userId;
    private final String reasonCode;
    private final String message;

    private RegisterResult(
        boolean registered,
        Long userId,
        String reasonCode,
        String message) {
      this.registered = registered;
      this.userId = userId;
      this.reasonCode = reasonCode;
      this.message = message;
    }

    /**
     * Tạo kết quả đăng ký thành công.
     *
     * @param userId mã định danh của người dùng vừa được tạo
     * @return đối tượng {@code RegisterResult} ở trạng thái thành công
     */
    public static RegisterResult success(long userId) {
      return new RegisterResult(
          true,
          userId,
          null,
          "Registered");
    }

    /**
     * Tạo kết quả đăng ký thất bại kèm mã lý do và thông báo chi tiết.
     *
     * @param reasonCode mã lý do từ chối đăng ký
     * @param message mô tả chi tiết lỗi đăng ký
     * @return đối tượng {@code RegisterResult} ở trạng thái thất bại
     */
    public static RegisterResult failure(String reasonCode, String message) {
      return new RegisterResult(
          false,
          null,
          reasonCode,
          message);
    }

    // Getters
    public boolean isRegistered() {
      return registered;
    }

    public Long getUserId() {
      return userId;
    }

    public String getReasonCode() {
      return reasonCode;
    }

    public String getMessage() {
      return message;
    }

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("registered", registered);
      obj.addProperty("userId", userId);
      obj.addProperty("reasonCode", reasonCode);
      obj.addProperty("message", message);
      return obj;
    }
  }

  /**
   * DTO chứa kết quả xác thực đăng nhập của người dùng.
   */
  final class AuthResult {
    private final boolean authenticated;
    private final Long userId;
    private final String role;
    private final String displayName;
    private final String reasonCode;
    private final String message;

    private AuthResult(
        boolean authenticated,
        Long userId,
        String role,
        String displayName,
        String reasonCode,
        String message) {
      this.authenticated = authenticated;
      this.userId = userId;
      this.role = role;
      this.displayName = displayName;
      this.reasonCode = reasonCode;
      this.message = message;
    }

    public static AuthResult success(long userId, String role, String displayName) {
      return new AuthResult(
          true,
          userId,
          role,
          displayName,
          null,
          "Authenticated");
    }

    public static AuthResult failure(String reasonCode, String message) {
      return new AuthResult(
          false,
          null,
          null,
          null,
          reasonCode,
          message);
    }

    // Getters
    public boolean isAuthenticated() {
      return authenticated;
    }

    public Long getUserId() {
      return userId;
    }

    public String getRole() {
      return role;
    }

    public String getDisplayName() {
      return displayName;
    }

    public String getReasonCode() {
      return reasonCode;
    }

    public String getMessage() {
      return message;
    }

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("authenticated", authenticated);
      obj.addProperty("userId", userId);
      obj.addProperty("role", role);
      obj.addProperty("displayName", displayName);
      obj.addProperty("reasonCode", reasonCode);
      obj.addProperty("message", message);
      return obj;
    }
  }

  /**
   * Snapshot of a persisted item returned over the network protocol.
   *
   * @param itemId persisted item ID
   * @param ownerId owner user ID
   * @param name item display name
   * @param description optional item description
   * @param category item category name
   * @param location optional item location
   * @param imagePath optional image path
   * @param ownerName contact name of the item owner
   * @param ownerEmail contact email of the item owner
   * @param ownerPhone contact phone number of the item owner
   * @param createdAtUtc ISO-8601 UTC creation timestamp
   * @param active whether the item is active
   */
  record ItemSnapshot(
      long itemId,
      long ownerId,
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone,
      String createdAtUtc,
      boolean active) {

    /**
     * Backward-compatible constructor omitting owner contact fields.
     *
     * @param itemId persisted item ID
     * @param ownerId owner user ID
     * @param name item display name
     * @param description optional item description
     * @param category item category name
     * @param location optional item location
     * @param imagePath optional image path
     * @param createdAtUtc ISO-8601 UTC creation timestamp
     * @param active whether the item is active
     */
    public ItemSnapshot(
        long itemId,
        long ownerId,
        String name,
        String description,
        String category,
        String location,
        String imagePath,
        String createdAtUtc,
        boolean active) {
      this(
          itemId,
          ownerId,
          name,
          description,
          category,
          location,
          imagePath,
          null,
          null,
          null,
          createdAtUtc,
          active);
    }

    /** Converts this item snapshot into a JSON payload for {@code ITEM_CREATED}. */
    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("itemId", itemId);
      obj.addProperty("ownerId", ownerId);
      obj.addProperty("name", name);
      if (description != null) {
        obj.addProperty("description", description);
      }
      obj.addProperty("category", category);
      if (location != null) {
        obj.addProperty("location", location);
      }
      if (imagePath != null) {
        obj.addProperty("imagePath", imagePath);
      }
      if (ownerName != null) {
        obj.addProperty("ownerName", ownerName);
      }
      if (ownerEmail != null) {
        obj.addProperty("ownerEmail", ownerEmail);
      }
      if (ownerPhone != null) {
        obj.addProperty("ownerPhone", ownerPhone);
      }
      obj.addProperty("createdAtUtc", createdAtUtc);
      obj.addProperty("active", active);
      return obj;
    }
  }

  /** Result of a completed atomic listing submission. */
  record ListingSnapshot(
      String submissionId, ItemSnapshot item, AuctionSnapshot auction) {
    public JsonObject toJson() {
      JsonObject result = new JsonObject();
      result.addProperty("submissionId", submissionId);
      result.addProperty("itemId", item.itemId());
      result.addProperty("auctionId", auction.auctionId());
      result.add("item", item.toJson());
      result.add("auction", auction.toJson());
      return result;
    }
  }

  /**
   * DTO chứa ảnh chụp trạng thái hiện tại của một phiên đấu giá.
   */
  record AuctionSnapshot(
      long auctionId,
      long itemId,
      long sellerId,
      long startingPrice,
      long currentPrice,
      String status,
      String startTimeUtc,
      String endTimeUtc,
      int bidCount,
      Long highestBidderId,
      Long sessionId,
      Long minimumNextBid) {

    /**
     * Backward-compatible constructor without session ID or minimum next bid.
     */
    public AuctionSnapshot(
        long auctionId,
        long itemId,
        long sellerId,
        long startingPrice,
        long currentPrice,
        String status,
        String startTimeUtc,
        String endTimeUtc,
        int bidCount,
        Long highestBidderId) {
      this(
          auctionId,
          itemId,
          sellerId,
          startingPrice,
          currentPrice,
          status,
          startTimeUtc,
          endTimeUtc,
          bidCount,
          highestBidderId,
          null,
          null);
    }

    /**
     * Backward-compatible constructor without minimum next bid.
     */
    public AuctionSnapshot(
        long auctionId,
        long itemId,
        long sellerId,
        long startingPrice,
        long currentPrice,
        String status,
        String startTimeUtc,
        String endTimeUtc,
        int bidCount,
        Long highestBidderId,
        Long sessionId) {
      this(
          auctionId,
          itemId,
          sellerId,
          startingPrice,
          currentPrice,
          status,
          startTimeUtc,
          endTimeUtc,
          bidCount,
          highestBidderId,
          sessionId,
          null);
    }

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("itemId", itemId);
      obj.addProperty("sellerId", sellerId);
      obj.addProperty("startingPrice", startingPrice);
      obj.addProperty("currentPrice", currentPrice);
      obj.addProperty("status", status);
      obj.addProperty("startTimeUtc", startTimeUtc);
      obj.addProperty("endTimeUtc", endTimeUtc);
      obj.addProperty("bidCount", bidCount);
      obj.addProperty("highestBidderId", highestBidderId);
      if (sessionId != null) {
        obj.addProperty("sessionId", sessionId);
      }
      obj.addProperty("minimumNextBid", minimumNextBid);
      return obj;
    }
  }

  /**
   * Snapshot of an auction session returned in {@code AUCTION_SESSION_LIST}.
   *
   * @param sessionId persisted session ID
   * @param name session display name
   * @param description optional session description
   * @param location optional session-level location
   * @param viewingTime optional session-level viewing-time information
   * @param category session category name
   * @param startTimeUtc scheduled start time in ISO-8601 UTC format
   * @param endTimeUtc scheduled end time in ISO-8601 UTC format
   * @param submissionDeadlineUtc lot submission deadline in ISO-8601 UTC format
   * @param maxLots maximum number of lots allowed in the session
   * @param currentLots current number of lots submitted to the session
   * @param status session status (e.g. {@code OPEN}, {@code CLOSED})
   */
  record AuctionSessionSnapshot(
      long sessionId,
      String name,
      String description,
      String location,
      String viewingTime,
      String category,
      String startTimeUtc,
      String endTimeUtc,
      String submissionDeadlineUtc,
      int maxLots,
      int currentLots,
      String status) {

    /**
     * Creates a session snapshot without location or viewing-time data.
     *
     * @param sessionId persisted session ID
     * @param name session display name
     * @param description optional session description
     * @param category session category name
     * @param startTimeUtc scheduled start time in ISO-8601 UTC format
     * @param endTimeUtc scheduled end time in ISO-8601 UTC format
     * @param submissionDeadlineUtc lot submission deadline in ISO-8601 UTC format
     * @param maxLots maximum number of lots allowed in the session
     * @param currentLots current number of lots submitted to the session
     * @param status session status (e.g. {@code OPEN}, {@code CLOSED})
     */
    AuctionSessionSnapshot(
        long sessionId,
        String name,
        String description,
        String category,
        String startTimeUtc,
        String endTimeUtc,
        String submissionDeadlineUtc,
        int maxLots,
        int currentLots,
        String status) {
      this(
          sessionId,
          name,
          description,
          null,
          null,
          category,
          startTimeUtc,
          endTimeUtc,
          submissionDeadlineUtc,
          maxLots,
          currentLots,
          status);
    }

    /**
     * Converts this auction session snapshot into a JSON object.
     *
     * @return JSON representation of the auction session
     */
    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("sessionId", sessionId);
      obj.addProperty("name", name);
      if (description != null) {
        obj.addProperty("description", description);
      }
      if (location != null) {
        obj.addProperty("location", location);
      }
      if (viewingTime != null) {
        obj.addProperty("viewingTime", viewingTime);
      }
      obj.addProperty("category", category);
      obj.addProperty("startTimeUtc", startTimeUtc);
      obj.addProperty("endTimeUtc", endTimeUtc);
      obj.addProperty("submissionDeadlineUtc", submissionDeadlineUtc);
      obj.addProperty("maxLots", maxLots);
      obj.addProperty("currentLots", currentLots);
      obj.addProperty("status", status);
      return obj;
    }
  }

  /** One seller-owned item and its complete, seller-validated auction history. */
  record MySellingItem(
      long itemId,
      String name,
      String description,
      String category,
      String location,
      boolean isActive,
      String createdAtUtc,
      List<MySellingAuction> auctions) {

    public MySellingItem {
      auctions = List.copyOf(auctions);
    }

    public JsonObject toJson() {
      JsonObject item = new JsonObject();
      item.addProperty("itemId", itemId);
      item.addProperty("name", name);
      item.addProperty("description", description);
      item.addProperty("category", category);
      item.addProperty("location", location);
      item.addProperty("isActive", isActive);
      item.addProperty("createdAtUtc", createdAtUtc);
      JsonArray auctionArray = new JsonArray();
      auctions.forEach(auction -> auctionArray.add(auction.toJson()));
      item.add("auctions", auctionArray);
      return item;
    }
  }

  /** Auction fields displayed in the seller inventory. */
  record MySellingAuction(
      long auctionId,
      String status,
      long startingPriceVnd,
      String startTimeUtc,
      String endTimeUtc,
      Long sessionId) {

    public JsonObject toJson() {
      JsonObject auction = new JsonObject();
      auction.addProperty("auctionId", auctionId);
      auction.addProperty("status", status);
      auction.addProperty("startingPriceVnd", startingPriceVnd);
      auction.addProperty("startTimeUtc", startTimeUtc);
      auction.addProperty("endTimeUtc", endTimeUtc);
      auction.addProperty("sessionId", sessionId);
      return auction;
    }
  }

  /**
   * Represents public lot details that can be viewed by guests.
   */
  record PublicLotDetail(
      long auctionId,
      long itemId,
      String itemName,
      String description,
      String category,
      String location,
      Long coverMediaId,
      long startingPrice,
      long currentPrice,
      String status,
      String startTimeUtc,
      String endTimeUtc,
      int bidCount,
      Long sessionId,
      Long minimumNextBid) {

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("itemId", itemId);
      obj.addProperty("itemName", itemName);
      if (description != null) {
        obj.addProperty("description", description);
      }
      obj.addProperty("category", category);
      if (location != null) {
        obj.addProperty("location", location);
      }
      if (coverMediaId != null) {
        obj.addProperty("coverMediaId", coverMediaId);
      }
      obj.addProperty("startingPrice", startingPrice);
      obj.addProperty("currentPrice", currentPrice);
      obj.addProperty("status", status);
      obj.addProperty("startTimeUtc", startTimeUtc);
      obj.addProperty("endTimeUtc", endTimeUtc);
      obj.addProperty("bidCount", bidCount);
      if (sessionId != null) {
        obj.addProperty("sessionId", sessionId);
      }
      obj.addProperty("minimumNextBid", minimumNextBid);
      return obj;
    }
  }

  /**
   * One accepted bid in an auction's history.
   */
  record BidHistoryEntry(
      long bidId,
      Long bidderId,
      long amount,
      String timestampUtc) {

    public JsonObject toJson(boolean includeBidderId) {
      JsonObject obj = new JsonObject();
      obj.addProperty("bidId", bidId);
      // Guest không được xem danh tính người đặt giá.
      if (includeBidderId) {
        obj.addProperty("bidderId", bidderId);
      } else {
        obj.add("bidderId", null);
      }
      obj.addProperty("amount", amount);
      obj.addProperty("timestampUtc", timestampUtc);
      return obj;
    }
  }

  /** Item data and timestamp returned for a favorite relationship. */
  record MyFavoriteItem(
      long itemId,
      String name,
      String description,
      String category,
      String location,
      boolean isActive,
      String createdAtUtc,
      String favoritedAtUtc) {

    public JsonObject toJson() {
      JsonObject item = new JsonObject();
      item.addProperty("itemId", itemId);
      item.addProperty("name", name);
      item.addProperty("description", description);
      item.addProperty("category", category);
      item.addProperty("location", location);
      item.addProperty("isActive", isActive);
      item.addProperty("createdAtUtc", createdAtUtc);
      item.addProperty("favoritedAtUtc", favoritedAtUtc);
      return item;
    }
  }

  /** A finished auction won by the authenticated user, without bidder-history details. */
  record MyWonLot(
      long auctionId,
      long itemId,
      String status,
      long winningAmountVnd,
      String winningBidTimeUtc,
      String startTimeUtc,
      String endTimeUtc,
      Long sessionId,
      String itemName,
      String description,
      String category,
      String location,
      boolean isActive) {

    public JsonObject toJson() {
      JsonObject lot = new JsonObject();
      lot.addProperty("auctionId", auctionId);
      lot.addProperty("itemId", itemId);
      lot.addProperty("status", status);
      lot.addProperty("winningAmountVnd", winningAmountVnd);
      lot.addProperty("winningBidTimeUtc", winningBidTimeUtc);
      lot.addProperty("startTimeUtc", startTimeUtc);
      lot.addProperty("endTimeUtc", endTimeUtc);
      lot.addProperty("sessionId", sessionId);
      lot.addProperty("itemName", itemName);
      lot.addProperty("description", description);
      lot.addProperty("category", category);
      lot.addProperty("location", location);
      lot.addProperty("isActive", isActive);
      return lot;
    }
  }

  /** Dữ liệu tóm tắt của một phiên đấu giá dùng cho gói tin {@code AUCTION_LIST}. */
  final class AuctionListItem {
    private final long auctionId;
    private final long itemId;
    private final String itemName;
    private final String category;
    private final String location;
    private final String imagePath;
    private final long sellerId;
    private final long startingPrice;
    private final long currentPrice;
    private final String status;
    private final String startTimeUtc;
    private final String endTimeUtc;
    private final int bidCount;
    private final Long highestBidderId;
    private final Long sessionId;
    private final Long coverMediaId;

    /**
     * Creates an auction list item without a session ID and a cover media ID.
     * Kept for backward compatibility with existing tests and callers.
     */
    public AuctionListItem(
        long auctionId,
        long itemId,
        String itemName,
        String category,
        String location,
        String imagePath,
        long sellerId,
        long startingPrice,
        long currentPrice,
        String status,
        String startTimeUtc,
        String endTimeUtc,
        int bidCount,
        Long highestBidderId) {
      this(
          auctionId,
          itemId,
          itemName,
          category,
          location,
          imagePath,
          sellerId,
          startingPrice,
          currentPrice,
          status,
          startTimeUtc,
          endTimeUtc,
          bidCount,
          highestBidderId,
          null,
          null);
    }

    /**
     * Creates an auction list item without a cover media ID.
     * Kept for backward compatibility with existing tests and callers.
     */
    public AuctionListItem(
        long auctionId,
        long itemId,
        String itemName,
        String category,
        String location,
        String imagePath,
        long sellerId,
        long startingPrice,
        long currentPrice,
        String status,
        String startTimeUtc,
        String endTimeUtc,
        int bidCount,
        Long highestBidderId,
        Long sessionId) {
      this(
          auctionId,
          itemId,
          itemName,
          category,
          location,
          imagePath,
          sellerId,
          startingPrice,
          currentPrice,
          status,
          startTimeUtc,
          endTimeUtc,
          bidCount,
          highestBidderId,
          sessionId,
          null);
    }

    /**
     * Creates an auction list item with its associated with session ID and cover media ID.
     */
    public AuctionListItem(
        long auctionId,
        long itemId,
        String itemName,
        String category,
        String location,
        String imagePath,
        long sellerId,
        long startingPrice,
        long currentPrice,
        String status,
        String startTimeUtc,
        String endTimeUtc,
        int bidCount,
        Long highestBidderId,
        Long sessionId,
        Long coverMediaId) {
      this.auctionId = auctionId;
      this.itemId = itemId;
      this.itemName = itemName;
      this.category = category;
      this.location = location;
      this.imagePath = imagePath;
      this.sellerId = sellerId;
      this.startingPrice = startingPrice;
      this.currentPrice = currentPrice;
      this.status = status;
      this.startTimeUtc = startTimeUtc;
      this.endTimeUtc = endTimeUtc;
      this.bidCount = bidCount;
      this.highestBidderId = highestBidderId;
      this.sessionId = sessionId;
      this.coverMediaId = coverMediaId;
    }

    // Getters
    public long getAuctionId() {
      return auctionId;
    }

    public long getItemId() {
      return itemId;
    }

    public String getItemName() {
      return itemName;
    }

    public String getCategory() {
      return category;
    }

    public String getLocation() {
      return location;
    }

    public String getImagePath() {
      return imagePath;
    }

    public long getSellerId() {
      return sellerId;
    }

    public long getStartingPrice() {
      return startingPrice;
    }

    public long getCurrentPrice() {
      return currentPrice;
    }

    public String getStatus() {
      return status;
    }

    public String getStartTimeUtc() {
      return startTimeUtc;
    }

    public String getEndTimeUtc() {
      return endTimeUtc;
    }

    public int getBidCount() {
      return bidCount;
    }

    public Long getHighestBidderId() {
      return highestBidderId;
    }

    public Long getSessionId() {
      return sessionId;
    }

    public Long getCoverMediaId() {
      return coverMediaId;
    }

    /**
     * Chuyển đổi thông tin tóm tắt phiên đấu giá sang đối tượng JSON để gửi qua mạng.
     *
     * @return đối tượng {@code JsonObject} biểu diễn phiên đấu giá
     */
    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("itemId", itemId);
      obj.addProperty("itemName", itemName);
      obj.addProperty("category", category);
      obj.addProperty("location", location);
      obj.addProperty("imagePath", imagePath);
      obj.addProperty("sellerId", sellerId);
      obj.addProperty("startingPrice", startingPrice);
      obj.addProperty("currentPrice", currentPrice);
      obj.addProperty("status", status);
      obj.addProperty("startTimeUtc", startTimeUtc);
      obj.addProperty("endTimeUtc", endTimeUtc);
      obj.addProperty("bidCount", bidCount);
      obj.addProperty("highestBidderId", highestBidderId);
      obj.addProperty("sessionId", sessionId);
      obj.addProperty("coverMediaId", coverMediaId);
      return obj;
    }
  }

  /**
   * DTO chứa kết quả xử lý một lượt đặt giá (chấp nhận hoặc từ chối).
   *
   * @param amount       Bổ sung trường amount bị mất
   * @param currentPrice Bổ sung trường currentPrice bị mất
   */
  record BidResult(
      boolean accepted,
      long auctionId,
      Long bidId,
      long amount,
      long currentPrice,
      String reasonCode) {

    public static BidResult accepted(
        long auctionId, long bidId, long amount, long currentPrice) {
      return new BidResult(true, auctionId, bidId, amount, currentPrice, null);
    }

    public static BidResult rejected(
        long auctionId, long amount, long currentPrice, String reasonCode) {
      return new BidResult(false, auctionId, null, amount, currentPrice, reasonCode);
    }

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("accepted", accepted);
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("bidId", bidId);
      obj.addProperty("amount", amount);
      obj.addProperty("currentPrice", currentPrice);
      obj.addProperty("reasonCode", reasonCode);
      return obj;
    }
  }

  /**
   * Sự kiện realtime thông báo có lượt đặt giá mới được chấp nhận.
   */
  record BidUpdateEvent(
      long auctionId,
      long bidId,
      long bidderId,
      long amount,
      long currentPrice,
      String timestampUtc) {

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("bidId", bidId);
      obj.addProperty("bidderId", bidderId);
      obj.addProperty("amount", amount);
      obj.addProperty("currentPrice", currentPrice);
      obj.addProperty("timestampUtc", timestampUtc);
      return obj;
    }
  }

  /**
   * Metadata cần thiết để tải và xác minh Avatar.
   *
   * @param mediaId ID của media Avatar
   * @param sizeBytes kích thước file tính bằng byte
   * @param contentType MIME type của file
   * @param sha256 SHA-256 hash của nội dung file
   */
  record AvatarMetadata(
      long mediaId,
      long sizeBytes,
      String contentType,
      String sha256) {

    /**
     * Converts Avatar metadata into JSON.
     */
    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("mediaId", mediaId);
      obj.addProperty("sizeBytes", sizeBytes);
      obj.addProperty("contentType", contentType);
      obj.addProperty("sha256", sha256);
      return obj;
    }
  }

  /**
   * Profile snapshot of the currently authenticated user.
   *
   * @param userId authenticated user ID
   * @param username account login username
   * @param displayName user display name
   * @param email registered email address
   * @param phone registered phone number
   * @param avatarMediaId nullable uploaded avatar media ID
   * @param avatarMetadata nullable metadata of the user's Avatar
   * @param roles list of roles assigned to the user
   */
  record UserProfile(
      long userId,
      String username,
      String displayName,
      String email,
      String phone,
      Long avatarMediaId,
      AvatarMetadata avatarMetadata,
      List<String> roles) {

    /**
     * Retains source compatibility with existing code using the previous
     * constructor that includes avatarMediaId.
     */
    public UserProfile(
        long userId,
        String username,
        String displayName,
        String email,
        String phone,
        Long avatarMediaId,
        List<String> roles) {
      this(
          userId,
          username,
          displayName,
          email,
          phone,
          avatarMediaId,
          null,
          roles);
    }

    /**
     * Retains source compatibility with profile snapshots created
     * before avatar support.
     */
    public UserProfile(
        long userId,
        String username,
        String displayName,
        String email,
        String phone,
        List<String> roles) {
      this(
          userId,
          username,
          displayName,
          email,
          phone,
          null,
          null,
          roles);
    }

    /** Normalizes the roles list to an unmodifiable copy. */
    public UserProfile {
      roles = (roles == null) ? List.of() : List.copyOf(roles);
    }

    /**
     * Converts this profile into a JSON payload for USER_PROFILE.
     */
    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("userId", userId);
      obj.addProperty("username", username);
      obj.addProperty("displayName", displayName);
      obj.addProperty("email", email);
      obj.addProperty("phone", phone);
      obj.addProperty("avatarMediaId", avatarMediaId);
      obj.add(
          "avatarMetadata",
          avatarMetadata == null ? JsonNull.INSTANCE : avatarMetadata.toJson());

      JsonArray rolesArray = new JsonArray();
      for (String role : roles) {
        if (role != null && !role.isBlank()) {
          rolesArray.add(role);
        }
      }
      obj.add("roles", rolesArray);

      return obj;
    }
  }

  /**
   * Sự kiện realtime thông báo phiên đấu giá đã chính thức bắt đầu.
   */
  record AuctionStartedEvent(long auctionId, String startedAtUtc) {

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("startedAtUtc", startedAtUtc);
      return obj;
    }
  }

  /**
   * Sự kiện realtime thông báo phiên đấu giá đã kết thúc.
   */
  record AuctionClosedEvent(
      long auctionId,
      String status,
      Long winnerId,
      Long winningBidId,
      Long finalPrice,
      String closedAtUtc) {

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("status", status);
      obj.addProperty("winnerId", winnerId);
      obj.addProperty("winningBidId", winningBidId);
      obj.addProperty("finalPrice", finalPrice);
      obj.addProperty("closedAtUtc", closedAtUtc);
      return obj;
    }
  }
}