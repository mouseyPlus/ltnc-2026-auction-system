package com.auction.network;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.*;
import java.time.Instant;
import java.util.Objects;

public final class MessageCodec {
    private static final int MAX_MESSAGE_BYTES = 65_536; // 64 KiB theo Protocol [CONTRACT 3.1]

    private final Gson gson;

    public MessageCodec() {
        this.gson = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();
    }

    public Gson getGson() { return gson; }

    // Encode AuctionMessage thành đúng 1 dòng JSON (không chứa ký tự xuống dòng)
    public String encode(AuctionMessage message) {
        Objects.requireNonNull(message, "message must be non-null.");
        JsonObject root = new JsonObject();

        root.addProperty("version", message.getVersion());
        root.addProperty("type", message.getType().name());

        if (message.getRequestId() == null) root.add("requestId", null);
        else root.addProperty("requestId", message.getRequestId());
        root.add("payload", message.getPayload());

        return gson.toJson(root);
    }

    /*
    Đọc 1 message từ InputStream với giới hạn 65.536 bytes áp dụng NGAY TRONG LÚC ĐỌC.
    Trả về null nếu phía bên kia đóng kết nối sạch sẽ (EOF ngay đầu dòng).
     */

    public AuctionMessage readMessage(InputStream in) throws IOException, ProtocolException {
        String line = readLineBounded(in);
        if (line == null) return null;

        return decode(line);
    }

    /*
    Đọc từng byte tối đa MAX_MESSAGE_BYTES (không tính \n và \r trước \n).
    Sau đó, giải mã UTF-8 nghiêm ngặt.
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

            if (b == '\n') break; // Nếu trước đó là \r thì bỏ qua (CRLF), không tính vào độ dài JSON

            if (pendingCr) {    // Ký tự \r trước đó không đi kèm \n -> đưa lại vào buffer
                if (length >= MAX_MESSAGE_BYTES) {
                    throw new MessageTooLargeException("Message exceeds maximum size.");
                }
                buffer[length++] ='\r';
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

    /*
    Parse 1 dòng JSON và kiểm tra nghiêm ngặt Envelope 4 trường.
     */

    public AuctionMessage decode(String jsonLine) throws ProtocolException{
        if (jsonLine == null || jsonLine.isBlank()) {
            throw new ProtocolException(
                    AuctionMessage.ERR_INVALID_REQUEST,
                    "Empty JSON message.");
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
        if (root.has("requestedId") && !root.get("requestId").isJsonNull()) {
            JsonElement reqEl = root.get("requestId");

            if (!reqEl.isJsonPrimitive() || !reqEl.getAsJsonPrimitive().isString()) {
                throw new ProtocolException(
                        AuctionMessage.ERR_INVALID_REQUEST,
                        "'requestId' must be a string or null.");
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

    private String decodeStrictUtf8(byte [] buffer, int length) throws ProtocolException {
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

    public static class ProtocolException extends Exception {
        private final String errorCode;

        public ProtocolException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public String getErrorCode() { return errorCode; }
    }

    public static class MessageTooLargeException extends ProtocolException {
        public MessageTooLargeException(String message) {
            super(AuctionMessage.ERR_INVALID_REQUEST, message);
        }
    }
}