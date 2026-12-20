package irlquestbook.backend;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

class AuthenticatorTest {
    @Test
    void sixDigitTruncationMatchesRfc6238AndBlocksReplay() {
        byte[] seed = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        assertEquals("287082", Authenticator.code(seed, 1));
        assertEquals("081804", Authenticator.code(seed, 1111111109L / 30));
        assertEquals(1, Authenticator.match(seed, "287082", 2, -1));
        assertEquals(-1, Authenticator.match(seed, "287082", 2, 1));
        assertEquals(-1, Authenticator.match(seed, "287082", 3, -1));
    }

    @Test
    void seedsAreBoundToOneIdentity() {
        var crypto =
                new Authenticator(Base64.getEncoder().encodeToString(Authenticator.random(32)));
        byte[] seed = Authenticator.random(20), cipher = crypto.protect(seed, "one", true);
        assertArrayEquals(seed, crypto.protect(cipher, "one", false));
        assertThrows(IllegalStateException.class, () -> crypto.protect(cipher, "two", false));
    }
}
