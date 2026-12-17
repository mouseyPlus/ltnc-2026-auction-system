package com.auction.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class MediaUploadProtocolTest {

  private final MessageCodec codec = new MessageCodec();

  @Test
  void requestIdsUseAnIndependentUtf8ByteLimit() throws Exception {
    String uuid = "123e4567-e89b-12d3-a456-426614174000";
    assertEquals(uuid, roundTrip(
        AuctionMessage.request(MessageType.LIST_AUCTIONS, uuid, new JsonObject()))
            .getRequestId());

    String maxAsciiId = "r".repeat(MessageCodec.MAX_REQUEST_ID_BYTES);
    String maxMultibyteId = "é".repeat(MessageCodec.MAX_REQUEST_ID_BYTES / 2);
    assertEquals(MessageCodec.MAX_REQUEST_ID_BYTES,
        maxMultibyteId.getBytes(StandardCharsets.UTF_8).length);
    assertEquals(maxAsciiId, roundTrip(
        AuctionMessage.request(MessageType.LIST_AUCTIONS, maxAsciiId, new JsonObject()))
            .getRequestId());
    assertEquals(maxMultibyteId, roundTrip(
        AuctionMessage.request(MessageType.LIST_AUCTIONS, maxMultibyteId, new JsonObject()))
            .getRequestId());

    String oneByteOver = "r".repeat(MessageCodec.MAX_REQUEST_ID_BYTES - 1) + "é";
    assertEquals(MessageCodec.MAX_REQUEST_ID_BYTES + 1,
        oneByteOver.getBytes(StandardCharsets.UTF_8).length);
    assertThrows(IllegalArgumentException.class, () -> codec.encode(
        AuctionMessage.request(MessageType.LIST_AUCTIONS, oneByteOver, new JsonObject())));
    assertThrows(MessageCodec.ProtocolException.class,
        () -> codec.decode(requestJson(oneByteOver)));
    assertThrows(MessageCodec.ProtocolException.class,
        () -> codec.decode(requestJson("é".repeat(MessageCodec.MAX_REQUEST_ID_BYTES / 2 + 1))));
  }

  @Test
  void uploadMessagesKeepTheirFieldsAndCorrelationAcrossSerialization() throws Exception {
    AuctionMessage start =
        AuctionMessage.startMediaUpload("start-1", 4096);
    AuctionMessage startResponse =
        AuctionMessage.mediaUploadStarted("start-1", 11, "upload-id", 4096, 0);
    byte[] chunk = new byte[] {0, 1, 2, (byte) 255};
    AuctionMessage append =
        AuctionMessage.appendMediaChunk("chunk-1", "upload-id", 0, chunk);
    AuctionMessage appendResponse =
        AuctionMessage.mediaChunkAppended("chunk-1", "upload-id", chunk.length);
    AuctionMessage complete =
        AuctionMessage.completeMediaUpload("complete-1", "upload-id");
    AuctionMessage completeResponse =
        AuctionMessage.mediaUploadCompleted(
            "complete-1", 11, "upload-id", 4096, "image/png", "a".repeat(64));

    assertEquals(MessageType.START_MEDIA_UPLOAD, roundTrip(start).getType());
    assertEquals(MessageType.MEDIA_UPLOAD_STARTED, roundTrip(startResponse).getType());
    AuctionMessage decodedAppend = roundTrip(append);
    assertEquals(MessageType.APPEND_MEDIA_CHUNK, decodedAppend.getType());
    assertArrayEquals(
        chunk,
        Base64.getDecoder().decode(
            decodedAppend.getPayload().get("dataBase64").getAsString()));
    assertEquals(MessageType.MEDIA_CHUNK_APPENDED, roundTrip(appendResponse).getType());
    assertEquals(MessageType.COMPLETE_MEDIA_UPLOAD, roundTrip(complete).getType());
    assertEquals(MessageType.MEDIA_UPLOAD_COMPLETED, roundTrip(completeResponse).getType());
    assertEquals("complete-1", roundTrip(completeResponse).getRequestId());
  }

  @Test
  void maximumChunkFitsWithinSerializedMessageLimit() {
    AuctionMessage chunk =
        AuctionMessage.appendMediaChunk(
            "req-1", "123e4567-e89b-12d3-a456-426614174000", 0,
            new byte[24 * 1024]);

    assertTrue(codec.encode(chunk).getBytes(java.nio.charset.StandardCharsets.UTF_8).length
        < MessageCodec.MAX_MESSAGE_BYTES);
  }

  @Test
  void oversizedSerializedMessagesAreRejected() throws Exception {
    String oversizedJson =
        "{\"version\":1,\"type\":\"START_MEDIA_UPLOAD\",\"requestId\":\"req\","
            + "\"payload\":{\"padding\":\"" + "x".repeat(MessageCodec.MAX_MESSAGE_BYTES)
            + "\"}}";
    JsonObject payload = new JsonObject();
    payload.addProperty("padding", "x".repeat(MessageCodec.MAX_MESSAGE_BYTES));

    assertThrows(IllegalArgumentException.class, () -> codec.encode(
        AuctionMessage.request(MessageType.START_MEDIA_UPLOAD, "req", payload)));
    assertThrows(MessageCodec.MessageTooLargeException.class, () -> codec.decode(oversizedJson));
  }

  @Test
  void messageFactoryRejectsEmptyOrOversizedChunks() {
    assertThrows(
        IllegalArgumentException.class,
        () -> AuctionMessage.appendMediaChunk("req", "upload", 0, new byte[0]));
    assertThrows(
        IllegalArgumentException.class,
        () -> AuctionMessage.appendMediaChunk("req", "upload", 0, new byte[24 * 1024 + 1]));
  }

  private AuctionMessage roundTrip(AuctionMessage message) throws Exception {
    return codec.decode(codec.encode(message));
  }

  private static String requestJson(String requestId) {
    return "{\"version\":1,\"type\":\"LIST_AUCTIONS\",\"requestId\":\""
        + requestId + "\",\"payload\":{}}";
  }
}
