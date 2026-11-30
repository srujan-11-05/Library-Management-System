package com.librarymanagement.auth;

import com.librarymanagement.model.AuthenticatedUser;
import com.librarymanagement.model.UserRole;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionManagerTest {
    @Test
    void sessionStoresRoleAndExpiresAtItsDeadline() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        SessionManager manager = new SessionManager(Duration.ofMinutes(30), clock);
        AuthenticatedUser admin = new AuthenticatedUser(12, "Library Admin", UserRole.ADMIN);

        String sessionId = manager.createSession(admin);

        assertEquals(43, sessionId.length());
        assertEquals(admin, manager.getAuthenticatedUser(sessionId).orElseThrow());
        clock.advance(Duration.ofMinutes(30));
        assertTrue(manager.getAuthenticatedUser(sessionId).isEmpty());
    }

    @Test
    void eachSessionGetsAnUnpredictableDistinctIdentifier() {
        SessionManager manager = new SessionManager(Duration.ofMinutes(30), Clock.systemUTC());
        AuthenticatedUser student = new AuthenticatedUser(22, "Student", UserRole.STUDENT);

        String first = manager.createSession(student);
        String second = manager.createSession(student);

        assertNotEquals(first, second);
        assertFalse(first.isBlank());
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant current) {
            this.current = current;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            if (!ZoneOffset.UTC.equals(zone)) {
                throw new IllegalArgumentException("Only UTC is supported in this test clock.");
            }
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }

        private void advance(Duration duration) {
            current = current.plus(duration);
        }
    }
}
