package takeyourminestream.ijustseen.integration.twitch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import takeyourminestream.ijustseen.TakeYourMineStreamClient;
import takeyourminestream.ijustseen.config.ConfigManager;
import takeyourminestream.ijustseen.config.ModConfig;
import takeyourminestream.ijustseen.messages.MessageAuthorMeta;
import takeyourminestream.ijustseen.utils.Logger;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Calls Twitch Helix API for moderator authentication checks, token refresh, and user bans.
 */
public final class TwitchModerationClient {
    private static final String HELIX_USERS_URL = "https://api.twitch.tv/helix/users";
    private static final String HELIX_BANS_URL = "https://api.twitch.tv/helix/moderation/bans";
    private static final String OAUTH_TOKEN_URL = "https://id.twitch.tv/oauth2/token";
    private static final int MAX_BAN_REASON_LENGTH = 500;

    private static final HttpClient HTTP = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build();

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TYSC-TwitchModeration");
        t.setDaemon(true);
        return t;
    });

    private static volatile String cachedAuthKey;
    private static volatile TwitchUser cachedModerator;

    private TwitchModerationClient() {}

    public record TwitchUser(String id, String login, String displayName) {}

    public static String normalizeToken(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.length() >= 2 && ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) || (trimmed.startsWith("'") && trimmed.endsWith("'")))) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        if (trimmed.regionMatches(true, 0, "oauth:", 0, 6)) {
            trimmed = trimmed.substring(6).trim();
        } else if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            trimmed = trimmed.substring(7).trim();
        }
        return trimmed.replaceAll("\\s+", "");
    }

    public static void invalidateCache() {
        cachedAuthKey = null;
        cachedModerator = null;
    }

    /**
     * Bans a Twitch message author asynchronously via Twitch Helix API (auto-refreshing expired tokens if possible).
     */
    /**
     * @param timeoutSeconds {@code null} bans permanently; a positive value is a timeout in seconds
     * @param onFinished     called on the client thread, {@code true} only after Twitch accepts the ban
     */
    public static void banAuthorAsync(MessageAuthorMeta meta, String reason, Integer timeoutSeconds, java.util.function.Consumer<Boolean> onFinished) {
        if (meta == null) {
            sendChatError("Cannot ban: message has no author metadata.");
            finish(onFinished, false);
            return;
        }
        String clientId = ModConfig.getTWITCH_CLIENT_ID().trim();
        String token = normalizeToken(ModConfig.getTWITCH_OAUTH_TOKEN());
        if (clientId.isEmpty() || token.isEmpty()) {
            ConfigManager.getInstance().loadConfig();
            clientId = ModConfig.getTWITCH_CLIENT_ID().trim();
            token = normalizeToken(ModConfig.getTWITCH_OAUTH_TOKEN());
        }
        if (clientId.isEmpty() || token.isEmpty()) {
            sendChatError("Twitch moderation is not authenticated. Set twitchClientId or run /twitch connect.");
            finish(onFinished, false);
            return;
        }

        final String finalClientId = clientId;
        final String initialToken = token;
        String displayName = meta.bestDisplayName();
        String cleanReason = sanitizeReason(reason);
        final Integer duration = timeoutSeconds;

        EXECUTOR.execute(() -> {
            boolean ok = false;
            try {
                try {
                    executeBan(finalClientId, initialToken, meta, cleanReason, duration);
                } catch (UnauthorizedException expired) {
                    String refreshed = tryRefreshAccessToken(finalClientId);
                    if (refreshed == null || refreshed.isEmpty()) {
                        throw expired;
                    }
                    executeBan(finalClientId, refreshed, meta, cleanReason, duration);
                }

                String suffix = cleanReason.isEmpty() ? "" : " (reason: " + cleanReason + ")";
                String length = duration == null ? "" : " for " + (duration / 60) + " min";
                sendChatInfo("Banned " + displayName + " on Twitch" + length + suffix + ".");
                ok = true;
            } catch (ApiException e) {
                TakeYourMineStreamClient.LOGGER.warn("Twitch ban failed for {}: {}", displayName, e.getMessage());
                sendChatError("Twitch ban failed for " + displayName + ": " + e.getMessage());
            } catch (Exception e) {
                TakeYourMineStreamClient.LOGGER.error("Unexpected error banning Twitch user " + displayName, e);
                sendChatError("Twitch ban error for " + displayName + ": " + e.getMessage());
            }
            finish(onFinished, ok);
        });
    }

    private static void finish(java.util.function.Consumer<Boolean> onFinished, boolean success) {
        if (onFinished == null) {
            return;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) {
            client.execute(() -> onFinished.accept(success));
        } else {
            onFinished.accept(success);
        }
    }

    private static void executeBan(
        String clientId,
        String token,
        MessageAuthorMeta meta,
        String cleanReason,
        Integer timeoutSeconds
    ) throws ApiException, IOException, InterruptedException {
        TwitchUser moderator = getOrFetchModerator(clientId, token);
        String broadcasterId = resolveBroadcasterId(meta, clientId, token);
        String targetUserId = resolveTargetUserId(meta, clientId, token);
        sendBanRequest(clientId, token, broadcasterId, moderator.id(), targetUserId, cleanReason, timeoutSeconds);
    }

    /**
     * Attempts to refresh a Public-client User Access Token using the stored {@code twitchRefreshToken}.
     */
    public static String tryRefreshAccessToken(String clientId) {
        String refreshToken = normalizeToken(ModConfig.getTWITCH_REFRESH_TOKEN());
        if (clientId == null || clientId.isBlank() || refreshToken.isEmpty()) {
            return null;
        }
        try {
            String form = "client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&grant_type=refresh_token"
                + "&refresh_token=" + URLEncoder.encode(refreshToken, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder(URI.create(OAUTH_TOKEN_URL))
                .timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                TakeYourMineStreamClient.LOGGER.warn("Twitch token refresh failed: HTTP {} {}", resp.statusCode(), resp.body());
                return null;
            }
            JsonObject json = JsonParser.parseString(resp.body()).getAsJsonObject();
            String newAccess = normalizeToken(getString(json, "access_token"));
            String newRefresh = normalizeToken(getString(json, "refresh_token"));
            if (newAccess.isEmpty()) {
                return null;
            }
            invalidateCache();
            MinecraftClient client = MinecraftClient.getInstance();
            if (client != null) {
                client.execute(() -> {
                    ModConfig.setTWITCH_OAUTH_TOKEN(newAccess);
                    if (!newRefresh.isEmpty()) {
                        ModConfig.setTWITCH_REFRESH_TOKEN(newRefresh);
                    }
                });
            } else {
                ModConfig.setTWITCH_OAUTH_TOKEN(newAccess);
                if (!newRefresh.isEmpty()) {
                    ModConfig.setTWITCH_REFRESH_TOKEN(newRefresh);
                }
            }
            return newAccess;
        } catch (Exception e) {
            TakeYourMineStreamClient.LOGGER.warn("Twitch token refresh error: {}", e.getMessage());
            return null;
        }
    }

    public static TwitchUser fetchAuthenticatedUser(String clientId, String rawToken) throws ApiException, IOException, InterruptedException {
        String token = normalizeToken(rawToken);
        HttpRequest req = HttpRequest.newBuilder(URI.create(HELIX_USERS_URL))
            .timeout(Duration.ofSeconds(12))
            .header("Authorization", "Bearer " + token)
            .header("Client-Id", clientId)
            .GET()
            .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() == 401) {
            invalidateCache();
            throw new UnauthorizedException("OAuth token is invalid or expired. Run /twitch connect.");
        }
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new ApiException(extractTwitchError(resp.statusCode(), resp.body()));
        }
        TwitchUser user = parseSingleUser(resp.body());
        if (user == null) {
            throw new ApiException("Twitch did not return an authenticated user for this token.");
        }
        return user;
    }

    private static TwitchUser getOrFetchModerator(String clientId, String token) throws ApiException, IOException, InterruptedException {
        String key = clientId + ":" + token;
        if (key.equals(cachedAuthKey) && cachedModerator != null) {
            return cachedModerator;
        }
        TwitchUser user = fetchAuthenticatedUser(clientId, token);
        cachedAuthKey = key;
        cachedModerator = user;
        return user;
    }

    private static String resolveBroadcasterId(MessageAuthorMeta meta, String clientId, String token)
        throws ApiException, IOException, InterruptedException {
        if (meta.twitchRoomId() != null && !meta.twitchRoomId().isBlank()) {
            return meta.twitchRoomId().trim();
        }
        String channel = ModConfig.getTWITCH_CHANNEL_NAME().trim();
        if (channel.isEmpty()) {
            throw new ApiException("No Twitch channel configured to determine broadcaster ID.");
        }
        TwitchUser broadcaster = fetchUserByLogin(channel, clientId, token);
        if (broadcaster == null) {
            throw new ApiException("Could not find Twitch channel '" + channel + "'.");
        }
        return broadcaster.id();
    }

    private static String resolveTargetUserId(MessageAuthorMeta meta, String clientId, String token)
        throws ApiException, IOException, InterruptedException {
        if (meta.twitchUserId() != null && !meta.twitchUserId().isBlank()) {
            return meta.twitchUserId().trim();
        }
        String login = meta.authorLogin() != null ? meta.authorLogin().trim() : "";
        if (login.isEmpty()) {
            throw new ApiException("Cannot determine Twitch username or user ID for this message.");
        }
        TwitchUser target = fetchUserByLogin(login, clientId, token);
        if (target == null) {
            throw new ApiException("Could not find Twitch user '" + login + "'.");
        }
        return target.id();
    }

    private static TwitchUser fetchUserByLogin(String login, String clientId, String token)
        throws ApiException, IOException, InterruptedException {
        String encoded = URLEncoder.encode(login.toLowerCase(), StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create(HELIX_USERS_URL + "?login=" + encoded))
            .timeout(Duration.ofSeconds(12))
            .header("Authorization", "Bearer " + token)
            .header("Client-Id", clientId)
            .GET()
            .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() == 401) {
            invalidateCache();
            throw new UnauthorizedException("OAuth token is invalid or expired. Run /twitch connect.");
        }
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new ApiException(extractTwitchError(resp.statusCode(), resp.body()));
        }
        return parseSingleUser(resp.body());
    }

    private static void sendBanRequest(
        String clientId,
        String token,
        String broadcasterId,
        String moderatorId,
        String targetUserId,
        String reason,
        Integer timeoutSeconds
    ) throws ApiException, IOException, InterruptedException {
        JsonObject data = new JsonObject();
        data.addProperty("user_id", targetUserId);
        if (reason != null && !reason.isEmpty()) {
            data.addProperty("reason", reason);
        }
        if (timeoutSeconds != null && timeoutSeconds > 0) {
            data.addProperty("duration", timeoutSeconds);
        }
        JsonObject payload = new JsonObject();
        payload.add("data", data);

        String url = HELIX_BANS_URL
            + "?broadcaster_id=" + URLEncoder.encode(broadcasterId, StandardCharsets.UTF_8)
            + "&moderator_id=" + URLEncoder.encode(moderatorId, StandardCharsets.UTF_8);

        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(12))
            .header("Authorization", "Bearer " + token)
            .header("Client-Id", clientId)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
            .build();

        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
            return;
        }
        if (resp.statusCode() == 401) {
            invalidateCache();
            throw new UnauthorizedException("Unauthorized (missing moderator:manage:banned_users scope or expired token). Run /twitch connect.");
        }
        throw new ApiException(extractTwitchError(resp.statusCode(), resp.body()));
    }

    private static TwitchUser parseSingleUser(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonArray data = root.getAsJsonArray("data");
            if (data == null || data.isEmpty()) {
                return null;
            }
            JsonObject u = data.get(0).getAsJsonObject();
            String id = getString(u, "id");
            String login = getString(u, "login");
            String displayName = getString(u, "display_name");
            if (id == null || id.isBlank()) {
                return null;
            }
            return new TwitchUser(id, login != null ? login : "", displayName != null && !displayName.isBlank() ? displayName : login);
        } catch (Exception e) {
            return null;
        }
    }

    static String extractTwitchError(int status, String body) {
        try {
            JsonObject obj = JsonParser.parseString(body).getAsJsonObject();
            String msg = getString(obj, "message");
            if (msg != null && !msg.isBlank()) {
                return "HTTP " + status + " — " + msg;
            }
        } catch (Exception ignored) {
        }
        return "HTTP " + status;
    }

    static String getString(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return (el != null && !el.isJsonNull()) ? el.getAsString() : null;
    }

    private static String sanitizeReason(String reason) {
        if (reason == null) {
            return "";
        }
        String singleLine = reason.replace('\r', ' ').replace('\n', ' ').trim().replaceAll("\\s+", " ");
        if (singleLine.length() > MAX_BAN_REASON_LENGTH) {
            return singleLine.substring(0, MAX_BAN_REASON_LENGTH);
        }
        return singleLine;
    }

    private static void sendChatInfo(String message) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) {
            client.execute(() -> Logger.sendInfoToPlayer(message));
        }
    }

    private static void sendChatError(String message) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) {
            client.execute(() -> Logger.sendErrorToPlayer(message));
        }
    }

    public static class ApiException extends Exception {
        public ApiException(String message) {
            super(message);
        }
    }

    public static final class UnauthorizedException extends ApiException {
        public UnauthorizedException(String message) {
            super(message);
        }
    }
}
