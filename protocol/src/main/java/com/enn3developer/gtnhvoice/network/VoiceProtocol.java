package com.enn3developer.gtnhvoice.network;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.UUID;

import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Shared protocol constants and ephemeral X25519 + HKDF-SHA256 key-exchange helpers. */
public final class VoiceProtocol {

    public static final String CHANNEL = "gtnhvoice";
    public static final byte PROTOCOL_VERSION = 7;

    public static final byte REASON_VERSION_MISMATCH = 0;
    public static final byte REASON_HANDSHAKE_FAILED = 1;

    public static final int X25519_PUBLIC_KEY_LENGTH = 32;
    private static final int AES_KEY_LENGTH_BYTES = 32;

    private static final byte[] HKDF_SALT = "gtnh-voice x25519 v4 salt".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] HKDF_INFO = "gtnh-voice udp aes-256-gcm key v4".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] X25519_SPKI_PREFIX = { 0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x03,
        0x21, 0x00 };
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private VoiceProtocol() {}

    public static KeyPair generateEphemeralKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("XDH");
            generator.initialize(NamedParameterSpec.X25519);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("X25519 (XDH) not available", e);
        }
    }

    public static byte[] encodePublicKey(PublicKey key) {
        byte[] spki = key.getEncoded();
        if (spki.length != X25519_SPKI_PREFIX.length + X25519_PUBLIC_KEY_LENGTH) {
            throw new IllegalStateException("Unexpected X25519 SubjectPublicKeyInfo length " + spki.length);
        }
        return Arrays.copyOfRange(spki, spki.length - X25519_PUBLIC_KEY_LENGTH, spki.length);
    }

    public static PublicKey decodePublicKey(byte[] raw) {
        if (raw == null || raw.length != X25519_PUBLIC_KEY_LENGTH) {
            throw new IllegalArgumentException(
                "X25519 public key must be " + X25519_PUBLIC_KEY_LENGTH + " bytes");
        }

        byte[] spki = new byte[X25519_SPKI_PREFIX.length + X25519_PUBLIC_KEY_LENGTH];
        System.arraycopy(X25519_SPKI_PREFIX, 0, spki, 0, X25519_SPKI_PREFIX.length);
        System.arraycopy(raw, 0, spki, X25519_SPKI_PREFIX.length, X25519_PUBLIC_KEY_LENGTH);

        try {
            return KeyFactory.getInstance("XDH")
                .generatePublic(new X509EncodedKeySpec(spki));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("Invalid X25519 public key", e);
        }
    }

    public static byte[] computeSharedSecret(PrivateKey privateKey, PublicKey peerPublicKey) {
        try {
            KeyAgreement agreement = KeyAgreement.getInstance("XDH");
            agreement.init(privateKey);
            agreement.doPhase(peerPublicKey, true);
            byte[] sharedSecret = agreement.generateSecret();
            if (isAllZero(sharedSecret)) {
                throw new IllegalStateException("X25519 shared secret is all-zero (low-order public key)");
            }
            return sharedSecret;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("X25519 key agreement failed", e);
        }
    }

    private static boolean isAllZero(byte[] data) {
        int acc = 0;
        for (byte b : data) acc |= b;
        return acc == 0;
    }

    public static byte[] deriveKey(byte[] sharedSecret) {
        byte[] prk = hkdfExtract(HKDF_SALT, sharedSecret);
        return hkdfExpand(prk, HKDF_INFO, AES_KEY_LENGTH_BYTES);
    }

    private static byte[] hkdfExtract(byte[] salt, byte[] ikm) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            byte[] keyBytes = salt.length == 0 ? new byte[mac.getMacLength()] : salt;
            mac.init(new SecretKeySpec(keyBytes, "HmacSHA256"));
            return mac.doFinal(ikm);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 not available", e);
        }
    }

    private static byte[] hkdfExpand(byte[] prk, byte[] info, int length) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));

            int hashLen = mac.getMacLength();
            int blocks = (length + hashLen - 1) / hashLen;
            if (blocks > 255) throw new IllegalArgumentException("HKDF output too long");

            byte[] okm = new byte[length];
            byte[] previous = new byte[0];
            int copied = 0;
            for (int counter = 1; counter <= blocks; counter++) {
                mac.reset();
                mac.update(previous);
                mac.update(info);
                mac.update((byte) counter);
                previous = mac.doFinal();

                int toCopy = Math.min(hashLen, length - copied);
                System.arraycopy(previous, 0, okm, copied, toCopy);
                copied += toCopy;
            }
            return okm;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 not available", e);
        }
    }

    public static String abbreviateSessionId(UUID sessionId) {
        String s = sessionId.toString();
        return s.substring(0, Math.min(8, s.length()));
    }

    public static String fingerprintKey(byte[] key) {
        byte[] hash;
        try {
            hash = MessageDigest.getInstance("SHA-256")
                .digest(key);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
        int len = Math.min(4, hash.length);
        char[] out = new char[len * 2];
        for (int i = 0; i < len; i++) {
            int v = hash[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }
}
