/*
 * Adapted from Plasmo Voice (su.plo.voice), licensed under LGPL-3.0.
 * See THIRD-PARTY-NOTICES.md for details.
 */
package com.enn3developer.gtnhvoice.core.encryption.aes;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.jetbrains.annotations.NotNull;

import com.enn3developer.gtnhvoice.core.api.encryption.Encryption;
import com.enn3developer.gtnhvoice.core.api.encryption.EncryptionException;

/**
 * AES-GCM authenticated encryption for the UDP body. GCM (rather than the previous
 * AES/CBC/PKCS5Padding) means every packet is integrity-protected: a tampered or truncated body
 * fails authentication in {@link #decrypt} instead of silently decrypting to garbage, and there is
 * no padding oracle. A fresh random 12-byte nonce is generated per {@link #encrypt} and prepended
 * to the ciphertext, following the same prepend/extract layout the old IV used.
 */
public final class AesEncryption implements Encryption {

    public static final String CIPHER = "AES/GCM/NoPadding";

    private static final int NONCE_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_TAG_BYTES = GCM_TAG_BITS / 8;

    private static final ThreadLocal<Cipher> CIPHER_POOL = ThreadLocal.withInitial(() -> {
        try {
            return Cipher.getInstance(CIPHER);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to create cipher", e);
        }
    });

    private static final ThreadLocal<SecureRandom> RANDOM_POOL = ThreadLocal.withInitial(SecureRandom::new);
    private static final ThreadLocal<byte[]> NONCE_SCRATCH = ThreadLocal.withInitial(() -> new byte[NONCE_LENGTH]);

    private volatile @NotNull SecretKeySpec key;

    public AesEncryption(byte[] keyData) {
        this.key = toAesKey(keyData);
    }

    private static SecretKeySpec toAesKey(byte[] keyData) {
        if (keyData == null || (keyData.length != 16 && keyData.length != 24 && keyData.length != 32)) {
            throw new IllegalArgumentException(
                "AES key must be 16, 24 or 32 bytes, was " + (keyData == null ? "null" : keyData.length));
        }
        return new SecretKeySpec(keyData, "AES");
    }

    @Override
    public byte[] encrypt(byte[] data) throws EncryptionException {
        try {
            byte[] nonce = NONCE_SCRATCH.get();
            RANDOM_POOL.get()
                .nextBytes(nonce);

            byte[] out = new byte[NONCE_LENGTH + data.length + GCM_TAG_BYTES];
            System.arraycopy(nonce, 0, out, 0, NONCE_LENGTH);

            Cipher cipher = CIPHER_POOL.get();
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, nonce));

            int written = cipher.doFinal(data, 0, data.length, out, NONCE_LENGTH);
            if (written == out.length - NONCE_LENGTH) return out;

            byte[] trimmed = new byte[NONCE_LENGTH + written];
            System.arraycopy(out, 0, trimmed, 0, trimmed.length);
            return trimmed;
        } catch (Exception e) {
            throw new EncryptionException("Failed to encrypt data", e);
        }
    }

    @Override
    public byte[] decrypt(byte[] encrypted) throws EncryptionException {
        if (encrypted == null || encrypted.length < NONCE_LENGTH + GCM_TAG_BYTES) {
            throw new EncryptionException("Encrypted payload too short");
        }
        try {
            Cipher cipher = CIPHER_POOL.get();
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, encrypted, 0, NONCE_LENGTH));
            return cipher.doFinal(encrypted, NONCE_LENGTH, encrypted.length - NONCE_LENGTH);
        } catch (Exception e) {
            throw new EncryptionException("Failed to decrypt data", e);
        }
    }

    @Override
    public void updateKeyData(byte[] keyData) {
        this.key = toAesKey(keyData);
    }

    @Override
    public @NotNull SecretKeySpec getKey() {
        return key;
    }

    @Override
    public @NotNull String getName() {
        return CIPHER;
    }
}
