package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A signed-in account. {@code kind} is "microsoft", "elyby" or "offline".
 * Ely.by accounts launch through authlib-injector so servers and skins use Ely.by.
 */
record Account(String kind, String name, String uuid, String accessToken, String refreshToken,
               String clientToken, String xuid) {
    static final String MICROSOFT = "microsoft";
    static final String ELY_BY = "elyby";
    static final String OFFLINE = "offline";

    private static final String CLIENT_ID = "00000000402b5328";
    private static final String DEVICE_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode";
    private static final String TOKEN_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
    private static final String SCOPE = "XboxLive.signin offline_access";
    private static final String ELY_AUTH = "https://authserver.ely.by/auth/";

    boolean microsoft() { return MICROSOFT.equals(kind); }

    boolean elyBy() { return ELY_BY.equals(kind); }

    /** The user_type Minecraft expects: msa for Microsoft, mojang for Yggdrasil servers like Ely.by. */
    String userType() {
        return microsoft() ? "msa" : elyBy() ? "mojang" : "legacy";
    }

    String label() {
        return name + (elyBy() ? " (Ely.by)" : microsoft() ? "" : " (offline)");
    }

    static Account offline(String name) {
        UUID id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        return new Account(OFFLINE, name, id.toString().replace("-", ""), "0", "", "", "");
    }

    // ------------------------------------------------------------------ Ely.by

    /**
     * Ely.by sign-in with username (or e-mail) and password. Accounts with two-factor auth add the code
     * after a colon: {@code password:123456}.
     */
    static Account elyBy(String username, String password) throws IOException, InterruptedException {
        if (username.isBlank() || password.isBlank()) throw new IOException("Enter your Ely.by username and password.");
        String clientToken = UUID.randomUUID().toString();
        ObjectNode body = Http.JSON.createObjectNode();
        body.putObject("agent").put("name", "Minecraft").put("version", 1);
        body.put("username", username.strip()).put("password", password)
                .put("clientToken", clientToken).put("requestUser", true);
        try {
            return elyAccount(Http.postJson(ELY_AUTH + "authenticate", body), clientToken);
        } catch (Http.HttpError e) {
            throw new IOException(elyError(e), e);
        }
    }

    private static Account elyAccount(JsonNode response, String clientToken) throws IOException {
        JsonNode profile = response.path("selectedProfile");
        String token = response.path("accessToken").asText("");
        if (token.isEmpty() || profile.path("id").asText("").isEmpty()) {
            throw new IOException("Ely.by did not return a game profile for this account.");
        }
        return new Account(ELY_BY, profile.path("name").asText(), profile.path("id").asText().replace("-", ""),
                token, "", response.path("clientToken").asText(clientToken), "");
    }

    private static String elyError(Http.HttpError e) {
        String message = e.body.path("errorMessage").asText("");
        if (message.toLowerCase().contains("two factor")) {
            return "This Ely.by account uses two-factor auth. Type your password, a colon, then the code: password:123456";
        }
        if (message.toLowerCase().contains("invalid credentials")) return "Wrong Ely.by username or password.";
        return message.isEmpty() ? e.getMessage() : "Ely.by: " + message;
    }

    // ------------------------------------------------------------------ Microsoft

    record DeviceCode(String code, String url) {}

    /** Microsoft device-code sign-in. Blocks until the user finishes in the browser; call off the UI thread. */
    static Account signIn(Consumer<DeviceCode> onCode) throws IOException, InterruptedException {
        JsonNode device = Http.postForm(DEVICE_URL, form("client_id", CLIENT_ID, "scope", SCOPE));
        onCode.accept(new DeviceCode(device.path("user_code").asText(),
                device.path("verification_uri").asText("https://microsoft.com/devicelogin")));
        int interval = Math.max(5, device.path("interval").asInt(5));
        long deadline = System.nanoTime() + Duration.ofSeconds(device.path("expires_in").asLong(900)).toNanos();
        while (System.nanoTime() < deadline) {
            Thread.sleep(Duration.ofSeconds(interval));
            try {
                JsonNode token = Http.postForm(TOKEN_URL, form(
                        "grant_type", "urn:ietf:params:oauth:grant-type:device_code",
                        "client_id", CLIENT_ID, "device_code", device.path("device_code").asText()));
                return minecraft(token.path("access_token").asText(), token.path("refresh_token").asText(""));
            } catch (Http.HttpError e) {
                if ("authorization_pending".equals(e.code())) continue;
                if ("slow_down".equals(e.code())) { interval += 5; continue; }
                throw e;
            }
        }
        throw new IOException("Microsoft sign-in timed out. Try again.");
    }

    /** A fresh token for this account (offline accounts are returned unchanged). */
    Account refreshed() throws IOException, InterruptedException {
        if (elyBy()) {
            ObjectNode body = Http.JSON.createObjectNode().put("accessToken", accessToken)
                    .put("clientToken", clientToken).put("requestUser", true);
            try {
                return elyAccount(Http.postJson(ELY_AUTH + "refresh", body), clientToken);
            } catch (Http.HttpError e) {
                throw new IOException("Your Ely.by sign-in expired. Sign out and sign in again.", e);
            }
        }
        if (!microsoft()) return this;
        if (refreshToken.isBlank()) throw new IOException("Sign in to Microsoft again.");
        JsonNode token = Http.postForm(TOKEN_URL, form("client_id", CLIENT_ID, "grant_type", "refresh_token",
                "refresh_token", refreshToken, "scope", SCOPE));
        return minecraft(token.path("access_token").asText(), token.path("refresh_token").asText(refreshToken));
    }

    private static Account minecraft(String msToken, String refresh) throws IOException, InterruptedException {
        ObjectNode xblBody = Http.JSON.createObjectNode().put("RelyingParty", "http://auth.xboxlive.com").put("TokenType", "JWT");
        xblBody.putObject("Properties").put("AuthMethod", "RPS").put("SiteName", "user.auth.xboxlive.com")
                .put("RpsTicket", "d=" + msToken);
        JsonNode xbl = Http.postJson("https://user.auth.xboxlive.com/user/authenticate", xblBody);
        JsonNode claims = xbl.path("DisplayClaims").path("xui").path(0);
        ObjectNode xstsBody = Http.JSON.createObjectNode().put("RelyingParty", "rp://api.minecraftservices.com/").put("TokenType", "JWT");
        ObjectNode props = xstsBody.putObject("Properties").put("SandboxId", "RETAIL");
        props.putArray("UserTokens").add(xbl.path("Token").asText());
        JsonNode xsts;
        try {
            xsts = Http.postJson("https://xsts.auth.xboxlive.com/xsts/authorize", xstsBody);
        } catch (Http.HttpError e) {
            long code = e.body.path("XErr").asLong();
            if (code == 2148916233L) throw new IOException("This Microsoft account has no Xbox profile. Create one at xbox.com first.");
            if (code == 2148916238L) throw new IOException("Child accounts must be added to a family by an adult first.");
            throw e;
        }
        JsonNode mc = Http.postJson("https://api.minecraftservices.com/authentication/login_with_xbox",
                Http.JSON.createObjectNode().put("identityToken",
                        "XBL3.0 x=" + claims.path("uhs").asText() + ";" + xsts.path("Token").asText()));
        String access = mc.path("access_token").asText();
        JsonNode profile;
        try {
            profile = Http.getJson("https://api.minecraftservices.com/minecraft/profile", access);
        } catch (Http.HttpError e) {
            if (e.status == 404) throw new IOException("This account does not own Minecraft: Java Edition.");
            throw e;
        }
        return new Account(MICROSOFT, profile.path("name").asText(), profile.path("id").asText().replace("-", ""),
                access, refresh, "", claims.path("xid").asText(""));
    }

    private static String form(String... pairs) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            if (!out.isEmpty()) out.append('&');
            out.append(URLEncoder.encode(pairs[i], StandardCharsets.UTF_8)).append('=')
                    .append(URLEncoder.encode(pairs[i + 1], StandardCharsets.UTF_8));
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ storage

    void save(Path file) throws IOException {
        ObjectNode node = Http.JSON.createObjectNode().put("kind", kind).put("name", name).put("uuid", uuid)
                .put("accessToken", accessToken).put("refreshToken", refreshToken)
                .put("clientToken", clientToken).put("xuid", xuid);
        Files.createDirectories(file.getParent());
        Files.writeString(file, node.toPrettyString());
    }

    static Account load(Path file) {
        try {
            if (!Files.isRegularFile(file)) return null;
            JsonNode n = Http.JSON.readTree(Files.readString(file));
            // Files from before Ely.by support only had "microsoft": true/false.
            String kind = n.has("kind") ? n.path("kind").asText() : n.path("microsoft").asBoolean() ? MICROSOFT : OFFLINE;
            return new Account(kind, n.path("name").asText(), n.path("uuid").asText(), n.path("accessToken").asText(),
                    n.path("refreshToken").asText(), n.path("clientToken").asText(), n.path("xuid").asText());
        } catch (IOException e) {
            return null;
        }
    }
}
