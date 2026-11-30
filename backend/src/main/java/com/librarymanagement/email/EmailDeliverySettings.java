package com.librarymanagement.email;

public final class EmailDeliverySettings {
    private EmailDeliverySettings() {
    }

    public static boolean isEnabled() {
        return parse(System.getenv("EMAIL_DELIVERY_ENABLED"));
    }

    static boolean parse(String value) {
        if (value == null || value.isBlank() || "false".equalsIgnoreCase(value.trim())) {
            return false;
        }
        if ("true".equalsIgnoreCase(value.trim())) {
            return true;
        }
        throw new IllegalArgumentException("EMAIL_DELIVERY_ENABLED must be true or false.");
    }
}
