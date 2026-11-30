package com.librarymanagement.auth;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

public final class PasswordUtil {
    private static final String HASH_ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final String HASH_PREFIX = "pbkdf2-sha256";
    private static final int ITERATIONS = 600_000;
    private static final int MINIMUM_ITERATIONS = 100_000;
    private static final int MAXIMUM_ITERATIONS = 1_000_000;
    private static final int SALT_LENGTH = 16;
    private static final int HASH_LENGTH = 32;
    private static final int MAXIMUM_PASSWORD_LENGTH = 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordUtil() {
    }

    public static String hashPassword(char[] password) {
        validatePassword(password);
        byte[] salt = new byte[SALT_LENGTH];
        RANDOM.nextBytes(salt);

        byte[] derivedKey = deriveKey(password, salt, ITERATIONS);
        try {
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            return HASH_PREFIX + "$" + ITERATIONS + "$"
                    + encoder.encodeToString(salt) + "$"
                    + encoder.encodeToString(derivedKey);
        } finally {
            Arrays.fill(salt, (byte) 0);
            Arrays.fill(derivedKey, (byte) 0);
        }
    }

    public static boolean verifyPassword(char[] password, String encodedHash) {
        if (password == null || password.length == 0
                || password.length > MAXIMUM_PASSWORD_LENGTH
                || encodedHash == null) {
            return false;
        }

        String[] parts = encodedHash.split("\\$", -1);
        if (parts.length != 4 || !HASH_PREFIX.equals(parts[0])) {
            return false;
        }

        try {
            int iterations = Integer.parseInt(parts[1]);
            if (iterations < MINIMUM_ITERATIONS || iterations > MAXIMUM_ITERATIONS) {
                return false;
            }

            Base64.Decoder decoder = Base64.getUrlDecoder();
            byte[] salt = decoder.decode(parts[2]);
            byte[] expectedHash = decoder.decode(parts[3]);
            if (salt.length != SALT_LENGTH || expectedHash.length != HASH_LENGTH) {
                Arrays.fill(salt, (byte) 0);
                Arrays.fill(expectedHash, (byte) 0);
                return false;
            }

            byte[] actualHash = deriveKey(password, salt, iterations);
            try {
                return MessageDigest.isEqual(expectedHash, actualHash);
            } finally {
                Arrays.fill(salt, (byte) 0);
                Arrays.fill(expectedHash, (byte) 0);
                Arrays.fill(actualHash, (byte) 0);
            }
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static void validatePassword(char[] password) {
        if (password == null || password.length == 0 || password.length > MAXIMUM_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("Password length must be between 1 and 1024 characters.");
        }
    }

    private static byte[] deriveKey(char[] password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, HASH_LENGTH * 8);
        try {
            return SecretKeyFactory.getInstance(HASH_ALGORITHM).generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("PBKDF2 password hashing is unavailable in this Java runtime.", exception);
        } finally {
            spec.clearPassword();
        }
    }
}
