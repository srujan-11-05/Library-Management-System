package com.librarymanagement.auth;

import com.librarymanagement.dao.AdminDAO;
import com.librarymanagement.dao.StudentDAO;
import com.librarymanagement.model.AccountCredentials;
import com.librarymanagement.model.AuthenticatedUser;
import com.librarymanagement.model.UserRole;

import java.sql.SQLException;
import java.util.Optional;

public final class AuthenticationService {
    private final AccountLookup adminAccounts;
    private final AccountLookup studentAccounts;

    public AuthenticationService() {
        this(new AdminDAO()::findByIdentifier, new StudentDAO()::findByIdentifier);
    }

    AuthenticationService(AccountLookup adminAccounts, AccountLookup studentAccounts) {
        this.adminAccounts = adminAccounts;
        this.studentAccounts = studentAccounts;
    }

    public Optional<AuthenticatedUser> authenticate(
            UserRole role,
            String identifier,
            char[] password
    ) throws SQLException {
        if (role == null || identifier == null || identifier.isBlank()
                || identifier.length() > 254 || password == null
                || password.length == 0 || password.length > 1024) {
            return Optional.empty();
        }

        Optional<AccountCredentials> account = switch (role) {
            case ADMIN -> adminAccounts.findByIdentifier(identifier.strip());
            case STUDENT -> studentAccounts.findByIdentifier(identifier.strip());
        };

        if (account.isEmpty()) {
            return Optional.empty();
        }

        AccountCredentials credentials = account.get();
        boolean passwordMatches = PasswordUtil.verifyPassword(password, credentials.passwordHash());
        if (!passwordMatches || !credentials.active()) {
            return Optional.empty();
        }

        return Optional.of(new AuthenticatedUser(credentials.userId(), credentials.fullName(), role));
    }

    @FunctionalInterface
    interface AccountLookup {
        Optional<AccountCredentials> findByIdentifier(String identifier) throws SQLException;
    }
}
