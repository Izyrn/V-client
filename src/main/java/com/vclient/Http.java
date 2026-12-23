package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

/** Small HTTP helpers: JSON GET/POST and verified file downloads. */
final class Http {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String USER_AGENT = "VYRAN-Launcher/1.0";
    private static final HttpClient CLIENT = PlatformTls.httpClientBuilder(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private Http() {}

    static JsonNode getJson(String url) throws IOException, InterruptedException {
        return getJson(url, null);
    }

    static JsonNode getJson(String url, String bearer) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", USER_AGENT).header("Accept", "application/json");
        if (bearer != null && !bearer.isBlank()) request.header("Authorization", "Bearer " + bearer);
        return send(request.GET().build());
    }

    static JsonNode postJson(String url, JsonNode body) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", USER_AGENT).header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build());
    }

    static JsonNode postForm(String url, String body) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", USER_AGENT).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build());
    }

    private static JsonNode send(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        JsonNode body = response.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(response.body());
        if (response.statusCode() >= 400) throw new HttpError(response.statusCode(), body);
        return body;
    }

    /** Downloads to {@code target} unless it already exists with the right SHA-1 (or any content when sha1 is empty). */
    static void download(String url, Path target, String sha1) throws IOException, InterruptedException {
        if (Files.isRegularFile(target) && (sha1 == null || sha1.isEmpty() || sha1.equalsIgnoreCase(sha1(target)))) return;
        Files.createDirectories(target.getParent());
        Path part = target.resolveSibling(target.getFileName() + ".part");
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                HttpResponse<InputStream> response = CLIENT.send(HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofMinutes(5)).header("User-Agent", USER_AGENT).GET().build(),
                        HttpResponse.BodyHandlers.ofInputStream());
                if (response.statusCode() >= 400) {
                    response.body().close();
                    throw new IOException("HTTP " + response.statusCode() + " for " + url);
                }
                try (InputStream in = response.body()) {
                    Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
                }
                if (sha1 != null && !sha1.isEmpty() && !sha1.equalsIgnoreCase(sha1(part))) {
                    throw new IOException("Checksum mismatch for " + url);
                }
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (IOException e) {
                last = e;
            }
        }
        Files.deleteIfExists(part);
        throw last;
    }

    static String sha1(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] buffer = new byte[65536];
            for (int read; (read = in.read(buffer)) > 0; ) digest.update(buffer, 0, read);
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static final class HttpError extends IOException {
        final int status;
        final JsonNode body;

        HttpError(int status, JsonNode body) {
            super("HTTP " + status + ": " + body.path("error_description").asText(
                    body.path("errorMessage").asText(body.path("error").asText(body.toString()))));
            this.status = status;
            this.body = body;
        }

        String code() {
            return body.path("error").asText("");
        }
    }
}
