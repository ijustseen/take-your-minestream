package takeyourminestream.ijustseen.integration.twitch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Util;
import takeyourminestream.ijustseen.TakeYourMineStreamClient;
import takeyourminestream.ijustseen.config.ConfigManager;
import takeyourminestream.ijustseen.config.ModConfig;
import takeyourminestream.ijustseen.utils.Logger;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Handles {@code /twitch connect}:
 * <ul>
 *   <li>Uses Twitch's <strong>Device Code Grant Flow</strong> ({@code POST https://id.twitch.tv/oauth2/device})
 *       for <strong>Public</strong> Twitch apps — no client secret, no redirect URI mismatches, and returns a
 *       refresh token for automatic renewal.</li>
 * </ul>
 */
public final class TwitchOAuthServer {
    private static final String SCOPE = "moderator:manage:banned_users";
    private static final String DEVICE_URL = "https://id.twitch.tv/oauth2/device";
    private static final String TOKEN_URL = "https://id.twitch.tv/oauth2/token";
    private static final String DEVICE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code";
    private static final long TIMEOUT_SECONDS = 300L;

    private static final HttpClient HTTP = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build();

    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "TYSC-TwitchOAuth");
        t.setDaemon(true);
        return t;
    });

    private static final Object LOCK = new Object();
    private static final AtomicInteger FLOW_GENERATION = new AtomicInteger(0);
    private static ScheduledFuture<?> pollFuture;

    private TwitchOAuthServer() {}

    public static void startOAuthFlow() {
        // Reload config from disk in case the user edited take-your-stream-chat.json while Minecraft was running.
        ConfigManager.getInstance().loadConfig();

        String clientId = sanitizeClientId(ModConfig.getTWITCH_CLIENT_ID());
        if (clientId.isEmpty()) {
            Logger.sendErrorToPlayer("Twitch Client ID is not configured.");
            Logger.sendInfoToPlayer("1) Create a Public app at https://dev.twitch.tv/console/apps");
            Logger.sendInfoToPlayer("2) Paste your Client ID in Twitch Settings (]) or take-your-stream-chat.json (twitchClientId)");
            Logger.sendInfoToPlayer("3) Run /twitch connect again.");
            return;
        }

        stop();
        int gen = FLOW_GENERATION.incrementAndGet();
        Logger.sendInfoToPlayer("Requesting Twitch device login...");
        SCHEDULER.execute(() -> startDeviceCodeFlow(clientId, gen));
    }

    private static void startDeviceCodeFlow(String clientId, int gen) {
        if (gen != FLOW_GENERATION.get()) {
            return;
        }
        try {
            String form = "client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&scopes=" + URLEncoder.encode(SCOPE, StandardCharsets.UTF_8);

            HttpRequest req = HttpRequest.newBuilder(URI.create(DEVICE_URL))
                .timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();

            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (gen != FLOW_GENERATION.get()) {
                return;
            }

            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonObject json = JsonParser.parseString(resp.body()).getAsJsonObject();
                String deviceCode = getString(json, "device_code");
                String userCode = getString(json, "user_code");
                String verificationUri = getString(json, "verification_uri");
                int interval = Math.max(3, getInt(json, "interval", 5));
                int expiresIn = Math.max(60, Math.min((int) TIMEOUT_SECONDS, getInt(json, "expires_in", 300)));

                if (deviceCode == null || verificationUri == null) {
                    sendChatError("Unexpected response from Twitch device endpoint.");
                    return;
                }

                sendChatInfo("Twitch activation code: " + (userCode != null ? userCode : "(pre-filled)") + " — opening browser...");
                sendClickableAuthLink("Click here to activate & authorize on Twitch", verificationUri);

                MinecraftClient client = MinecraftClient.getInstance();
                if (client != null) {
                    client.execute(() -> {
                        try {
                            Util.getOperatingSystem().open(URI.create(verificationUri));
                        } catch (Exception e) {
                            TakeYourMineStreamClient.LOGGER.warn("Could not auto-open browser: {}", e.getMessage());
                            Logger.sendInfoToPlayer("Could not open browser automatically — click the link above.");
                        }
                    });
                }

                long deadlineMs = System.currentTimeMillis() + (expiresIn * 1000L);
                scheduleDevicePoll(clientId, deviceCode, interval, deadlineMs, gen);
                return;
            }

            String errMsg = TwitchModerationClient.extractTwitchError(resp.statusCode(), resp.body());
            String lower = resp.body() != null ? resp.body().toLowerCase() : "";
            TakeYourMineStreamClient.LOGGER.warn("Twitch /oauth2/device rejected clientId (len={}): {}", clientId.length(), errMsg);

            if (lower.contains("confidential") || lower.contains("not allowed")) {
                sendChatError("This Twitch app is Confidential. Create a Public app (no client secret) and run /twitch connect again.");
                return;
            }

            sendChatError("Twitch rejected your Client ID (" + errMsg + ").");
            sendChatInfo("Loaded Client ID preview: " + maskPreview(clientId) + " (length " + clientId.length() + ").");
            sendChatInfo("Verify you copied the Client ID (not Client Secret) from https://dev.twitch.tv/console/apps and that Client Type is Public.");
        } catch (Exception e) {
            TakeYourMineStreamClient.LOGGER.error("Failed to start Twitch Device Code flow", e);
            sendChatError("Failed to contact Twitch OAuth: " + e.getMessage());
        }
    }

    private static void scheduleDevicePoll(
        String clientId,
        String deviceCode,
        int intervalSec,
        long deadlineMs,
        int gen
    ) {
        synchronized (LOCK) {
            if (gen != FLOW_GENERATION.get()) {
                return;
            }
            pollFuture = SCHEDULER.schedule(
                () -> pollDeviceToken(clientId, deviceCode, intervalSec, deadlineMs, gen),
                intervalSec,
                TimeUnit.SECONDS
            );
        }
    }

    private static void pollDeviceToken(
        String clientId,
        String deviceCode,
        int intervalSec,
        long deadlineMs,
        int gen
    ) {
        if (gen != FLOW_GENERATION.get()) {
            return;
        }
        if (System.currentTimeMillis() >= deadlineMs) {
            stop();
            sendChatInfo("Twitch authorization timed out. Run /twitch connect to try again.");
            return;
        }
        try {
            String form = "client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&scopes=" + URLEncoder.encode(SCOPE, StandardCharsets.UTF_8)
                + "&device_code=" + URLEncoder.encode(deviceCode, StandardCharsets.UTF_8)
                + "&grant_type=" + URLEncoder.encode(DEVICE_GRANT_TYPE, StandardCharsets.UTF_8);

            HttpRequest req = HttpRequest.newBuilder(URI.create(TOKEN_URL))
                .timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();

            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (gen != FLOW_GENERATION.get()) {
                return;
            }

            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonObject json = JsonParser.parseString(resp.body()).getAsJsonObject();
                String accessToken = TwitchModerationClient.normalizeToken(getString(json, "access_token"));
                String refreshToken = TwitchModerationClient.normalizeToken(getString(json, "refresh_token"));
                if (accessToken.isEmpty()) {
                    stop();
                    sendChatError("Twitch returned an empty access token.");
                    return;
                }
                completeAuthentication(clientId, accessToken, refreshToken);
                stop();
                return;
            }

            String lower = resp.body() != null ? resp.body().toLowerCase() : "";
            if (lower.contains("authorization_pending")) {
                scheduleDevicePoll(clientId, deviceCode, intervalSec, deadlineMs, gen);
                return;
            }
            if (lower.contains("slow_down")) {
                scheduleDevicePoll(clientId, deviceCode, intervalSec + 2, deadlineMs, gen);
                return;
            }

            String errMsg = TwitchModerationClient.extractTwitchError(resp.statusCode(), resp.body());
            stop();
            sendChatError("Twitch authorization stopped: " + errMsg);
        } catch (Exception e) {
            TakeYourMineStreamClient.LOGGER.warn("Error polling Twitch device token: {}", e.getMessage());
            scheduleDevicePoll(clientId, deviceCode, intervalSec + 2, deadlineMs, gen);
        }
    }

    private static void completeAuthentication(String clientId, String accessToken, String refreshToken) {
        try {
            TwitchModerationClient.TwitchUser user = TwitchModerationClient.fetchAuthenticatedUser(clientId, accessToken);
            MinecraftClient client = MinecraftClient.getInstance();
            if (client != null) {
                client.execute(() -> {
                    ModConfig.setTWITCH_OAUTH_TOKEN(accessToken);
                    if (refreshToken != null && !refreshToken.isEmpty()) {
                        ModConfig.setTWITCH_REFRESH_TOKEN(refreshToken);
                    }
                    TwitchModerationClient.invalidateCache();
                    Logger.sendInfoToPlayer("Twitch moderation connected as " + user.displayName() + " (@" + user.login() + ")!");
                });
            } else {
                ModConfig.setTWITCH_OAUTH_TOKEN(accessToken);
                if (refreshToken != null && !refreshToken.isEmpty()) {
                    ModConfig.setTWITCH_REFRESH_TOKEN(refreshToken);
                }
                TwitchModerationClient.invalidateCache();
            }
        } catch (Exception e) {
            TakeYourMineStreamClient.LOGGER.warn("Twitch token verification failed: {}", e.getMessage());
            sendChatError("Twitch token verification failed: " + e.getMessage());
        }
    }

    public static void disconnect() {
        stop();
        ModConfig.setTWITCH_OAUTH_TOKEN("");
        ModConfig.setTWITCH_REFRESH_TOKEN("");
        TwitchModerationClient.invalidateCache();
        Logger.sendInfoToPlayer("Disconnected Twitch moderation token.");
    }

    public static void printStatus() {
        ConfigManager.getInstance().loadConfig();
        String clientId = sanitizeClientId(ModConfig.getTWITCH_CLIENT_ID());
        String token = TwitchModerationClient.normalizeToken(ModConfig.getTWITCH_OAUTH_TOKEN());
        if (clientId.isEmpty()) {
            Logger.sendInfoToPlayer("Twitch moderation auth: no twitchClientId configured.");
            return;
        }
        if (token.isEmpty()) {
            Logger.sendInfoToPlayer("Twitch moderation auth: Client ID set (" + maskPreview(clientId) + "), not logged in. Run /twitch connect.");
            return;
        }
        Logger.sendInfoToPlayer("Checking Twitch moderation token...");
        SCHEDULER.execute(() -> {
            try {
                TwitchModerationClient.TwitchUser user;
                try {
                    user = TwitchModerationClient.fetchAuthenticatedUser(clientId, token);
                } catch (TwitchModerationClient.UnauthorizedException expired) {
                    String refreshed = TwitchModerationClient.tryRefreshAccessToken(clientId);
                    if (refreshed == null || refreshed.isEmpty()) {
                        throw expired;
                    }
                    user = TwitchModerationClient.fetchAuthenticatedUser(clientId, refreshed);
                }
                sendChatInfo("Twitch moderation connected as " + user.displayName() + " (@" + user.login() + ", id=" + user.id() + ").");
            } catch (Exception e) {
                sendChatError("Twitch moderation token check failed: " + e.getMessage());
            }
        });
    }

    public static void stop() {
        FLOW_GENERATION.incrementAndGet();
        synchronized (LOCK) {
            if (pollFuture != null) {
                pollFuture.cancel(false);
                pollFuture = null;
            }
        }
    }

    private static String sanitizeClientId(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s.replaceAll("\\s+", "");
    }

    private static String maskPreview(String s) {
        if (s.length() <= 8) {
            return s;
        }
        return s.substring(0, 4) + "..." + s.substring(s.length() - 4);
    }

    private static String getString(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return (el != null && !el.isJsonNull()) ? el.getAsString() : null;
    }

    private static int getInt(JsonObject obj, String key, int fallback) {
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonPrimitive()) ? el.getAsInt() : fallback;
    }

    private static void sendClickableAuthLink(String label, String url) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) {
            client.execute(() -> {
                if (client.player != null) {
                    var link = Text.literal("[Take Your Stream Chat] ")
                        .formatted(Formatting.LIGHT_PURPLE)
                        .append(Text.literal(label)
                            .setStyle(Style.EMPTY
                                .withColor(Formatting.AQUA)
                                .withUnderline(true)
                                .withClickEvent(new ClickEvent.OpenUrl(URI.create(url)))));
                    client.player.sendMessage(link, false);
                }
            });
        }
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
}
