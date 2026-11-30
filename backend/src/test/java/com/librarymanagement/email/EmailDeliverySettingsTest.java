package com.librarymanagement.email;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmailDeliverySettingsTest {
    @Test
    void defaultsToDisabledAndAcceptsExplicitBooleans() {
        assertFalse(EmailDeliverySettings.parse(null));
        assertFalse(EmailDeliverySettings.parse("false"));
        assertTrue(EmailDeliverySettings.parse("true"));
    }

    @Test
    void rejectsUnexpectedValuesInsteadOfSilentlyEnablingDelivery() {
        assertThrows(IllegalArgumentException.class, () -> EmailDeliverySettings.parse("yes"));
    }
}
