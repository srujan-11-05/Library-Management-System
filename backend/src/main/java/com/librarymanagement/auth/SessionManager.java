package com.librarymanagement.auth;

import com.librarymanagement.model.AuthenticatedUser;
import com.sun.net.httpserver.HttpExchange;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class SessionManager {
    public static final String COOKIE_NAME = "LMS_SESSION";
    private static final Duration DEFAULT_LIFETIME = Duration.ofMinutes(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Duration lifetime;
    private final Clock clock;
    private final boolean secureCookie;

    public SessionManager() {
        this(DEFAULT_LIFETIME, Clock.systemUTC());
    }

    SessionManager(Duration lifetime, Clock clock) {
        if (lifetime == null || lifetime.isZero() || lifetime.isNegative()) {
            throw new IllegalArgumentException("Session lifetime must be positive.");
        }
        if (clock == null) {
            throw new IllegalArgumentException("Session clock is required.");
        }

        this.lifetime = lifetime;
        this.clock = clock;
        this.secureCookie = Boolean.parseBoolean(System.getenv("COOKIE_SECURE"));
    }

    public String createSession(AuthenticatedUser user) {
        if (user == null) {
            throw new IllegalArgumentException("Authenticated user is required.");
        }

        purgeExpiredSessions();
        byte[] randomId = new byte[32];
        RANDOM.nextBytes(randomId);
        String sessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(randomId);
        sessions.put(sessionId, new Session(user, clock.instant().plus(lifetime)));
        return sessionId;
    }

    public Optional<AuthenticatedUser> getAuthenticatedUser(HttpExchange exchange) {
        return getAuthenticatedUser(readSessionId(exchange));
    }

    Optional<AuthenticatedUser> getAuthenticatedUser(String sessionId) {
        if (sessionId == null) {
            return Optional.empty();
        }

        Session session = sessions.get(sessionId);
        if (session == null) {
            return Optional.empty();
        }

        if (!clock.instant().isBefore(session.expiresAt())) {
            sessions.remove(sessionId, session);
            return Optional.empty();
        }

        return Optional.of(session.user());
    }

    public void addSessionCookie(HttpExchange exchange, String sessionId) {
        long maxAge = Math.max(1, lifetime.toSeconds());
        exchange.getResponseHeaders().add(
                "Set-Cookie",
                cookieValue(sessionId, maxAge)
        );
    }

    public void invalidateSession(HttpExchange exchange) {
        String sessionId = readSessionId(exchange);
        if (sessionId != null) {
            sessions.remove(sessionId);
        }
        exchange.getResponseHeaders().add(
                "Set-Cookie",
                cookieValue("", 0) + "; Expires=Thu, 01 Jan 1970 00:00:00 GMT"
        );
    }

    private String readSessionId(HttpExchange exchange) {
        for (String cookieHeader : exchange.getRequestHeaders().getOrDefault("Cookie", java.util.List.of())) {
            for (String cookie : cookieHeader.split(";")) {
                String[] parts = cookie.trim().split("=", 2);
                if (parts.length == 2 && COOKIE_NAME.equals(parts[0])) {
                    return parts[1];
                }
            }
        }
        return null;
    }

    private String cookieValue(String value, long maxAge) {
        String cookie = COOKIE_NAME + "=" + value
                + "; Path=/; HttpOnly; SameSite=Strict; Max-Age=" + maxAge;
        return secureCookie ? cookie + "; Secure" : cookie;
    }

    private void purgeExpiredSessions() {
        Instant now = clock.instant();
        sessions.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
    }

    private record Session(AuthenticatedUser user, Instant expiresAt) {
    }
}
