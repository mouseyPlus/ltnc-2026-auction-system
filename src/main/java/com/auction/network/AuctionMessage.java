package com.auction.network;

import com.auction.model.ItemDetails;
import com.auction.model.ListingContact;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

/**
 * Đại diện cho khung Envelope trao đổi giữa client và server.
 */
public final class AuctionMessage {
  public static final int PROTOCOL_VERSION = 1;

  // Mã lỗi chuẩn theo [CONTRACT 3.6]
  public static final String ERR_INVALID_REQUEST = "INVALID_REQUEST";
  public static final String ERR_UNSUPPORTED_VERSION = "UNSUPPORTED_VERSION";
  public static final String ERR_UNAUTHENTICATED = "UNAUTHENTICATED";
  public static final String ERR_FORBIDDEN = "FORBIDDEN";
  public static final String ERR_CONFLICT = "CONFLICT";
  public static final String ERR_NOT_FOUND = "NOT_FOUND";
  public static final String ERR_AUCTION_NOT_OPEN = "AUCTION_NOT_OPEN";
  public static final String ERR_AUCTION_NOT_RUNNING = "AUCTION_NOT_RUNNING";
  public static final String ERR_AUCTION_EXPIRED = "AUCTION_EXPIRED";
  public static final String ERR_INVALID_BID = "INVALID_BID";
  public static final String ERR_MINIMUM_INCREMENT_NOT_MET = "MINIMUM_INCREMENT_NOT_MET";
  public static final String ERR_SERVER_BUSY = "SERVER_BUSY";
  public static final String ERR_INTERNAL_ERROR = "INTERNAL_ERROR";

  // Khung Envelope thống nhất theo [CONTRACT 3.2]
  private final int version;
  private final MessageType type;
  private final String requestId;
  private final JsonObject payload;

  /**
   * Khởi tạo một bản tin giao thức mới.
   *
   * @param version phiên bản giao thức
   * @param type loại bản tin
   * @param requestId mã đối chiếu request, hoặc {@code null} nếu là sự kiện từ server
   * @param payload dữ liệu JSON đi kèm; mặc định tạo object rỗng nếu {@code null}
   */
  public AuctionMessage(int version, MessageType type, String requestId, JsonObject payload) {
    this.version = version;
    this.type = type;
    this.requestId = requestId;
    this.payload = (payload != null) ? payload : new JsonObject();
  }

  // Getters
  public int getVersion() {
    return version;
  }

  public MessageType getType() {
    return type;
  }

  public String getRequestId() {
    return requestId;
  }

  public JsonObject getPayload() {
    return payload;
  }

  // FACTORY METHOD dùng chung (TOTAL CURRENT: 12)
  /**
   * Tạo bản tin request từ client với phiên bản giao thức hiện tại.
   *
   * @param type loại bản tin request
   * @param requestId mã định danh request, không được để trống
   * @param payload dữ liệu payload của request
   * @return bản tin request đã khởi tạo
   * @throws IllegalArgumentException nếu {@code requestId} bị null hoặc rỗng
   */
  public static AuctionMessage request(MessageType type, String requestId, JsonObject payload) {
    if (requestId == null || requestId.isBlank()) {
      throw new IllegalArgumentException("requestId is required for Client requests.");
    }
    return new AuctionMessage(PROTOCOL_VERSION, type, requestId, payload);
  }

  /**
   * Tạo bản tin response từ server với phiên bản giao thức hiện tại.
   *
   * @param type loại bản tin response
   * @param requestId mã đối chiếu lấy từ request tương ứng
   * @param payload dữ liệu payload trả về
   * @return bản tin response đã khởi tạo
   */
  public static AuctionMessage response(MessageType type, String requestId, JsonObject payload) {
    return new AuctionMessage(PROTOCOL_VERSION, type, requestId, payload);
  }

  /**
   * Tạo bản tin sự kiện do server chủ động gửi xuống (không gắn requestId).
   *
   * @param type loại bản tin sự kiện
   * @param payload dữ liệu sự kiện
   * @return bản tin sự kiện đã khởi tạo
   */
  public static AuctionMessage event(MessageType type, JsonObject payload) {
    return new AuctionMessage(PROTOCOL_VERSION, type, null, payload);
  }

  /**
   * Tạo bản tin báo lỗi chuẩn giao thức.
   *
   * @param requestId mã đối chiếu của request gây lỗi (có thể {@code null})
   * @param code mã lỗi chuẩn
   * @param message mô tả chi tiết lỗi
   * @return bản tin lỗi đã khởi tạo
   */
  public static AuctionMessage error(String requestId, String code, String message) {
    JsonObject payload = new JsonObject();
    payload.addProperty("code", code);
    payload.addProperty("message", message);
    return new AuctionMessage(PROTOCOL_VERSION, MessageType.ERROR, requestId, payload);
  }

  // Factory tạo request phía Client (total: 10)
  /**
   * Tạo request {@code REGISTER} để xác thực tài khoản.
   *
   * @param requestId mã định danh request
   * @param username tên đăng ký
   * @param phone số điện thoại đăng ký
   * @param email email đăng ký
   * @param password mật khẩu
   * @return bản tin request đăng ký
   */
  public static AuctionMessage register(
      String requestId,
      String username,
      String phone,
      String email,
      String password) {
    JsonObject payload = new JsonObject();
    payload.addProperty("username", username);
    payload.addProperty("phone", phone);
    payload.addProperty("email", email);
    payload.addProperty("password", password);

    return request(MessageType.REGISTER, requestId, payload);
  }

  /**
   * Tạo request {@code AUTHENTICATE} để xác thực tài khoản.
   *
   * @param requestId mã định danh request
   * @param username tên đăng nhập
   * @param password mật khẩu
   * @return bản tin request xác thực
   */
  public static AuctionMessage authenticate(String requestId, String username, String password) {
    JsonObject payload = new JsonObject();
    payload.addProperty("username", username);
    payload.addProperty("password", password);

    return request(MessageType.AUTHENTICATE, requestId, payload);
  }

  /**
   * Creates a {@code CREATE_ITEM} request to persist a new item for auction.
   *
   * @param requestId unique request identifier
   * @param name item display name
   * @param description item description, or {@code null} if omitted
   * @param category item category name ({@code ART}, {@code JEWELRY}, or {@code VEHICLE})
   * @param location item location, or {@code null} if omitted
   * @param imagePath path to the cover image, or {@code null} if omitted
   * @param ownerName contact name of the item owner
   * @param ownerEmail contact email of the item owner
   * @param ownerPhone contact phone number of the item owner
   * @return the constructed {@code CREATE_ITEM} request message
   */
  public static AuctionMessage createItem(
      String requestId,
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone) {

    requireNonBlank(ownerName, "ownerName");
    requireNonBlank(ownerEmail, "ownerEmail");
    requireNonBlank(ownerPhone, "ownerPhone");

    JsonObject payload = new JsonObject();
    payload.addProperty("name", name);
    payload.addProperty("category", category);
    if (description != null) {
      payload.addProperty("description", description);
    }
    if (location != null) {
      payload.addProperty("location", location);
    }
    if (imagePath != null) {
      payload.addProperty("imagePath", imagePath);
    }
    payload.addProperty("ownerName", ownerName);
    payload.addProperty("ownerEmail", ownerEmail);
    payload.addProperty("ownerPhone", ownerPhone);

    return request(MessageType.CREATE_ITEM, requestId, payload);
  }

  /**
   * Creates an {@code UPDATE_ITEM} request to replace an owned item's editable fields.
   *
   * @param requestId unique request identifier
   * @param itemId persisted item ID
   * @param name replacement display name
   * @param description replacement description, or {@code null} to clear
   * @param category replacement category name ({@code ART}, {@code JEWELRY}, or {@code VEHICLE})
   * @param location replacement location, or {@code null} to clear
   * @param imagePath replacement cover image path, or {@code null} to clear
   * @param ownerName replacement owner contact name
   * @param ownerEmail replacement owner contact email
   * @param ownerPhone replacement owner contact phone number
   * @return the constructed {@code UPDATE_ITEM} request message
   */
  public static AuctionMessage updateItem(
      String requestId,
      long itemId,
      String name,
      String description,
      String category,
      String location,
      String imagePath,
      String ownerName,
      String ownerEmail,
      String ownerPhone) {

    requireNonBlank(ownerName, "ownerName");
    requireNonBlank(ownerEmail, "ownerEmail");
    requireNonBlank(ownerPhone, "ownerPhone");

    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", itemId);
    payload.addProperty("name", name);
    payload.addProperty("category", category);
    if (description != null) {
      payload.addProperty("description", description);
    }
    if (location != null) {
      payload.addProperty("location", location);
    }
    if (imagePath != null) {
      payload.addProperty("imagePath", imagePath);
    }
    payload.addProperty("ownerName", ownerName);
    payload.addProperty("ownerEmail", ownerEmail);
    payload.addProperty("ownerPhone", ownerPhone);

    return request(MessageType.UPDATE_ITEM, requestId, payload);
  }

  /**
   * Creates a {@code DELETE_ITEM} request for an owned item (safe soft-deactivation).
   *
   * @param requestId unique request identifier
   * @param itemId persisted item ID
   * @return the constructed {@code DELETE_ITEM} request message
   */
  public static AuctionMessage deleteItem(String requestId, long itemId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", itemId);
    return request(MessageType.DELETE_ITEM, requestId, payload);
  }

  /** Creates an atomic listing request; {@code submissionId} remains stable across retries. */
  public static AuctionMessage createListing(
      String requestId,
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
      Long sessionId) {
    return createListing(
        requestId,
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

  /** Creates an atomic listing request with optional item details and seller contact. */
  public static AuctionMessage createListing(
      String requestId,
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
      ListingContact contact) {
    JsonObject payload = new JsonObject();
    payload.addProperty("submissionId", submissionId);
    payload.addProperty("name", name);
    payload.addProperty("category", category);
    if (description != null) {
      payload.addProperty("description", description);
    }
    if (location != null) {
      payload.addProperty("location", location);
    }
    JsonArray gallery = new JsonArray();
    for (Long mediaId : mediaIds) {
      gallery.add(mediaId);
    }
    payload.add("mediaIds", gallery);
    payload.addProperty("coverMediaId", coverMediaId);
    payload.addProperty("startingPrice", startingPrice);
    payload.addProperty("startTimeUtc", startTimeUtc);
    payload.addProperty("endTimeUtc", endTimeUtc);
    if (sessionId != null) {
      payload.addProperty("sessionId", sessionId);
    }
    if (details != null) {
      JsonObject detailsJson = new JsonObject();
      if (details.categoryDetail() != null) {
        detailsJson.addProperty("categoryDetail", details.categoryDetail());
      }
      if (details.signature() != null) {
        detailsJson.addProperty("signature", details.signature());
      }
      if (details.provenance() != null) {
        detailsJson.addProperty("provenance", details.provenance());
      }
      if (details.condition() != null) {
        detailsJson.addProperty("condition", details.condition());
      }
      payload.add("details", detailsJson);
    }
    if (contact != null) {
      JsonObject contactJson = new JsonObject();
      contactJson.addProperty("fullName", contact.fullName());
      contactJson.addProperty("email", contact.email());
      contactJson.addProperty("countryCode", contact.countryCode());
      contactJson.addProperty("phone", contact.phone());
      payload.add("contact", contactJson);
    }
    return request(MessageType.CREATE_LISTING, requestId, payload);
  }

  /**
   * Tạo request {@code CREATE_AUCTION} để khởi tạo phiên đấu giá mới không gắn session.
   *
   * @param requestId mã định danh request
   * @param itemId mã sản phẩm đem đấu giá
   * @param startingPrice giá khởi điểm
   * @param startTimeUtc thời điểm bắt đầu theo chuẩn UTC ISO-8601
   * @param endTimeUtc thời điểm kết thúc theo chuẩn UTC ISO-8601
   * @return bản tin request tạo phiên đấu giá
   */
  public static AuctionMessage createAuction(
      String requestId,
      long itemId,
      long startingPrice,
      String startTimeUtc,
      String endTimeUtc) {
    return createAuction(requestId, itemId, null, startingPrice, startTimeUtc, endTimeUtc);
  }

  /**
   * Creates a {@code CREATE_AUCTION} request, optionally linked to an auction session.
   *
   * @param requestId unique request identifier
   * @param itemId persisted item ID to auction
   * @param sessionId optional auction session ID, or {@code null} if standalone
   * @param startingPrice non-negative starting price
   * @param startTimeUtc auction start time in ISO-8601 UTC format
   * @param endTimeUtc auction end time in ISO-8601 UTC format
   * @return the constructed {@code CREATE_AUCTION} request message
   */
  public static AuctionMessage createAuction(
      String requestId,
      long itemId,
      Long sessionId,
      long startingPrice,
      String startTimeUtc,
      String endTimeUtc) {
    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", itemId);
    if (sessionId != null) {
      payload.addProperty("sessionId", sessionId);
    }
    payload.addProperty("startingPrice", startingPrice);
    payload.addProperty("startTimeUtc", startTimeUtc);
    payload.addProperty("endTimeUtc", endTimeUtc);

    return request(MessageType.CREATE_AUCTION, requestId, payload);
  }

  /**
   * Tạo request {@code GET_AUCTION} để lấy trạng thái phiên đấu giá.
   *
   * @param requestId mã định danh request
   * @param auctionId mã phiên đấu giá
   * @return bản tin request truy vấn phiên đấu giá
   */
  public static AuctionMessage getAuction(String requestId, long auctionId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("auctionId", auctionId);

    return request(MessageType.GET_AUCTION, requestId, payload);
  }

  /**
   * Tạo request {@code LIST_AUCTIONS} để lấy danh sách toàn bộ phiên đấu giá.
   *
   * @param requestId mã định danh request
   * @return bản tin request lấy danh sách phiên đấu giá
   */
  public static AuctionMessage listAuctions(String requestId) {
    return request(MessageType.LIST_AUCTIONS, requestId, new JsonObject());
  }

  /**
   * Creates a {@code LIST_AUCTION_SESSIONS} request to retrieve all auction sessions.
   *
   * @param requestId unique request identifier
   * @return the constructed {@code LIST_AUCTION_SESSIONS} request message
   */
  public static AuctionMessage listAuctionSessions(String requestId) {
    return request(MessageType.LIST_AUCTION_SESSIONS, requestId, new JsonObject());
  }

  /**
   * Creates a {@code LIST_AUCTION_ITEMS} request to retrieve
   * all auction items belonging to a specific session.
   *
   * @param requestId unique request identifier
   * @param sessionId ID of the auction session
   * @return the constructed {@code LIST_AUCTION_ITEMS} request
   * @throws IllegalArgumentException if sessionId is not positive
   */
  public static AuctionMessage listAuctionItems(String requestId, long sessionId) {
    if (sessionId <= 0) {
      throw new IllegalArgumentException("sessionId must be positive.");
    }

    JsonObject payload = new JsonObject();
    payload.addProperty("sessionId", sessionId);

    return request(MessageType.LIST_AUCTION_ITEMS, requestId, payload);
  }

  /** Creates a request for the authenticated seller's complete item inventory. */
  public static AuctionMessage listMySelling(String requestId) {
    return request(MessageType.LIST_MY_SELLING, requestId, new JsonObject());
  }

  /**
   * Creates a public lot detail request available to guests.
   */
  public static AuctionMessage getPublicLotDetail(String requestId, long auctionId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("auctionId", auctionId);

    return request(MessageType.GET_PUBLIC_LOT_DETAIL, requestId, payload);
  }

  /**
   * Creates a request to retrieve the bid history of an auction.
   */
  public static AuctionMessage getBidHistory(String requestId, long auctionId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("auctionId", auctionId);

    return request(MessageType.GET_BID_HISTORY, requestId, payload);
  }

  /** Creates an {@code ADD_FAVORITE} request for an item. */
  public static AuctionMessage addFavorite(String requestId, long itemId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", itemId);

    return request(MessageType.ADD_FAVORITE, requestId, payload);
  }

  /** Creates a {@code REMOVE_FAVORITE} request for an item. */
  public static AuctionMessage removeFavorite(String requestId, long itemId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", itemId);
    return request(MessageType.REMOVE_FAVORITE, requestId, payload);
  }

  /** Creates a request for the authenticated user's favorites. */
  public static AuctionMessage listMyFavorites(String requestId) {
    return request(MessageType.LIST_MY_FAVORITES, requestId, new JsonObject());
  }

  /** Creates a request for the authenticated user's completed winning auctions. */
  public static AuctionMessage listMyWonLots(String requestId) {
    return request(MessageType.LIST_MY_WON_LOTS, requestId, new JsonObject());
  }

  /**
   * Tạo request {@code JOIN_AUCTION} để tham gia theo dõi phiên đấu giá.
   *
   * @param requestId mã định danh request
   * @param auctionId mã phiên đấu giá
   * @return bản tin request đăng ký theo dõi phiên đấu giá
   */
  public static AuctionMessage joinAuction(String requestId, long auctionId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("auctionId", auctionId);

    return request(MessageType.JOIN_AUCTION, requestId, payload);
  }

  /**
   * Tạo request {@code LEAVE_AUCTION} để hủy theo dõi phiên đấu giá.
   *
   * @param requestId mã định danh request
   * @param auctionId mã phiên đấu giá
   * @return bản tin request rời phiên đấu giá
   */
  public static AuctionMessage leaveAuction(String requestId, long auctionId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("auctionId", auctionId);

    return request(MessageType.LEAVE_AUCTION, requestId, payload);
  }

  /**
   * Tạo request {@code PLACE_BID} để đặt giá cho phiên đấu giá.
   *
   * @param requestId mã định danh request
   * @param auctionId mã phiên đấu giá
   * @param amount số tiền đặt giá
   * @return bản tin request đặt giá
   */
  public static AuctionMessage placeBid(String requestId, long auctionId, long amount) {
    JsonObject payload = new JsonObject();
    payload.addProperty("auctionId", auctionId);
    payload.addProperty("amount", amount);

    return request(MessageType.PLACE_BID, requestId, payload);
  }

  /**
   * Creates a {@code GET_CURRENT_USER_PROFILE} request for the authenticated session user.
   *
   * @param requestId unique request identifier
   * @return the constructed {@code GET_CURRENT_USER_PROFILE} request message
   */
  public static AuctionMessage getCurrentUserProfile(String requestId) {
    return request(MessageType.GET_CURRENT_USER_PROFILE, requestId, new JsonObject());
  }

  /**
   * Creates an {@code UPDATE_CURRENT_USER_PROFILE} request.
   *
   * @param requestId unique request identifier
   * @param displayName new display name
   * @return the profile update request
   */
  public static AuctionMessage updateCurrentUserProfile(String requestId, String displayName) {
    JsonObject payload = new JsonObject();
    payload.addProperty("displayName", displayName);

    return request(MessageType.UPDATE_CURRENT_USER_PROFILE, requestId, payload);
  }

  /**
   * Creates an {@code UPDATE_CURRENT_USER_PROFILE} request with optional profile fields.
   *
   * @param requestId unique request identifier
   * @param displayName optional new display name, or {@code null} to keep current
   * @param email optional new email address, or {@code null} to keep current
   * @param phone optional new phone number, or {@code null} to keep current
   * @param avatarMediaId optional new avatar media ID, or {@code null} to keep current
   * @return the profile update request
   */
  public static AuctionMessage updateCurrentUserProfile(
      String requestId,
      String displayName,
      String email,
      String phone,
      Long avatarMediaId) {
    JsonObject payload = new JsonObject();
    if (displayName != null) {
      payload.addProperty("displayName", displayName);
    }
    if (email != null) {
      payload.addProperty("email", email);
    }
    if (phone != null) {
      payload.addProperty("phone", phone);
    }
    if (avatarMediaId != null) {
      payload.addProperty("avatarMediaId", avatarMediaId);
    }

    return request(MessageType.UPDATE_CURRENT_USER_PROFILE, requestId, payload);
  }

  /**
   * Creates a request to update the current user's avatar.
   *
   * @param requestId the unique identifier of the request
   * @param mediaId the ID of the media file to use as the new avatar
   * @return an {@link AuctionMessage} representing the avatar update request
   */
  public static AuctionMessage updateCurrentUserAvatar(String requestId, long mediaId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("mediaId", mediaId);
    return request(MessageType.UPDATE_CURRENT_USER_AVATAR, requestId, payload);
  }

  /**
   * Creates a {@code CHANGE_USERNAME} request.
   *
   * @param requestId unique request identifier
   * @param username new username
   *
   * @return the password change request
   */
  public static AuctionMessage changeUsername(String requestId, String username) {
    JsonObject payload = new JsonObject();
    payload.addProperty("username", username);

    return request(MessageType.CHANGE_USERNAME, requestId, payload);
  }

  /**
   * Creates a {@code CHANGE_PASSWORD} request.
   *
   * @param requestId unique request identifier
   * @param currentPassword current raw password
   * @param newPassword replacement raw password
   * @return the password change request
   */
  public static AuctionMessage changePassword(
      String requestId, String currentPassword, String newPassword) {
    JsonObject payload = new JsonObject();
    payload.addProperty("currentPassword", currentPassword);
    payload.addProperty("newPassword", newPassword);

    return request(MessageType.CHANGE_PASSWORD, requestId, payload);
  }

  /**
   * Creates a {@code START_MEDIA_UPLOAD} request.
   *
   * @param requestId request correlation ID
   * @param expectedSizeBytes expected image size
   * @return the start-upload request
   */
  public static AuctionMessage startMediaUpload(String requestId, long expectedSizeBytes) {
    JsonObject payload = new JsonObject();
    payload.addProperty("expectedSizeBytes", expectedSizeBytes);

    return request(MessageType.START_MEDIA_UPLOAD, requestId, payload);
  }

  /**
   * Creates an {@code APPEND_MEDIA_CHUNK} request with Base64-encoded bytes.
   *
   * @param requestId request correlation ID
   * @param uploadId opaque server-generated upload ID
   * @param byteOffset exact byte offset
   * @param bytes raw chunk bytes
   * @return the chunk request
   */
  public static AuctionMessage appendMediaChunk(
      String requestId, String uploadId, long byteOffset, byte[] bytes) {
    if (bytes == null || bytes.length == 0 || bytes.length > 24 * 1024) {
      throw new IllegalArgumentException("Media chunk size must be between 1 and 24576 bytes");
    }
    JsonObject payload = new JsonObject();
    payload.addProperty("uploadId", uploadId);
    payload.addProperty("byteOffset", byteOffset);
    payload.addProperty("dataBase64", Base64.getEncoder().encodeToString(bytes));

    return request(MessageType.APPEND_MEDIA_CHUNK, requestId, payload);
  }

  /**
   * Creates a {@code COMPLETE_MEDIA_UPLOAD} request.
   *
   * @param requestId request correlation ID
   * @param uploadId opaque server-generated upload ID
   * @return the completion request
   */
  public static AuctionMessage completeMediaUpload(String requestId, String uploadId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("uploadId", uploadId);

    return request(MessageType.COMPLETE_MEDIA_UPLOAD, requestId, payload);
  }

  /** Creates a request for ordered metadata of an item's attached media. */
  public static AuctionMessage getItemMediaGallery(String requestId, long itemId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("itemId", itemId);

    return request(MessageType.GET_ITEM_MEDIA_GALLERY, requestId, payload);
  }

  /** Creates a request for the next fixed-size media download chunk. */
  public static AuctionMessage downloadMediaChunk(
      String requestId, long mediaId, long offset) {
    JsonObject payload = new JsonObject();
    payload.addProperty("mediaId", mediaId);
    payload.addProperty("offset", offset);

    return request(MessageType.DOWNLOAD_MEDIA_CHUNK, requestId, payload);
  }

  /** Creates a correlated start-upload response. */
  public static AuctionMessage mediaUploadStarted(
      String requestId, long mediaId, String uploadId, long expectedSizeBytes, long nextOffset) {
    JsonObject payload = new JsonObject();
    payload.addProperty("mediaId", mediaId);
    payload.addProperty("uploadId", uploadId);
    payload.addProperty("expectedSizeBytes", expectedSizeBytes);
    payload.addProperty("nextOffset", nextOffset);

    return response(MessageType.MEDIA_UPLOAD_STARTED, requestId, payload);
  }

  /** Creates a correlated chunk-acknowledgement response. */
  public static AuctionMessage mediaChunkAppended(
      String requestId, String uploadId, long nextOffset) {
    JsonObject payload = new JsonObject();
    payload.addProperty("uploadId", uploadId);
    payload.addProperty("nextOffset", nextOffset);

    return response(MessageType.MEDIA_CHUNK_APPENDED, requestId, payload);
  }

  /** Creates a correlated verified-upload response. */
  public static AuctionMessage mediaUploadCompleted(
      String requestId,
      long mediaId,
      String uploadId,
      long sizeBytes,
      String contentType,
      String sha256) {
    JsonObject payload = new JsonObject();
    payload.addProperty("mediaId", mediaId);
    payload.addProperty("uploadId", uploadId);
    payload.addProperty("sizeBytes", sizeBytes);
    payload.addProperty("contentType", contentType);
    payload.addProperty("sha256", sha256);

    return response(MessageType.MEDIA_UPLOAD_COMPLETED, requestId, payload);
  }

  /** Creates a correlated ordered gallery response. */
  public static AuctionMessage itemMediaGallery(
      String requestId, JsonArray media) {
    JsonObject payload = new JsonObject();
    payload.add("media", media);

    return response(MessageType.ITEM_MEDIA_GALLERY, requestId, payload);
  }

  /** Creates a correlated media download chunk response. */
  public static AuctionMessage mediaChunkDownloaded(
      String requestId, long mediaId, long offset, long nextOffset, byte[] bytes) {
    JsonObject payload = new JsonObject();
    payload.addProperty("mediaId", mediaId);
    payload.addProperty("offset", offset);
    payload.addProperty("nextOffset", nextOffset);
    payload.addProperty("dataBase64", Base64.getEncoder().encodeToString(bytes));

    return response(MessageType.MEDIA_CHUNK_DOWNLOADED, requestId, payload);
  }

  /** Creates a {@code CREATE_AUCTION_SESSION} request (admin only). */
  public static AuctionMessage createAuctionSession(
      String requestId,
      String name,
      String description,
      String category,
      String location,
      String viewingTime,
      Instant startTimeUtc,
      Instant endTimeUtc,
      Instant submissionDeadlineUtc,
      Integer maxLots,
      String status) {
    JsonObject payload = new JsonObject();
    payload.addProperty("name", name);
    if (description != null) {
      payload.addProperty("description", description);
    }
    if (location != null) {
      payload.addProperty("location", location);
    }
    if (viewingTime != null) {
      payload.addProperty("viewingTime", viewingTime);
    }
    payload.addProperty("category", category);
    payload.addProperty("startTimeUtc", startTimeUtc.toString());
    payload.addProperty("endTimeUtc", endTimeUtc.toString());
    payload.addProperty("submissionDeadlineUtc", submissionDeadlineUtc.toString());
    if (maxLots != null) {
      payload.addProperty("maxLots", maxLots);
    }
    payload.addProperty("status", status);

    return request(MessageType.CREATE_AUCTION_SESSION, requestId, payload);
  }

  /** Creates a correlated {@code AUCTION_SESSION_CREATED} response. */
  public static AuctionMessage auctionSessionCreated(
      String requestId, long sessionId, String name, String status) {
    JsonObject payload = new JsonObject();
    payload.addProperty("sessionId", sessionId);
    payload.addProperty("name", name);
    payload.addProperty("status", status);
    return response(MessageType.AUCTION_SESSION_CREATED, requestId, payload);
  }

  /** Creates a {@code SESSION_LIST_UPDATED} broadcast event. */
  public static AuctionMessage sessionListUpdated() {
    return event(MessageType.SESSION_LIST_UPDATED, new JsonObject());
  }

  /** Creates an {@code ITEM_LIST_UPDATED} broadcast event for a session. */
  public static AuctionMessage itemListUpdated(long sessionId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("sessionId", sessionId);
    return event(MessageType.ITEM_LIST_UPDATED, payload);
  }

  /** Creates a {@code SUBSCRIBE_SESSION} request. */
  public static AuctionMessage subscribeSession(String requestId, long sessionId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("sessionId", sessionId);
    return request(MessageType.SUBSCRIBE_SESSION, requestId, payload);
  }

  /** Creates an {@code UNSUBSCRIBE_SESSION} request. */
  public static AuctionMessage unsubscribeSession(String requestId, long sessionId) {
    JsonObject payload = new JsonObject();
    payload.addProperty("sessionId", sessionId);
    return request(MessageType.UNSUBSCRIBE_SESSION, requestId, payload);
  }

  /**
   * Tạo request {@code DISCONNECT} để đóng kết nối an toàn.
   *
   * @param requestId mã định danh request
   * @return bản tin request ngắt kết nối
   */
  public static AuctionMessage disconnect(String requestId) {
    return request(MessageType.DISCONNECT, requestId, new JsonObject());
  }

  private static void requireNonBlank(String value, String fieldName) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(fieldName + " must not be blank.");
    }
  }
}