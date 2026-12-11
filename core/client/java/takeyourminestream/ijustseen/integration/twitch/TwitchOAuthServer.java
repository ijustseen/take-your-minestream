package takeyourminestream.ijustseen.integration.twitch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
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

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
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
 *   <li>Automatically falls back to local loopback Implicit Grant ({@code http://localhost:&lt;port&gt;/callback})
 *       if the configured Twitch app is a <strong>Confidential</strong> client.</li>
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
    private static HttpServer activeServer;
    private static ScheduledFuture<?> timeoutFuture;
    private static ScheduledFuture<?> pollFuture;
    private static volatile String expectedState;
    private static volatile String activeClientId;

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
        activeClientId = clientId;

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
                sendChatInfo("Your Twitch app is Confidential; switching to browser redirect flow...");
                startImplicitLoopbackFlow(clientId, gen);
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

    /** Fallback for Confidential Twitch apps: browser Implicit Grant via local loopback callback. */
    private static void startImplicitLoopbackFlow(String clientId, int gen) {
        if (gen != FLOW_GENERATION.get()) {
            return;
        }
        int port = ModConfig.getTWITCH_OAUTH_PORT();
        String redirectUri = "http://localhost:" + port + "/callback";
        String state = generateState();
        expectedState = state;
        activeClientId = clientId;

        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        } catch (IOException e) {
            TakeYourMineStreamClient.LOGGER.error("Failed to start local Twitch OAuth callback server on port " + port, e);
            sendChatError("Failed to bind localhost:" + port + " (" + e.getMessage() + ").");
            return;
        }

        server.createContext("/callback", TwitchOAuthServer::handleCallbackPage);
        server.createContext("/token", TwitchOAuthServer::handleTokenPost);
        server.setExecutor(SCHEDULER);
        server.start();

        synchronized (LOCK) {
            if (gen != FLOW_GENERATION.get()) {
                server.stop(0);
                return;
            }
            activeServer = server;
            timeoutFuture = SCHEDULER.schedule(() -> {
                if (activeServer == server) {
                    stop();
                    sendChatInfo("Twitch OAuth login timed out.");
                }
            }, TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        String authUrl = "https://id.twitch.tv/oauth2/authorize"
            + "?response_type=token"
            + "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
            + "&redirect_uri=" + URLEncoder.encode(redirectUri, StandardCharsets.UTF_8)
            + "&scope=" + URLEncoder.encode(SCOPE, StandardCharsets.UTF_8)
            + "&force_verify=true"
            + "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);

        sendChatInfo("Opening Twitch login in your browser (callback: " + redirectUri + ")...");
        sendClickableAuthLink("Click here to authorize on Twitch", authUrl);

        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) {
            client.execute(() -> {
                try {
                    Util.getOperatingSystem().open(URI.create(authUrl));
                } catch (Exception e) {
                    TakeYourMineStreamClient.LOGGER.warn("Could not auto-open browser: {}", e.getMessage());
                }
            });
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
            if (timeoutFuture != null) {
                timeoutFuture.cancel(false);
                timeoutFuture = null;
            }
            if (activeServer != null) {
                activeServer.stop(0);
                activeServer = null;
            }
            expectedState = null;
        }
    }

    private static void handleCallbackPage(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendResponse(exchange, 405, "text/plain; charset=utf-8", "Method Not Allowed");
            return;
        }
        String html = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <title>Take Your Stream Chat — Twitch Connect</title>
              <style>
                body { font-family: system-ui, -apple-system, sans-serif; background: #0e0e10; color: #efeff1; display: grid; place-items: center; min-height: 100vh; margin: 0; }
                .card { background: #18181b; border: 1px solid #2f2f35; border-radius: 12px; padding: 28px 32px; max-width: 460px; text-align: center; box-shadow: 0 12px 32px rgba(0,0,0,.45); }
                h1 { font-size: 20px; margin: 0 0 10px; color: #bf94ff; }
                p { font-size: 14px; line-height: 1.5; color: #adadb8; margin: 0; }
                .ok { color: #53fc18; }
                .err { color: #ff6b6b; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1 id="title">Connecting to Minecraft...</h1>
                <p id="status">Completing Twitch OAuth handshake...</p>
              </div>
              <script>
                (async () => {
                  const title = document.getElementById('title');
                  const status = document.getElementById('status');
                  const hash = new URLSearchParams(window.location.hash.replace(/^#/, ''));
                  const query = new URLSearchParams(window.location.search);
                  const error = hash.get('error') || query.get('error');
                  if (error) {
                    const desc = hash.get('error_description') || query.get('error_description') || error;
                    title.textContent = 'Twitch Authorization Cancelled';
                    title.className = 'err';
                    status.textContent = desc;
                    return;
                  }
                  const token = hash.get('access_token');
                  const state = hash.get('state');
                  if (!token) {
                    title.textContent = 'Missing Access Token';
                    title.className = 'err';
                    status.textContent = 'Twitch did not return an access token in the URL fragment.';
                    return;
                  }
                  try {
                    const res = await fetch('/token', {
                      method: 'POST',
                      headers: { 'Content-Type': 'application/json' },
                      body: JSON.stringify({ access_token: token, state: state || '' })
                    });
                    const text = await res.text();
                    if (res.ok) {
                      history.replaceState(null, '', '/callback');
                      title.textContent = 'Connected to Twitch!';
                      title.className = 'ok';
                      status.textContent = text + ' You can close this tab and return to Minecraft.';
                    } else {
                      title.textContent = 'Connection Failed';
                      title.className = 'err';
                      status.textContent = text || ('HTTP ' + res.status);
                    }
                  } catch (e) {
                    title.textContent = 'Connection Failed';
                    title.className = 'err';
                    status.textContent = String(e);
                  }
                })();
              </script>
            </body>
            </html>
            """;
        sendResponse(exchange, 200, "text/html; charset=utf-8", html);
    }

    private static void handleTokenPost(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendResponse(exchange, 405, "text/plain; charset=utf-8", "Method Not Allowed");
            return;
        }
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String token;
        String state;
        try {
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            token = TwitchModerationClient.normalizeToken(getString(json, "access_token"));
            state = getString(json, "state");
        } catch (Exception e) {
            sendResponse(exchange, 400, "text/plain; charset=utf-8", "Invalid JSON payload.");
            return;
        }

        String currentExpected = expectedState;
        if (currentExpected == null || !currentExpected.equals(state)) {
            sendResponse(exchange, 403, "text/plain; charset=utf-8", "Invalid OAuth state parameter.");
            return;
        }
        if (token.isEmpty()) {
            sendResponse(exchange, 400, "text/plain; charset=utf-8", "Empty access token.");
            return;
        }

        String clientId = activeClientId;
        try {
            TwitchModerationClient.TwitchUser user = TwitchModerationClient.fetchAuthenticatedUser(clientId, token);
            completeAuthentication(clientId, token, "");
            sendResponse(exchange, 200, "text/plain; charset=utf-8", "Logged in as " + user.displayName() + " (@" + user.login() + ").");
            SCHEDULER.schedule(TwitchOAuthServer::stop, 500L, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            TakeYourMineStreamClient.LOGGER.warn("Twitch OAuth token verification failed: {}", e.getMessage());
            sendResponse(exchange, 400, "text/plain; charset=utf-8", "Token verification failed: " + e.getMessage());
            sendChatError("Twitch OAuth failed: " + e.getMessage());
        }
    }

    private static void sendResponse(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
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

    private static String generateState() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static void sendClickableAuthLink(String label, String url) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null) {
            client.execute(() -> {
                if (client.player != null) {
                    Text link = Text.literal("[Take Your Stream Chat] ")
                        .formatted(Formatting.LIGHT_PURPLE)
                        .append(Text.literal(label)
                            .setStyle(Style.EMPTY
                                .withColor(Formatting.AQUA)
                                .withUnderline(true)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))));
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
