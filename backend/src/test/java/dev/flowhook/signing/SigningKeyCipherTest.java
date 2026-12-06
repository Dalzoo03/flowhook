package dev.flowhook.signing;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SigningKeyCipherTest {
    private final byte[] key = new byte[32];
    private final String aad = "flowhook:endpoint-key:v1:1:1:key:master";

    @Test void roundTripUsesFreshNonceAndDefensiveCopies() {
        byte[] protection = new byte[32];
        var cipher = new SigningKeyCipher(protection);
        protection[0] = 1;
        byte[] plain = new byte[32];
        Arrays.fill(plain, (byte) 7);
        var encrypted = cipher.encrypt(plain, aad);
        assertArrayEquals(plain, cipher.decrypt(encrypted, aad));
        assertEquals(12, encrypted.nonce().length);
        assertEquals(48, encrypted.ciphertext().length);
        assertFalse(Arrays.equals(encrypted.nonce(), cipher.encrypt(plain, aad).nonce()));
        encrypted.nonce()[0] ^= 1;
        encrypted.ciphertext()[0] ^= 1;
        assertArrayEquals(plain, new SigningKeyCipher(key).decrypt(encrypted, aad));
        byte[] nonce = encrypted.nonce(), bytes = encrypted.ciphertext();
        var copy = new SigningKeyCipher.EncryptedKey(nonce, bytes);
        nonce[0] ^= 1; bytes[0] ^= 1;
        assertArrayEquals(plain, cipher.decrypt(copy, aad));
        assertFalse(copy.toString().contains(Arrays.toString(bytes)));
    }

    @Test void rejectsTamperingWrongKeyAndWrongAad() {
        var cipher = new SigningKeyCipher(key);
        var encrypted = cipher.encrypt(key, aad);
        for (int index : new int[]{0, 47}) {
            byte[] bytes = encrypted.ciphertext(); bytes[index] ^= 1;
            assertThrows(IllegalArgumentException.class, () -> cipher.decrypt(
                    new SigningKeyCipher.EncryptedKey(encrypted.nonce(), bytes), aad));
        }
        byte[] nonce = encrypted.nonce(); nonce[0] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> cipher.decrypt(
                new SigningKeyCipher.EncryptedKey(nonce, encrypted.ciphertext()), aad));
        assertThrows(IllegalArgumentException.class, () -> cipher.decrypt(encrypted, aad + "other"));
        byte[] other = key.clone(); other[0] = 1;
        assertThrows(IllegalArgumentException.class, () -> new SigningKeyCipher(other).decrypt(encrypted, aad));
    }

    @Test void rejectsInvalidInput() {
        assertThrows(IllegalArgumentException.class, () -> new SigningKeyCipher(null));
        assertThrows(IllegalArgumentException.class, () -> new SigningKeyCipher(new byte[16]));
        var cipher = new SigningKeyCipher(key);
        assertThrows(IllegalArgumentException.class, () -> cipher.encrypt(null, aad));
        assertThrows(IllegalArgumentException.class, () -> cipher.encrypt(new byte[31], aad));
        assertThrows(IllegalArgumentException.class, () -> cipher.encrypt(key, ""));
        assertThrows(IllegalArgumentException.class, () -> cipher.encrypt(key, null));
        assertThrows(IllegalArgumentException.class, () -> cipher.decrypt(null, aad));
        assertThrows(IllegalArgumentException.class, () -> new SigningKeyCipher.EncryptedKey(new byte[11], new byte[48]));
        assertThrows(IllegalArgumentException.class, () -> new SigningKeyCipher.EncryptedKey(new byte[12], new byte[47]));
        assertThrows(IllegalArgumentException.class, () -> new SigningKeyCipher.EncryptedKey(null, null));
    }
}
