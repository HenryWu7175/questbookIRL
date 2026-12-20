package irlquestbook.backend;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.zxing.*;
import com.google.zxing.qrcode.QRCodeWriter;

import org.apache.commons.codec.binary.Base32;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.security.*;
import java.util.*;

import javax.crypto.*;
import javax.crypto.spec.*;
import javax.imageio.ImageIO;

/** Google Authenticator compatible RFC 6238, with per-record authenticated encryption. */
@Component
final class Authenticator {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final byte[] key;

    Authenticator(@Value("${QUESTBOOK_TOTP_KEY:}") String encoded) {
        key = Base64.getDecoder().decode(encoded);
        if (key.length != 0 && key.length != 32)
            throw new IllegalArgumentException("Expected a 256-bit TOTP key");
    }

    boolean enabled() {
        return key.length == 32;
    }

    static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String digest(String text) {
        try {
            return encode(MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Bind the seed to the exact issuer, subject and enrollment state. */
    byte[] protect(byte[] input, String context, boolean encrypt) {
        try {
            byte[] iv = encrypt ? random(12) : Arrays.copyOf(input, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(
                    encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, iv));
            cipher.updateAAD(context.getBytes(UTF_8));
            if (!encrypt) return cipher.doFinal(input, 12, input.length - 12);
            byte[] ciphertext = cipher.doFinal(input);
            return ByteBuffer.allocate(iv.length + ciphertext.length)
                    .put(iv)
                    .put(ciphertext)
                    .array();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Authenticator key unavailable", ex);
        }
    }

    static String code(byte[] seed, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(seed, "HmacSHA1"));
            byte[] data = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = data[data.length - 1] & 15;
            int value = ByteBuffer.wrap(data, offset, 4).getInt() & 0x7fffffff;
            return String.format(Locale.ROOT, "%06d", value % 1000000);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Accept one adjacent 30-second interval of clock skew, never a consumed interval. */
    static long match(byte[] seed, String supplied, long step, long last) {
        if (supplied == null || !supplied.matches("[0-9]{6}")) return -1;
        for (long n = step + 1; n >= step - 1 && n > last; n--)
            if (MessageDigest.isEqual(code(seed, n).getBytes(UTF_8), supplied.getBytes(UTF_8)))
                return n;
        return -1;
    }

    /** Generate the QR code locally so no third-party image service ever sees the seed. */
    static Map<String, String> enrollment(byte[] seed, String email) {
        String secret = new Base32().encodeToString(seed);
        String uri =
                "otpauth://totp/QuestBook:"
                        + URLEncoder.encode(email, UTF_8).replace("+", "%20")
                        + "?issuer=QuestBook&secret="
                        + secret
                        + "&digits=6&period=30&algorithm=SHA1";
        try {
            var matrix = new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 288, 288);
            var image =
                    new BufferedImage(
                            matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < matrix.getHeight(); y++)
                for (int x = 0; x < matrix.getWidth(); x++)
                    image.setRGB(x, y, matrix.get(x, y) ? 0 : 0xffffff);
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(image, "png", bytes);
            return Map.of(
                    "key",
                    secret,
                    "qr",
                    "data:image/png;base64,"
                            + Base64.getEncoder().encodeToString(bytes.toByteArray()));
        } catch (WriterException | IOException ex) {
            throw new IllegalStateException("Could not generate enrollment image");
        }
    }
}
