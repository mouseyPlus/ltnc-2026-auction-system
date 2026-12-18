package com.auction.network;

/**
 * Định nghĩa các loại bản tin trong giao thức giao tiếp TCP giữa Client và Server đấu giá.
 */
public enum MessageType {

  // NHÓM 1: Các cặp mã hỏi-đáp: Client bắn ra loại MessageType nào,
  // Server sẽ đáp lại đúng loại MessageType tương ứng.

  // Client -> Server [CONTRACT 3.3]
  REGISTER,                     // đăng ký
  AUTHENTICATE,                 // đăng nhập
  GET_CURRENT_USER_PROFILE,     // lấy thông tin tài khoản đang đăng nhập
  UPDATE_CURRENT_USER_PROFILE,  // cập nhật hồ sơ người dùng đang đăng nhập
  UPDATE_CURRENT_USER_AVATAR,   // cập nhật ảnh đại diện người dùng đang đăng nhập
  CHANGE_USERNAME,              // đổi tên đăng nhập tài khoản đang đăng nhập
  CHANGE_PASSWORD,              // đổi mật khẩu tài khoản đang đăng nhập
  START_MEDIA_UPLOAD,           // bắt đầu tải ảnh lên
  APPEND_MEDIA_CHUNK,           // tải một phần dữ liệu ảnh lên
  COMPLETE_MEDIA_UPLOAD,        // hoàn tất tải ảnh lên
  GET_ITEM_MEDIA_GALLERY,       // lấy thư viện ảnh của vật phẩm
  DOWNLOAD_MEDIA_CHUNK,         // tải một phần dữ liệu ảnh
  GET_PUBLIC_LOT_DETAIL,        // guest xem chi tiết lot công khai
  GET_BID_HISTORY,              // lấy lịch sử đặt giá của một phiên đấu giá
  LIST_MY_SELLING,              // lấy kho vật phẩm của người bán đang đăng nhập
  ADD_FAVORITE,                 // lưu vật phẩm vào danh sách yêu thích
  REMOVE_FAVORITE,              // xóa vật phẩm khỏi danh sách yêu thích
  LIST_MY_FAVORITES,            // lấy danh sách yêu thích của người dùng đang đăng nhập
  LIST_MY_WON_LOTS,             // lấy các phiên đấu giá đã thắng của người dùng đang đăng nhập
  CREATE_LISTING,               // tạo vật phẩm, thư viện ảnh và phiên đấu giá nguyên tử
  CREATE_ITEM,                  // tạo vật phẩm đấu giá
  UPDATE_ITEM,                  // cập nhật vật phẩm của người bán đang đăng nhập
  DELETE_ITEM,                  // xóa mềm vật phẩm của người bán đang đăng nhập
  CREATE_AUCTION,               // tạo phiên đấu giá (lot)
  CREATE_AUCTION_SESSION,       // admin tạo đợt đấu giá (session)
  GET_AUCTION,                  // xem thông tin phiên đấu giá
  LIST_AUCTIONS,                // yêu cầu danh sách đấu giá
<<<<<<< HEAD
  LIST_AUCTION_SESSIONS,        // yêu cầu danh sách đợt đấu giá (Auction Session)
  SUBSCRIBE_SESSION,            // đăng ký nhận cập nhật vật phẩm của một đợt đấu giá
  UNSUBSCRIBE_SESSION,          // hủy đăng ký cập nhật vật phẩm của một đợt đấu giá
=======
  LIST_AUCTION_SESSIONS,        // yêu cầu danh sách đợt đấu giá (Auction Session).
  LIST_AUCTION_ITEMS,           // lấy danh sách item thuộc một Auction Session
  LEAVE_AUCTION_SESSION,        //
>>>>>>> origin/fix/media-authorization-tests
  JOIN_AUCTION,                 // vào phòng đấu giá
  PLACE_BID,                    // đặt giá và đấu giá
  LEAVE_AUCTION,                // rời phòng đấu giá

  // Server -> Client tương ứng [CONTRACT 3.4]
  REGISTER_RESULT,              // báo đăng ký thành công, hay không đúng format
  AUTH_RESULT,                  // báo đăng nhập thành công, hay sai mật khẩu/ tài khoản
  USER_PROFILE,                 // trả về thông tin hồ sơ người dùng hiện tại
  CHANGE_PASSWORD_RESULT,       // báo đổi mật khẩu thành công
  MEDIA_UPLOAD_STARTED,         // trả về thông tin upload mới
  MEDIA_CHUNK_APPENDED,         // xác nhận offset đã lưu
  MEDIA_UPLOAD_COMPLETED,       // trả về metadata ảnh đã xác minh
  ITEM_MEDIA_GALLERY,           // trả về metadata ảnh theo thứ tự thư viện
  MEDIA_CHUNK_DOWNLOADED,       // trả về một phần dữ liệu ảnh đã mã hóa Base64
  PUBLIC_LOT_DETAIL,            // trả về thông tin chi tiết lot công khai
  BID_HISTORY,                  // trả về lịch sử đặt giá
  MY_SELLING_LIST,              // trả về kho vật phẩm và lịch sử đấu giá của người bán
  FAVORITE_ADDED,               // xác nhận thêm vật phẩm yêu thích
  FAVORITE_REMOVED,             // xác nhận xóa vật phẩm yêu thích
  MY_FAVORITES_LIST,            // trả về danh sách vật phẩm yêu thích
  MY_WON_LOTS_LIST,             // trả về danh sách các phiên đấu giá đã thắng
  LISTING_CREATED,              // trả về kết quả tạo listing nguyên tử
  ITEM_CREATED,                 // trả về vật phẩm vừa tạo kèm thông tin owner
  ITEM_UPDATED,                 // trả về vật phẩm vừa cập nhật
  ITEM_DELETED,                 // trả về vật phẩm vừa được xóa mềm
  AUCTION_CREATED,              // trả về phiên đấu giá vừa tạo
  AUCTION_STATE,                // trả về trạng thái, thông tin đấu giá
  AUCTION_LIST,                 // show danh sách đấu giá, kể cả trường hợp danh sách rỗng ([])
<<<<<<< HEAD
  AUCTION_SESSION_LIST,         // trả về danh sách các đợt đấu giá kèm số lot hiện tại
  AUCTION_SESSION_CREATED,      // trả về đợt đấu giá vừa tạo (admin)
=======
  AUCTION_SESSION_LIST,         // trả về danh sách các đợt đấu giá kèm số lot hiện tại.
  AUCTION_ITEM_LIST,            // trả về danh sách item thuộc một Auction Session
  LEAVE_AUCTION_SESSION_RESULT,
>>>>>>> origin/fix/media-authorization-tests
  JOIN_RESULT,                  // xác nhận đã vào phòng
  BID_RESULT,                   // báo riêng người đặt là hợp lệ/ từ chối
  LEAVE_RESULT,                 // xác nhận đã rời phòng

  // NHÓM 2: Broadcast: Server dùng những loại MessageType này
  // để thông báo đến tất cả các Client đang có mặt trong phòng đấu giá.

  AUCTION_STARTED,              // thông báo phiên đấu giá bắt đầu
  BID_UPDATE,                   // thông báo cho cả phòng biết vừa có người nâng lên mức giá mới
  AUCTION_CLOSED,               // thông báo hết giờ, chốt phiên, và công bố người thắng
<<<<<<< HEAD
  SESSION_LIST_UPDATED,         // thông báo toàn client tải lại danh sách đợt đấu giá
  ITEM_LIST_UPDATED,            // thông báo client theo dõi đợt tải lại danh sách lot
=======
  SESSION_LIST_UPDATED,         // thông báo danh sách Auction Session có thay đổi
  ITEM_LIST_UPDATED,            // thông báo danh sách item trong Auction Session đã thay đổi
>>>>>>> origin/fix/media-authorization-tests

  // NHÓM 3: Dùng cho Client khi báo Thoát, và Server khi báo Lỗi.

  DISCONNECT,                   // (C -> S): Client báo Thoát trước khi đóng kết nối
  ERROR                         // (S -> C): Gói báo lỗi chung cho mọi ca bất thường
}