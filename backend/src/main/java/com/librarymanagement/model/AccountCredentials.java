package com.librarymanagement.model;

public record AccountCredentials(
        long userId,
        String fullName,
        String passwordHash,
        boolean active
) {
}
