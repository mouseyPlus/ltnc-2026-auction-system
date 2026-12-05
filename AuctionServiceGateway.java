package com.auction.network;

import com.google.gson.JsonObject;

/**
 * Cổng giao tiếp giữa tầng mạng (Network) và tầng dịch vụ nghiệp vụ đấu giá (Backend).
 */
public interface AuctionServiceGateway {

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
   * Đăng ký bộ lắng nghe sự kiện đấu giá realtime từ tầng dịch vụ.
   *
   * @param listener đối tượng nhận thông báo sự kiện
   */
  void addEventListener(AuctionEventListener listener);

  /**
   * Hủy đăng ký bộ lắng nghe sự kiện đấu giá realtime.
   *
   * @param listener đối tượng cần gỡ bỏ khỏi danh sách nhận thông báo
   */
  void removeEventListener(AuctionEventListener listener);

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
   * DTO biểu diễn ảnh chụp trạng thái hiện tại của một phiên đấu giá.
   */
  final class AuctionSnapshot {
    // gồm các field DTO như trong [CONTRACT 2.2]
    private final long auctionId;

    private final long itemId;
    private final String itemName;
    private final long sellerId;
    private final long startingPrice;

    private final long currentHighestBid;
    private final Long highestBidderId;
    private final String highestBidderName;

    private final long minimumIncrement;
    private final String status;

    private final String startTimeUtc;
    private final String endTimeUtc;

    public AuctionSnapshot(
        long auctionId,
        long itemId,
        String itemName,
        long sellerId,
        long startingPrice,
        long currentHighestBid,
        Long highestBidderId,
        String highestBidderName,
        long minimumIncrement,
        String status,
        String startTimeUtc,
        String endTimeUtc) {
      this.auctionId = auctionId;
      this.itemId = itemId;
      this.itemName = itemName;
      this.sellerId = sellerId;
      this.startingPrice = startingPrice;
      this.currentHighestBid = currentHighestBid;
      this.highestBidderId = highestBidderId;
      this.highestBidderName = highestBidderName;
      this.minimumIncrement = minimumIncrement;
      this.status = status;
      this.startTimeUtc = startTimeUtc;
      this.endTimeUtc = endTimeUtc;
    }

    public long getAuctionId() {
      return auctionId;
    }

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("itemId", itemId);
      obj.addProperty("itemName", itemName);
      obj.addProperty("sellerId", sellerId);
      obj.addProperty("startingPrice", startingPrice);
      obj.addProperty("currentHighestBid", currentHighestBid);
      obj.addProperty("highestBidderId", highestBidderId);
      obj.addProperty("highestBidderName", highestBidderName);
      obj.addProperty("minimumIncrement", minimumIncrement);
      obj.addProperty("status", status);
      obj.addProperty("startTimeUtc", startTimeUtc);
      obj.addProperty("endTimeUtc", endTimeUtc);
      return obj;
    }
  }

  /**
   * DTO chứa kết quả xử lý một yêu cầu đặt giá từ client.
   */
  final class BidResult {
    private final boolean accepted;
    private final long auctionId;
    private final Long bidId;
    private final long currentHighestBid;
    private final Long highestBidderId;
    private final String highestBidderName;
    private final String reasonCode;
    private final String message;

    public BidResult(
        boolean accepted,
        long auctionId,
        Long bidId,
        long currentHighestBid,
        Long highestBidderId,
        String highestBidderName,
        String reasonCode,
        String message) {
      this.accepted = accepted;
      this.auctionId = auctionId;
      this.bidId = bidId;
      this.currentHighestBid = currentHighestBid;
      this.highestBidderId = highestBidderId;
      this.highestBidderName = highestBidderName;
      this.reasonCode = reasonCode;
      this.message = message;
    }

    public static BidResult accepted(
        long auctionId,
        long bidId,
        long amount,
        long bidderId,
        String bidderName) {
      return new BidResult(
          true,
          auctionId,
          bidId,
          amount,
          bidderId,
          bidderName,
          null,
          "Bid accepted.");
    }

    public static BidResult rejected(
        long auctionId,
        long currentHighestBid,
        Long highestBidderId,
        String highestBidderName,
        String reasonCode,
        String message) {
      return new BidResult(
          false,
          auctionId,
          null,
          currentHighestBid,
          highestBidderId,
          highestBidderName,
          reasonCode,
          message);
    }

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("accepted", accepted);
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("bidId", bidId);
      obj.addProperty("currentHighestBid", currentHighestBid);
      obj.addProperty("highestBidderId", highestBidderId);
      obj.addProperty("highestBidderName", highestBidderName);
      obj.addProperty("reasonCode", reasonCode);
      obj.addProperty("message", message);
      return obj;
    }
  }

  /**
   * Sự kiện realtime thông báo phiên đấu giá vừa có lượt đặt giá mới hợp lệ.
   */
  final class BidUpdateEvent {
    private final long auctionId;
    private final long bidId;
    private final long bidderId;
    private final String bidderName;
    private final long amount;
    private final String timestampUtc;

    public BidUpdateEvent(
        long auctionId,
        long bidId,
        long bidderId,
        String bidderName,
        long amount,
        String timestampUtc) {
      this.auctionId = auctionId;
      this.bidId = bidId;
      this.bidderId = bidderId;
      this.bidderName = bidderName;
      this.amount = amount;
      this.timestampUtc = timestampUtc;
    }

    public long getAuctionId() {
      return auctionId;
    }

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("bidId", bidId);
      obj.addProperty("bidderId", bidderId);
      obj.addProperty("bidderName", bidderName);
      obj.addProperty("amount", amount);
      obj.addProperty("timestampUtc", timestampUtc);
      return obj;
    }
  }

  /**
   * Sự kiện realtime thông báo phiên đấu giá đã chính thức bắt đầu.
   */
  final class AuctionStartedEvent {
    private final long auctionId;
    private final String startedAtUtc;

    public AuctionStartedEvent(
        long auctionId, String startedAtUtc) {
      this.auctionId = auctionId;
      this.startedAtUtc = startedAtUtc;
    }

    public long getAuctionId() {
      return auctionId;
    }

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("startedAtUtc", startedAtUtc);
      return obj;
    }
  }

  /**
   * Sự kiện realtime thông báo phiên đấu giá đã kết thúc kèm kết quả người thắng.
   */
  final class AuctionClosedEvent {
    private final long auctionId;
    private final Long winnerId;
    private final String winnerName;
    private final long finalPrice;
    private final String closedAtUtc;

    public AuctionClosedEvent(
        long auctionId,
        Long winnerId,
        String winnerName,
        long finalPrice,
        String closedAtUtc) {
      this.auctionId = auctionId;
      this.winnerId = winnerId;
      this.winnerName = winnerName;
      this.finalPrice = finalPrice;
      this.closedAtUtc = closedAtUtc;
    }

    public long getAuctionId() {
      return auctionId;
    }

    public JsonObject toJson() {
      JsonObject obj = new JsonObject();
      obj.addProperty("auctionId", auctionId);
      obj.addProperty("winnerId", winnerId);
      obj.addProperty("winnerName", winnerName);
      obj.addProperty("finalPrice", finalPrice);
      obj.addProperty("closedAtUtc", closedAtUtc);
      return obj;
    }
  }
}