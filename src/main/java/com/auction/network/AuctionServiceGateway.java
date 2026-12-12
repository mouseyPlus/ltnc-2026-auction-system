package com.auction.network;
import com.google.gson.JsonObject;

/**
 * Cổng giao tiếp giữa tầng mạng (Network) và tầng dịch vụ nghiệp vụ đấu giá (Backend).
 */
public interface AuctionServiceGateway {

    // TẤT CẢ CÁC HÀM ĐÃ THỐNG NHẤT VỚI BACKEND
    // [6 ham chinh (4 ham goi yeu cau, 2 ham quan ly event) + 3 ham callback]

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
     * Đăng ký bộ lắng nghe sự kiện realtime cho một phiên đấu giá cụ thể.
     *
     * @param auctionId mã phiên đấu giá cần theo dõi
     * @param listener đối tượng nhận thông báo sự kiện
     */
    void addEventListener(long auctionId, AuctionEventListener listener);

    /**
     * Hủy đăng ký bộ lắng nghe sự kiện realtime của một phiên đấu giá cụ thể.
     *
     * @param auctionId mã phiên đấu giá ngừng theo dõi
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
     * DTO biểu diễn ảnh chụp trạng thái hiện tại của một phiên đấu giá theo [CONTRACT 2.2].
     */
    final class AuctionSnapshot {
        private final long auctionId;
        private final long itemId;
        private final long sellerId;
        private final long startingPrice;
        private final long currentPrice;
        private final String status;
        private final String startTimeUtc;
        private final String endTimeUtc;
        private final int bidCount;
        private final Long highestBidderId;

        /**
         * Khởi tạo ảnh chụp trạng thái phiên đấu giá với đầy đủ các trường chuẩn của hợp đồng.
         *
         * @param auctionId mã phiên đấu giá
         * @param itemId mã sản phẩm đấu giá
         * @param sellerId mã người bán
         * @param startingPrice giá khởi điểm
         * @param currentPrice giá hiện tại của phiên
         * @param status trạng thái hiện tại của phiên
         * @param startTimeUtc thời điểm bắt đầu theo chuẩn UTC ISO-8601
         * @param endTimeUtc thời điểm kết thúc theo chuẩn UTC ISO-8601
         * @param bidCount tổng số lượt đặt giá hợp lệ
         * @param highestBidderId mã người đang giữ giá cao nhất (có thể {@code null})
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
            this.auctionId = auctionId;
            this.itemId = itemId;
            this.sellerId = sellerId;
            this.startingPrice = startingPrice;
            this.currentPrice = currentPrice;
            this.status = status;
            this.startTimeUtc = startTimeUtc;
            this.endTimeUtc = endTimeUtc;
            this.bidCount = bidCount;
            this.highestBidderId = highestBidderId;
        }

        public long getAuctionId() {
            return auctionId;
        }

        /**
         * Chuyển đổi ảnh chụp phiên đấu giá sang đối tượng JSON theo định dạng giao thức.
         *
         * @return đối tượng {@link JsonObject} biểu diễn trạng thái phiên đấu giá
         */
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

    /**
     * DTO chứa kết quả xử lý một yêu cầu đặt giá từ client theo [CONTRACT 2.2] và [3.5].
     */
    final class BidResult {
        private final boolean accepted;
        private final long auctionId;
        private final Long bidId;
        private final long amount;
        private final long currentPrice;
        private final String reasonCode;

        /**
         * Khởi tạo kết quả đặt giá.
         *
         * @param accepted {@code true} nếu lượt đặt giá được chấp nhận, ngược lại {@code false}
         * @param auctionId mã phiên đấu giá
         * @param bidId mã lượt đặt giá vừa lưu (có thể {@code null} nếu bị từ chối)
         * @param amount số tiền người dùng đã gửi đặt giá
         * @param currentPrice giá hiện tại của phiên sau khi xử lý
         * @param reasonCode mã lý do từ chối (có thể {@code null} nếu thành công)
         */
        public BidResult(
                boolean accepted,
                long auctionId,
                Long bidId,
                long amount,
                long currentPrice,
                String reasonCode) {
            this.accepted = accepted;
            this.auctionId = auctionId;
            this.bidId = bidId;
            this.amount = amount;
            this.currentPrice = currentPrice;
            this.reasonCode = reasonCode;
        }

        /**
         * Tạo kết quả đặt giá hợp lệ đã được lưu thành công.
         *
         * @param auctionId mã phiên đấu giá
         * @param bidId mã lượt đặt giá vừa tạo
         * @param amount số tiền đặt giá hợp lệ
         * @param currentPrice giá hiện tại mới của phiên
         * @return đối tượng {@link BidResult} ở trạng thái được chấp nhận
         */
        public static BidResult accepted(
                long auctionId,
                long bidId,
                long amount,
                long currentPrice) {
            return new BidResult(
                    true,
                    auctionId,
                    bidId,
                    amount,
                    currentPrice,
                    null);
        }

        /**
         * Tạo kết quả đặt giá bị từ chối kèm mã lý do nghiệp vụ.
         *
         * @param auctionId mã phiên đấu giá
         * @param amount số tiền người dùng đã gửi
         * @param currentPrice giá hiện tại của phiên
         * @param reasonCode mã lý do từ chối đặt giá
         * @return đối tượng {@link BidResult} ở trạng thái bị từ chối
         */
        public static BidResult rejected(
                long auctionId,
                long amount,
                long currentPrice,
                String reasonCode) {
            return new BidResult(
                    false,
                    auctionId,
                    null,
                    amount,
                    currentPrice,
                    reasonCode);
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
     * Sự kiện realtime thông báo phiên đấu giá vừa có lượt đặt giá mới hợp lệ theo [CONTRACT 3.5].
     */
    final class BidUpdateEvent {
        private final long auctionId;
        private final long bidId;
        private final long bidderId;
        private final long amount;
        private final long currentPrice;
        private final String timestampUtc;

        /**
         * Khởi tạo sự kiện cập nhật giá mới trong phòng đấu giá.
         *
         * @param auctionId mã phiên đấu giá
         * @param bidId mã lượt đặt giá mới được chấp nhận
         * @param bidderId mã người đặt giá
         * @param amount số tiền của lượt đặt giá
         * @param currentPrice giá hiện tại mới của phiên
         * @param timestampUtc thời điểm ghi nhận lượt đặt giá theo chuẩn UTC ISO-8601
         */
        public BidUpdateEvent(
                long auctionId,
                long bidId,
                long bidderId,
                long amount,
                long currentPrice,
                String timestampUtc) {
            this.auctionId = auctionId;
            this.bidId = bidId;
            this.bidderId = bidderId;
            this.amount = amount;
            this.currentPrice = currentPrice;
            this.timestampUtc = timestampUtc;
        }

        public long getAuctionId() {
            return auctionId;
        }

        /**
         * Chuyển đổi sự kiện cập nhật giá sang đối tượng JSON theo định dạng giao thức.
         *
         * @return đối tượng {@link JsonObject} biểu diễn sự kiện cập nhật giá
         */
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
    final class AuctionStartedEvent {
        private final long auctionId;
        private final String startedAtUtc;

        /**
         * Khởi tạo sự kiện bắt đầu phiên đấu giá.
         *
         * @param auctionId mã phiên đấu giá
         * @param startedAtUtc thời điểm phiên bắt đầu theo chuẩn UTC ISO-8601
         */
        public AuctionStartedEvent(
                long auctionId, String startedAtUtc) {
            this.auctionId = auctionId;
            this.startedAtUtc = startedAtUtc;
        }

        public long getAuctionId() {
            return auctionId;
        }

        /**
         * Chuyển đổi sự kiện bắt đầu phiên sang đối tượng JSON theo định dạng giao thức.
         *
         * @return đối tượng {@link JsonObject} biểu diễn sự kiện bắt đầu phiên
         */
        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("auctionId", auctionId);
            obj.addProperty("startedAtUtc", startedAtUtc);
            return obj;
        }
    }

    /**
     * Sự kiện realtime thông báo phiên đấu giá đã kết thúc kèm kết quả người thắng
     * theo [CONTRACT 2.2].
     */
    final class AuctionClosedEvent {
        private final long auctionId;
        private final String status;
        private final Long winnerId;
        private final Long winningBidId;
        private final Long winningAmount;
        private final String closedAtUtc;

        /**
         * Khởi tạo sự kiện đóng phiên đấu giá.
         *
         * @param auctionId mã phiên đấu giá
         * @param status trạng thái kết thúc của phiên
         * @param winnerId mã người thắng cuộc (có thể {@code null} nếu không có lượt đặt giá)
         * @param winningBidId mã lượt đặt giá thắng cuộc (có thể {@code null})
         * @param winningAmount giá chốt thắng cuộc (có thể {@code null} nếu không có người thắng)
         * @param closedAtUtc thời điểm phiên kết thúc theo chuẩn UTC ISO-8601
         */
        public AuctionClosedEvent(
                long auctionId,
                String status,
                Long winnerId,
                Long winningBidId,
                Long winningAmount,
                String closedAtUtc) {
            this.auctionId = auctionId;
            this.status = status;
            this.winnerId = winnerId;
            this.winningBidId = winningBidId;
            this.winningAmount = winningAmount;
            this.closedAtUtc = closedAtUtc;
        }

        public long getAuctionId() {
            return auctionId;
        }

        /**
         * Chuyển đổi sự kiện đóng phiên sang đối tượng JSON theo định dạng giao thức.
         *
         * @return đối tượng {@link JsonObject} biểu diễn sự kiện đóng phiên
         */
        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("auctionId", auctionId);
            obj.addProperty("status", status);
            obj.addProperty("winnerId", winnerId);
            obj.addProperty("winningBidId", winningBidId);
            obj.addProperty("winningAmount", winningAmount);
            obj.addProperty("closedAtUtc", closedAtUtc);
            return obj;
        }
    }
}

