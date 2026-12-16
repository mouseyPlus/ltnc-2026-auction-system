package com.auction.network;

import com.google.gson.JsonObject;
import java.util.List;

/**
 * Cổng giao tiếp giữa tầng mạng (Network) và tầng dịch vụ nghiệp vụ đấu giá (Backend).
 */
public interface AuctionServiceGateway {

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
   * Tạo một phiên đấu giá mới cho sản phẩm của người bán.
   *
   * @param sellerId mã người bán lấy từ phiên đã xác thực
   * @param itemId mã sản phẩm đem đấu giá
   * @param startingPrice giá khởi điểm của phiên
   * @param startTimeUtc thời điểm bắt đầu theo chuẩn UTC ISO-8601
   * @param endTimeUtc thời điểm kết thúc theo chuẩn UTC ISO-8601
   * @return ảnh chụp trạng thái của phiên đấu giá vừa tạo
   * @throws ServiceException nếu dữ liệu không hợp lệ, không có quyền hoặc lỗi nghiệp vụ
   */
  AuctionSnapshot createAuction(
      long sellerId,
      long itemId,
      long startingPrice,
      String startTimeUtc,
      String endTimeUtc)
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
   * Thực hiện đặt giá cho một phiên đấu giá đang diễn ra.
   *
   * @param auctionId mã phiên đấu giá
   * @param bidderId mã người đặt giá lấy từ phiên đã xác thực
   * @param amount số tiền đặt giá
   * @return kết quả chấp nhận hoặc từ chối lượt đặt giá
   * @throws ServiceException nếu xảy ra lỗi hệ thống trong quá trình xử lý đặt giá
   */
  BidResult placeBid(long auctionId, long bidderId, long amount) throws ServiceException;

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
      String createdAtUtc,
      boolean active) {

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
      obj.addProperty("createdAtUtc", createdAtUtc);
      obj.addProperty("active", active);
      return obj;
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
      Long highestBidderId) {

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
      return obj;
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