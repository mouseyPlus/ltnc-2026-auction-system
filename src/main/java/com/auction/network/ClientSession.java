package com.auction.network;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Lưu trạng thái xác thực và danh sách phòng đấu giá đã tham gia của một client. */
public class ClientSession {
  private final String sessionId;
  private volatile boolean authenticated = false;
  private volatile Long userId;
  private volatile String role;
  private volatile String displayName;
  private final Set<Long> subscribedAuctionIds = ConcurrentHashMap.newKeySet();
  private final Set<Long> subscribedAuctionSessionIds
      = ConcurrentHashMap.newKeySet();

  /**
   * Khởi tạo một phiên kết nối client chưa xác thực.
   *
   * @param sessionId mã định danh duy nhất của phiên kết nối
   */
  public ClientSession(String sessionId) {
    this.sessionId = Objects.requireNonNull(sessionId, "sessionId must be non-null.");
  }

  /**
   * Đánh dấu phiên kết nối đã xác thực kèm thông tin người dùng.
   *
   * @param userId mã định danh của người dùng đã xác thực
   * @param role vai trò của người dùng
   * @param displayName tên hiển thị của người dùng
   */
  public synchronized void authenticate(long userId, String role, String displayName) {
    this.userId = userId;
    this.role = role;
    this.displayName = displayName;
    this.authenticated = true;
  }

  /**
   * Cập nhật tên hiển thị hiện tại trong phiên kết nối sau khi hồ sơ thay đổi.
   *
   * @param displayName tên hiển thị mới
   */
  public synchronized void updateDisplayName(String displayName) {
    if (displayName != null && !displayName.isBlank()) {
      this.displayName = displayName;
    }
  }

  // Getters
  public String getSessionId() {
    return sessionId;
  }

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

  /**
   * Đăng ký nhận cập nhật cho một phiên đấu giá.
   *
   * @param auctionId mã phiên đấu giá cần theo dõi
   * @return {@code true} nếu đăng ký mới thành công, {@code false} nếu đã theo dõi từ trước
   */
  public boolean addSubscription(long auctionId) {
    return subscribedAuctionIds.add(auctionId);
  }

  /**
   * Hủy đăng ký nhận cập nhật của một phiên đấu giá.
   *
   * @param auctionId mã phiên đấu giá cần rời
   * @return {@code true} nếu trước đó client đang theo dõi phiên này
   */
  public boolean removeSubscription(long auctionId) {
    return subscribedAuctionIds.remove(auctionId);
  }

  public Set<Long> getSubscribedAuctionIds() {
    return Collections.unmodifiableSet(subscribedAuctionIds);
  }

  /** Xóa toàn bộ đăng ký theo dõi phiên đấu giá của phiên kết nối này. */
  public void clearSubscriptions() {
    subscribedAuctionIds.clear();
  }

  /**
   * Đăng ký theo dõi danh sách item của một Auction Session.
   *
   * @param sessionId mã Auction Session
   * @return true nếu đăng ký mới thành công
   */
  public boolean addSessionSubscription(long sessionId) {
    return subscribedAuctionSessionIds.add(sessionId);
  }

  /**
   * Hủy theo dõi danh sách item của một Auction Session.
   *
   * @param sessionId mã Auction Session
   * @return true nếu trước đó client đang theo dõi
   */
  public boolean removeSessionSubscription(long sessionId) {
    return subscribedAuctionSessionIds.remove(sessionId);
  }

  /**
   * Lấy danh sách Auction Session mà client đang theo dõi.
   *
   * @return danh sách ID không thể chỉnh sửa trực tiếp
   */
  public Set<Long> getSubscribedAuctionSessionIds() {
    return Collections.unmodifiableSet(subscribedAuctionSessionIds);
  }

  /** Xóa toàn bộ đăng ký theo dõi Auction Session. */
  public void clearSessionSubscriptions() {
    subscribedAuctionSessionIds.clear();
  }
}