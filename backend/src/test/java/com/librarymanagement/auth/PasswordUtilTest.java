package com.librarymanagement.auth;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordUtilTest {
    @Test
    void hashesUseDifferentSaltsAndVerifyOnlyTheMatchingPassword() {
        char[] password = UUID.randomUUID().toString().toCharArray();
        char[] incorrectPassword = UUID.randomUUID().toString().toCharArray();

        String firstHash = PasswordUtil.hashPassword(password);
        String secondHash = PasswordUtil.hashPassword(password);

        assertNotEquals(firstHash, secondHash);
        assertTrue(PasswordUtil.verifyPassword(password, firstHash));
        assertTrue(PasswordUtil.verifyPassword(password, secondHash));
        assertFalse(PasswordUtil.verifyPassword(incorrectPassword, firstHash));
    }

    @Test
    void rejectsMalformedHashesAndEmptyPasswords() {
        assertFalse(PasswordUtil.verifyPassword(
                UUID.randomUUID().toString().toCharArray(), "not-a-password-hash"
        ));
        assertFalse(PasswordUtil.verifyPassword(new char[0], "pbkdf2-sha256$600000$bad$bad"));
    }
}
