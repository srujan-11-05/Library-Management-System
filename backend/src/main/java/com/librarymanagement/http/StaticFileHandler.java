package com.librarymanagement.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

public final class StaticFileHandler implements HttpHandler {
    private static final Map<String, String> CONTENT_TYPES = Map.of(
            ".html", "text/html; charset=utf-8",
            ".css", "text/css; charset=utf-8",
            ".js", "text/javascript; charset=utf-8",
            ".json", "application/manifest+json; charset=utf-8",
            ".svg", "image/svg+xml",
            ".png", "image/png",
            ".jpg", "image/jpeg",
            ".jpeg", "image/jpeg",
            ".webp", "image/webp",
            ".ico", "image/x-icon"
    );

    private final Path frontendRoot;

    public StaticFileHandler(Path frontendRoot) throws IOException {
        this.frontendRoot = frontendRoot.toRealPath();
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        HttpResponses.setSecurityHeaders(exchange);
        if (!"GET".equals(exchange.getRequestMethod()) && !"HEAD".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "GET, HEAD");
            HttpResponses.sendText(exchange, 405, "Method not allowed.");
            return;
        }

        String requestPath = exchange.getRequestURI().getPath();
        if ("/dashboard/admin.html".equals(requestPath) || "/dashboard/student.html".equals(requestPath)) {
            HttpResponses.sendText(exchange, 404, "Page not found.");
            return;
        }

        Path requestedFile = resolveRequestPath(requestPath);
        if (requestedFile == null || !Files.isRegularFile(requestedFile)) {
            HttpResponses.sendText(exchange, 404, "Page not found.");
            return;
        }

        String fileName = requestedFile.getFileName().toString();
        int extensionStart = fileName.lastIndexOf('.');
        String extension = extensionStart < 0 ? "" : fileName.substring(extensionStart).toLowerCase();
        String contentType = CONTENT_TYPES.get(extension);
        if (contentType == null) {
            HttpResponses.sendText(exchange, 404, "File type is not available.");
            return;
        }

        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", extension.equals(".html") ? "no-store" : "no-cache");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        if ("/sw.js".equals(requestPath)) {
            exchange.getResponseHeaders().set("Service-Worker-Allowed", "/");
        }
        if ("HEAD".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            return;
        }
        HttpResponses.sendBody(exchange, 200, Files.readAllBytes(requestedFile));
    }

    private Path resolveRequestPath(String requestPath) {
        String relativePath = switch (requestPath) {
            case "/" -> "index.html";
            case "/pwa.js" -> "js/pwa.js";
            default -> requestPath.substring(1);
        };
        Path candidate = frontendRoot.resolve(relativePath).normalize();
        if (!candidate.startsWith(frontendRoot)) {
            return null;
        }

        if (Files.isDirectory(candidate)) {
            candidate = candidate.resolve("index.html").normalize();
        }
        return candidate.startsWith(frontendRoot) ? candidate : null;
    }
}
