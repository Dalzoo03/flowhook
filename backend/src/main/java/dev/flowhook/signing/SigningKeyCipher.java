package dev.flowhook.signing;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class SigningKeyCipher {
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public SigningKeyCipher(byte[] protectionKey) {
        if (protectionKey == null || protectionKey.length != 32) {
            throw new IllegalArgumentException("Protection key must contain 32 bytes");
        }
        key = new SecretKeySpec(protectionKey, "AES");
    }

    public EncryptedKey encrypt(byte[] signingKey, String aad) {
        if (signingKey == null || signingKey.length != 32) {
            throw new IllegalArgumentException("Signing key must contain 32 bytes");
        }
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        return new EncryptedKey(nonce, crypt(Cipher.ENCRYPT_MODE, nonce, signingKey, aad));
    }

    public byte[] decrypt(EncryptedKey encrypted, String aad) {
        if (encrypted == null) throw new IllegalArgumentException("Encrypted key required");
        return crypt(Cipher.DECRYPT_MODE, encrypted.nonce(), encrypted.ciphertext(), aad);
    }

    private byte[] crypt(int mode, byte[] nonce, byte[] input, String aad) {
        if (aad == null || aad.isBlank()) throw new IllegalArgumentException("Key context required");
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (javax.crypto.AEADBadTagException invalid) {
            throw new IllegalArgumentException("Signing key authentication failed");
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("AES-GCM operation unavailable");
        }
    }

    public record EncryptedKey(byte[] nonce, byte[] ciphertext) {
        public EncryptedKey {
            if (nonce == null || nonce.length != 12 || ciphertext == null || ciphertext.length != 48) {
                throw new IllegalArgumentException("Invalid encrypted signing key");
            }
            nonce = nonce.clone();
            ciphertext = ciphertext.clone();
        }
        @Override public byte[] nonce() { return nonce.clone(); }
        @Override public byte[] ciphertext() { return ciphertext.clone(); }
        @Override public String toString() { return "EncryptedKey[redacted]"; }
    }
}
