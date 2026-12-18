package com.auction.network;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Bộ ghi luồng đầu ra an toàn đa luồng, mã hóa và gửi bản tin đấu giá qua kết nối TCP.
 */
public class ConnectionWriter implements AutoCloseable {
  private final BufferedWriter writer;
  private final MessageCodec codec;
  private final Object writeLock = new Object();
  private volatile boolean closed = false;

  /**
   * Khởi tạo bộ ghi kết nối với luồng đầu ra UTF-8 và bộ mã hóa bản tin.
   *
   * @param outputStream luồng đầu ra của kết nối socket
   * @param codec bộ mã hóa bản tin sang chuỗi JSON
   */
  public ConnectionWriter(OutputStream outputStream, MessageCodec codec) {
    Objects.requireNonNull(outputStream, "outputStream must be non-null.");
    this.codec = Objects.requireNonNull(codec, "codec must be non-null.");
    this.writer = new BufferedWriter(
        new OutputStreamWriter(outputStream, StandardCharsets.UTF_8));
  }

  /**
   * Mã hóa và gửi một bản tin đấu giá kết thúc bằng ký tự xuống dòng qua luồng đầu ra.
   *
   * @param message bản tin cần gửi tới đầu bên kia của kết nối
   * @throws IOException nếu bộ ghi đã đóng hoặc xảy ra lỗi trong quá trình ghi dữ liệu
   */
  public void send(AuctionMessage message) throws IOException {
    String json;
    try {
      json = codec.encode(message);
    } catch (IllegalArgumentException oversizedMessage) {
      throw new IOException("Serialized message exceeds maximum size.", oversizedMessage);
    }
    synchronized (writeLock) {
      if (closed) {
        throw new IOException("ConnectionWriter is closed!");
      }
      writer.write(json);
      writer.write('\n');
      writer.flush();
    }
  }

  public boolean isClosed() {
    return closed;
  }

  @Override
  public void close() throws IOException {
    synchronized (writeLock) {
      if (closed) {
        return;
      }
      closed = true;
      writer.close();
    }
  }
}