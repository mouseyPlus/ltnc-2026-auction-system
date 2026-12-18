
package com.auction.model;

import java.time.Instant;

/**
 * Request DTO chứa dữ liệu cần thiết để Admin tạo Auction Session.
 *
 * <p>DTO được sử dụng xuyên suốt Backend và Network,
 * giúp tránh truyền danh sách tham số dài và dễ mở rộng API.</p>
 *
 * @param name tên phiên đấu giá
 * @param description mô tả phiên đấu giá
 * @param category danh mục phiên đấu giá
 * @param location địa điểm tổ chức
 * @param viewingTime thời gian xem sản phẩm
 * @param startTimeUtc thời điểm bắt đầu phiên đấu giá (UTC)
 * @param endTimeUtc thời điểm kết thúc phiên đấu giá (UTC)
 * @param submissionDeadlineUtc hạn cuối nhận sản phẩm đăng ký (UTC)
 * @param maxLots số lượng sản phẩm tối đa
 * @param coverMediaId ID ảnh đại diện đã upload, có thể null
 */
public record CreateAuctionSessionRequest(
    String name,
    String description,
    String category,
    String location,
    String viewingTime,
    Instant startTimeUtc,
    Instant endTimeUtc,
    Instant submissionDeadlineUtc,
    int maxLots,
    Long coverMediaId) {

  /**
   * Kiểm tra dữ liệu cơ bản của request.
   *
   * <p>Các kiểm tra nghiệp vụ và quyền sở hữu Media
   * vẫn phải được thực hiện ở Backend.</p>
   */
  public CreateAuctionSessionRequest {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException(
          "Session name must not be empty"
      );
    }
    if (category == null || category.isBlank()) {
      throw new IllegalArgumentException(
          "Session category must not be empty"
      );
    }
    if (startTimeUtc == null) {
      throw new IllegalArgumentException(
          "Start time must not be null"
      );
    }
    if (endTimeUtc == null) {
      throw new IllegalArgumentException(
          "End time must not be null"
      );
    }
    if (submissionDeadlineUtc == null) {
      throw new IllegalArgumentException(
          "Submission deadline must not be null"
      );
    }
    if (!endTimeUtc.isAfter(startTimeUtc)) {
      throw new IllegalArgumentException(
          "End time must be after start time"
      );
    }
    if (!submissionDeadlineUtc.isBefore(startTimeUtc)) {
      throw new IllegalArgumentException(
          "Submission deadline must be before start time"
      );
    }
    if (maxLots < 1 || maxLots > 15) {
      throw new IllegalArgumentException(
          "Maximum lots must be between 1 and 15"
      );
    }
    if (coverMediaId != null && coverMediaId <= 0) {
      throw new IllegalArgumentException("Cover media ID must be positive");
    }
  }
}