package com.librarymanagement.model;

public record AuthenticatedUser(long userId, String fullName, UserRole role) {
}
