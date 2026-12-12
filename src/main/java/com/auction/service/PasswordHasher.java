package com.auction.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Tiện ích băm và xác minh mật khẩu bằng PBKDF2-HMAC-SHA256 chuẩn JDK. */
public final class PasswordHasher {
  private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
  private static final String FORMAT_PREFIX = "pbkdf2_sha256";
  private static final int DEFAULT_ITERATIONS = 120_000;
  private static final int SALT_LENGTH_BYTES = 16;
  private static final int KEY_LENGTH_BITS = 256;
  private static final SecureRandom SECURE_RANDOM = new SecureRandom();

  private PasswordHasher() {}

  /**
   * Băm mật khẩu thô thành chuỗi lưu trữ dạng pbkdf2_sha256$iterations$salt$hash.
   *
   * @param rawPassword mật khẩu thô người dùng nhập
   * @return chuỗi hash đã kèm salt để lưu vào cột password_hash
   */
  public static String hash(String rawPassword) {
    if (rawPassword == null || rawPassword.isEmpty()) {
      throw new IllegalArgumentException("Password must NOT be null or empty.");
    }
    byte[] salt = new byte[SALT_LENGTH_BYTES];
    SECURE_RANDOM.nextBytes(salt);
    byte[] derived
        = pbkdf2(rawPassword.toCharArray(), salt, DEFAULT_ITERATIONS, KEY_LENGTH_BITS);
    return FORMAT_PREFIX
        + "$"
        + DEFAULT_ITERATIONS
        + "$"
        + Base64.getEncoder().encodeToString(salt)
        + "$"
        + Base64.getEncoder().encodeToString(derived);
  }

  /**
   * Xác minh mật khẩu thô có khớp với chuỗi hash PBKDF2 đã lưu hay không.
   *
   * @param rawPassword mật khẩu thô cần kiểm tra
   * @param storedHash chuỗi hash lưu trong cơ sở dữ liệu
   * @return {@code true} nếu mật khẩu khớp, ngược lại trả về {@code false}
   */
  public static boolean verify(String rawPassword, String storedHash) {
    if (rawPassword == null
        || rawPassword.isEmpty()
        || storedHash == null
        || storedHash.isBlank()) {
      return false;
    }

    String[] parts = storedHash.split("\\$");
    if (parts.length != 4 || !FORMAT_PREFIX.equals(parts[0])) {
      return false;
    }

    int iterations;
    byte[] salt;
    byte[] expectedHash;
    try {
      iterations = Integer.parseInt(parts[1]);
      if (iterations <= 0) {
        return false;
      }
      salt = Base64.getDecoder().decode(parts[2]);
      expectedHash = Base64.getDecoder().decode(parts[3]);
    } catch (IllegalArgumentException e) {
      return false;
    }

    if (salt.length == 0 || expectedHash.length == 0) {
      return false;
    }

    byte[] actualHash
        = pbkdf2(rawPassword.toCharArray(), salt, iterations, expectedHash.length * 8);

    return MessageDigest.isEqual(expectedHash, actualHash);
  }

  private static byte[] pbkdf2(char[] password, byte[] salt, int iterations, int keyLengthBits) {
    PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, keyLengthBits);
    try {
      SecretKeyFactory factory = SecretKeyFactory.getInstance(ALGORITHM);
      return factory.generateSecret(spec).getEncoded();
    } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
      throw new IllegalStateException("Unable to derive PBKDF2 password hash", e);
    } finally {
      spec.clearPassword();
    }
  }
}
