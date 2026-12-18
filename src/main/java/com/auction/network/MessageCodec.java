package com.auction.network;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Bộ mã hóa và giải mã khung bản tin JSON theo giao thức đấu giá trên kết nối TCP.
 */
public final class MessageCodec {
  public static final int MAX_MESSAGE_BYTES = 65_536; // 64 KiB theo Protocol [CONTRACT 3.1]
  public static final int MAX_REQUEST_ID_BYTES = 128;

  private final Gson gson;

  /**
   * Khởi tạo bộ mã hóa với cấu hình Gson giữ nguyên trường {@code null} và không escape HTML.
   */
  public MessageCodec() {
    this.gson = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();
  }

  public Gson getGson() {
    return gson;
  }

  /**
   * Mã hóa đối tượng {@link AuctionMessage} thành đúng một dòng JSON không chứa ký tự xuống dòng.
   *
   * @param message bản tin đấu giá cần mã hóa
   * @return chuỗi JSON biểu diễn bản tin
   */
  // Encode AuctionMessage thành đúng 1 dòng JSON (không chứa ký tự xuống dòng)
  public String encode(AuctionMessage message) {
    Objects.requireNonNull(message, "message must be non-null.");
    validateOutgoingRequestId(message.getRequestId());
    JsonObject root = new JsonObject();

    root.addProperty("version", message.getVersion());
    root.addProperty("type", message.getType().name());

    if (message.getRequestId() == null) {
      root.add("requestId", null);
    } else {
      root.addProperty("requestId", message.getRequestId());
    }
    root.add("payload", message.getPayload());

    String json = gson.toJson(root);
    if (json.getBytes(StandardCharsets.UTF_8).length > MAX_MESSAGE_BYTES) {
      throw new IllegalArgumentException("Serialized message exceeds maximum size.");
    }
    return json;
  }

  /**
   * Đọc một bản tin từ {@link InputStream} với giới hạn 65.536 byte áp dụng ngay trong lúc đọc.
   *
   * @param in luồng đầu vào cần đọc bản tin
   * @return đối tượng {@link AuctionMessage}, hoặc {@code null} nếu đầu bên kia đóng sạch (EOF)
   * @throws IOException nếu xảy ra lỗi đọc luồng I/O
   * @throws ProtocolException nếu bản tin vượt kích thước tối đa hoặc sai định dạng giao thức
   */
  public AuctionMessage readMessage(InputStream in) throws IOException, ProtocolException {
    String line = readLineBounded(in);

    if (line == null) {
      return null;
    }

    return decode(line);
  }

  /**
   * Đọc từng byte tối đa {@link #MAX_MESSAGE_BYTES} (không tính {@code \n} và {@code \r} trước
   * {@code \n}), sau đó giải mã UTF-8 nghiêm ngặt.
   *
   * @param in luồng đầu vào cần đọc
   * @return chuỗi một dòng đã giải mã UTF-8, hoặc {@code null} khi gặp EOF ngay đầu dòng
   * @throws IOException nếu xảy ra lỗi đọc luồng I/O
   * @throws ProtocolException nếu dòng vượt quá giới hạn, rỗng, thiếu ký tự kết thúc hoặc lỗi UTF-8
   */
  public String readLineBounded(InputStream in) throws IOException, ProtocolException {
    byte[] buffer = new byte[MAX_MESSAGE_BYTES];
    int length = 0;
    boolean pendingCr = false;

    while (true) {
      int b = in.read();
      if (b == -1) {
        if (length == 0 && !pendingCr) {
          return null; // EOF sạch
        }
        throw new ProtocolException(
            AuctionMessage.ERR_INVALID_REQUEST,
            "Connection closed before newline terminator.");
      }

      if (b == '\n') {
        break; // Nếu trước đó là \r thì bỏ qua (CRLF), không tính vào độ dài JSON
      }

      if (pendingCr) { // Ký tự \r trước đó không đi kèm \n -> đưa lại vào buffer
        if (length >= MAX_MESSAGE_BYTES) {
          throw new MessageTooLargeException("Message exceeds maximum size.");
        }
        buffer[length++] = '\r';
        pendingCr = false;
      }

      if (b == '\r') {
        pendingCr = true;
        continue;
      }

      if (length >= MAX_MESSAGE_BYTES) {
        throw new MessageTooLargeException("Message exceeds maximum size.");
      }

      buffer[length++] = (byte) b;
    }

    if (length == 0) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Empty message line.");
    }

    return decodeStrictUtf8(buffer, length);
  }

  /**
   * Phân tích một dòng JSON và kiểm tra nghiêm ngặt khung Envelope gồm 4 trường bắt buộc.
   *
   * @param jsonLine chuỗi JSON một dòng nhận được từ kết nối
   * @return đối tượng {@link AuctionMessage} hợp lệ sau khi giải mã
   * @throws ProtocolException nếu JSON sai cú pháp, sai phiên bản hoặc thiếu trường bắt buộc
   */
  public AuctionMessage decode(String jsonLine) throws ProtocolException {
    if (jsonLine == null || jsonLine.isBlank()) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Empty JSON message.");
    }
    if (jsonLine.getBytes(StandardCharsets.UTF_8).length > MAX_MESSAGE_BYTES) {
      throw new MessageTooLargeException("Message exceeds maximum size.");
    }

    JsonElement parsed;
    try {
      parsed = JsonParser.parseString(jsonLine);
    } catch (JsonParseException e) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Malformed JSON: " + e.getMessage() + ".");
    }

    if (!parsed.isJsonObject()) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Message must be a JSON object.");
    }

    JsonObject root = parsed.getAsJsonObject();

    // 1. Kiểm tra version
    int version = parseRequiredInt(root, "version");
    if (version != AuctionMessage.PROTOCOL_VERSION) {
      throw new ProtocolException(
          AuctionMessage.ERR_UNSUPPORTED_VERSION,
          "Unsupported protocol version: " + version + ".");
    }

    // 2. Kiểm tra type
    JsonElement typeEl = root.get("type");
    if (typeEl == null || !typeEl.isJsonPrimitive() || !typeEl.getAsJsonPrimitive().isString()) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Missing or invalid 'type'.");
    }

    MessageType type;
    try {
      type = MessageType.valueOf(typeEl.getAsString());
    } catch (IllegalArgumentException e) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Unknown message type: " + typeEl.getAsString());
    }

    // 3. Kiểm tra requestId (được phép null cho server-push event, nếu có thì phải là String)
    String requestId = null;
    if (root.has("requestId") && !root.get("requestId").isJsonNull()) {
      JsonElement reqEl = root.get("requestId");

      if (!reqEl.isJsonPrimitive() || !reqEl.getAsJsonPrimitive().isString()) {
        throw new ProtocolException(
            AuctionMessage.ERR_INVALID_REQUEST,
            "'requestId' must be a string, or null.");
      }

      requestId = reqEl.getAsString();
      if (requestId.getBytes(StandardCharsets.UTF_8).length > MAX_REQUEST_ID_BYTES) {
        throw new ProtocolException(
            AuctionMessage.ERR_INVALID_REQUEST,
            "'requestId' exceeds the maximum UTF-8 byte length.");
      }
    }

    // 4. Kiểm tra payload (bắt buộc là JSON object)
    JsonElement payloadEl = root.get("payload");
    if (payloadEl == null || !payloadEl.isJsonObject()) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Missing or invalid 'payload' object.");
    }

    return new AuctionMessage(version, type, requestId, payloadEl.getAsJsonObject());
  }

  private static void validateOutgoingRequestId(String requestId) {
    if (requestId != null
        && requestId.getBytes(StandardCharsets.UTF_8).length > MAX_REQUEST_ID_BYTES) {
      throw new IllegalArgumentException(
          "Request ID exceeds the maximum UTF-8 byte length.");
    }
  }

  private String decodeStrictUtf8(byte[] buffer, int length) throws ProtocolException {
    CharsetDecoder decoder = StandardCharsets.UTF_8
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT);

    try {
      return decoder.decode(ByteBuffer.wrap(buffer, 0, length)).toString();
    } catch (CharacterCodingException e) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Invalid UTF-8 byte sequence.");
    }
  }

  private int parseRequiredInt(JsonObject obj, String field) throws ProtocolException {
    JsonElement el = obj.get(field);

    if (el == null || !el.isJsonPrimitive()) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Missing required integer field: " + field + ".");
    }

    JsonPrimitive prim = el.getAsJsonPrimitive();
    if (!prim.isNumber()) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Field '" + field + "' must be an INTEGER.");
    }

    try {
      BigDecimal bd = prim.getAsBigDecimal();
      return bd.intValueExact();
    } catch (ArithmeticException | NumberFormatException e) {
      throw new ProtocolException(
          AuctionMessage.ERR_INVALID_REQUEST,
          "Field '" + field + "' must be an EXACT integer.");
    }
  }

  /**
   * Ngoại lệ được ném khi bản tin vi phạm định dạng hoặc quy tắc của giao thức mạng.
   */
  public static class ProtocolException extends Exception {
    private final String errorCode;

    /**
     * Khởi tạo ngoại lệ giao thức với mã lỗi và thông báo mô tả chi tiết.
     *
     * @param errorCode mã lỗi theo đặc tả giao thức
     * @param message thông báo mô tả nguyên nhân lỗi
     */
    public ProtocolException(String errorCode, String message) {
      super(message);
      this.errorCode = errorCode;
    }

    public String getErrorCode() {
      return errorCode;
    }
  }

  /**
   * Ngoại lệ biểu diễn trường hợp kích thước bản tin vượt quá giới hạn {@link #MAX_MESSAGE_BYTES}.
   */
  public static class MessageTooLargeException extends ProtocolException {
    /**
     * Khởi tạo ngoại lệ bản tin quá lớn với thông báo chi tiết.
     *
     * @param message thông báo mô tả lỗi vượt kích thước
     */
    public MessageTooLargeException(String message) {
      super(AuctionMessage.ERR_INVALID_REQUEST, message);
    }
  }
}