package service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.service.PasswordHasher;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link PasswordHasher}. */
class PasswordHasherTest {

  @Test
  void hashShouldReturnFormattedHash() {
    String rawPassword = "Auction@2026";

    String hashedPassword = PasswordHasher.hash(rawPassword);

    assertNotNull(hashedPassword);
    String[] parts = hashedPassword.split("\\$", -1);
    assertTrue(parts.length == 4, "Hash must contain 4 parts");
    assertTrue(parts[0].equals("pbkdf2_sha256"), "Hash must use the expected format prefix");
    assertFalse(parts[1].isBlank(), "Iteration count must not be blank");
    assertFalse(parts[2].isBlank(), "Salt must not be blank");
    assertFalse(parts[3].isBlank(), "Derived hash must not be blank");
  }

  @Test
  void verifyShouldReturnTrueForCorrectPassword() {
    String rawPassword = "Auction@2026";
    String storedHash = PasswordHasher.hash(rawPassword);

    assertTrue(PasswordHasher.verify(rawPassword, storedHash));
  }

  @Test
  void verifyShouldReturnFalseForIncorrectPassword() {
    String storedHash = PasswordHasher.hash("Auction@2026");

    assertFalse(PasswordHasher.verify("WrongPassword", storedHash));
  }

  @Test
  void hashingSamePasswordTwiceShouldGenerateDifferentHashes() {
    String rawPassword = "Auction@2026";

    String firstHash = PasswordHasher.hash(rawPassword);
    String secondHash = PasswordHasher.hash(rawPassword);

    assertNotEquals(firstHash, secondHash,
        "Each hash should use a newly generated random salt");
    assertTrue(PasswordHasher.verify(rawPassword, firstHash));
    assertTrue(PasswordHasher.verify(rawPassword, secondHash));
  }

  @Test
  void verifyShouldReturnFalseForMalformedStoredHash() {
    assertFalse(PasswordHasher.verify("Auction@2026", "not-a-valid-hash"));
    assertFalse(PasswordHasher.verify("Auction@2026", "pbkdf2_sha256$abc$salt$hash"));
    assertFalse(PasswordHasher.verify("Auction@2026", "pbkdf2_sha256$120000$$hash"));
    assertFalse(PasswordHasher.verify("Auction@2026", ""));
    assertFalse(PasswordHasher.verify("Auction@2026", null));
  }
}