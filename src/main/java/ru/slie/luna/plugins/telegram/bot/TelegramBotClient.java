package ru.slie.luna.plugins.telegram.bot;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Minimal JDK HttpClient wrapper for the Telegram Bot API with optional HTTP/SOCKS proxy support.
 */
@Component
public class TelegramBotClient {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<TelegramUpdate>> UPDATES_TYPE = new TypeReference<>() {};
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private record ClientCacheKey(String proxyType, String proxyHost, Integer proxyPort, String proxyUser, String proxyPass) {}

    private volatile ClientCacheKey cachedKey;
    private volatile HttpClient cachedClient;

    static JsonMapper jsonMapper() {
        return JSON;
    }

    public BotInfo getMe(TelegramClientConfig cfg) throws TelegramApiException {
        JsonNode result = post(cfg, "getMe", Map.of(), REQUEST_TIMEOUT);
        return JSON.treeToValue(result, BotInfo.class);
    }

    public SendMessageResult sendMessage(TelegramClientConfig cfg,
                                         long chatId,
                                         String htmlText,
                                         @Nullable InlineKeyboardMarkup replyMarkup,
                                         @Nullable Long replyToMessageId) throws TelegramApiException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("text", htmlText);
        body.put("parse_mode", "HTML");
        body.put("link_preview_options", Map.of("is_disabled", true));
        if (replyMarkup != null && replyMarkup.inlineKeyboard() != null && !replyMarkup.inlineKeyboard().isEmpty()) {
            body.put("reply_markup", replyMarkup);
        }
        if (replyToMessageId != null) {
            body.put("reply_parameters", Map.of("message_id", replyToMessageId, "allow_sending_without_reply", true));
        }
        JsonNode result = post(cfg, "sendMessage", body, REQUEST_TIMEOUT);
        return JSON.treeToValue(result, SendMessageResult.class);
    }

    public void editMessageReplyMarkup(TelegramClientConfig cfg,
                                       long chatId,
                                       long messageId,
                                       @Nullable InlineKeyboardMarkup replyMarkup) throws TelegramApiException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("message_id", messageId);
        if (replyMarkup != null) {
            body.put("reply_markup", replyMarkup);
        }
        post(cfg, "editMessageReplyMarkup", body, REQUEST_TIMEOUT);
    }

    public void answerCallbackQuery(TelegramClientConfig cfg,
                                    String callbackQueryId,
                                    @Nullable String text,
                                    boolean showAlert) throws TelegramApiException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("callback_query_id", callbackQueryId);
        if (text != null && !text.isBlank()) {
            body.put("text", text.length() > 200 ? text.substring(0, 197) + "..." : text);
            body.put("show_alert", showAlert);
        }
        post(cfg, "answerCallbackQuery", body, REQUEST_TIMEOUT);
    }

    public void deleteWebhook(TelegramClientConfig cfg, boolean dropPendingUpdates) throws TelegramApiException {
        post(cfg, "deleteWebhook", Map.of("drop_pending_updates", dropPendingUpdates), REQUEST_TIMEOUT);
    }

    public List<TelegramUpdate> getUpdates(TelegramClientConfig cfg, long offset, int timeoutSeconds) throws TelegramApiException {
        Map<String, Object> body = new LinkedHashMap<>();
        if (offset > 0) {
            body.put("offset", offset);
        }
        body.put("timeout", timeoutSeconds);
        body.put("allowed_updates", List.of("message", "callback_query"));
        JsonNode result = post(cfg, "getUpdates", body, Duration.ofSeconds(timeoutSeconds + 15L));
        if (result == null || !result.isArray()) {
            return List.of();
        }
        return JSON.treeToValue(result, UPDATES_TYPE);
    }

    protected JsonNode post(TelegramClientConfig cfg, String method, Map<String, Object> payload, Duration timeout)
            throws TelegramApiException {
        String url = cfg.normalizedBaseUrl() + "/bot" + cfg.botToken() + "/" + method;
        String jsonBody = JSON.writeValueAsString(payload);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(timeout)
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> response = httpClient(cfg).send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode root = JSON.readTree(response.body());
            boolean ok = root != null && root.has("ok") && root.get("ok").asBoolean();
            if (!ok) {
                int code = root != null && root.has("error_code") ? root.get("error_code").asInt(response.statusCode()) : response.statusCode();
                String desc = root != null && root.has("description") ? root.get("description").asString() : response.body();
                Integer retryAfter = null;
                if (root != null && root.has("parameters") && root.get("parameters").has("retry_after")) {
                    retryAfter = root.get("parameters").get("retry_after").asInt();
                }
                throw new TelegramApiException(code, desc, retryAfter);
            }
            return root.get("result");
        } catch (TelegramApiException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TelegramApiException("Interrupted calling Telegram API " + method, e);
        } catch (Exception e) {
            throw new TelegramApiException("Transport error calling Telegram API " + method + ": " + e.getMessage(), e);
        }
    }

    private HttpClient httpClient(TelegramClientConfig cfg) {
        String proxyType = cfg.proxyType() == null ? "NONE" : cfg.proxyType().toUpperCase();
        ClientCacheKey key = new ClientCacheKey(proxyType, cfg.proxyHost(), cfg.proxyPort(), cfg.proxyUsername(), cfg.proxyPassword());
        HttpClient current = cachedClient;
        if (current != null && Objects.equals(cachedKey, key)) {
            return current;
        }
        synchronized (this) {
            if (cachedClient != null && Objects.equals(cachedKey, key)) {
                return cachedClient;
            }
            HttpClient.Builder builder = HttpClient.newBuilder()
                    .connectTimeout(CONNECT_TIMEOUT);
            if (!"NONE".equals(proxyType) && cfg.proxyHost() != null && !cfg.proxyHost().isBlank() && cfg.proxyPort() != null) {
                if ("HTTP".equals(proxyType)) {
                    builder.proxy(ProxySelector.of(new InetSocketAddress(cfg.proxyHost().trim(), cfg.proxyPort())));
                } else if ("SOCKS".equals(proxyType)) {
                    Proxy socksProxy = new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(cfg.proxyHost().trim(), cfg.proxyPort()));
                    builder.proxy(new ProxySelector() {
                        @Override
                        public List<Proxy> select(URI uri) {
                            return List.of(socksProxy);
                        }

                        @Override
                        public void connectFailed(URI uri, SocketAddress sa, java.io.IOException ioe) {
                        }
                    });
                }
                if (cfg.proxyUsername() != null && !cfg.proxyUsername().isBlank()) {
                    String user = cfg.proxyUsername();
                    char[] pass = cfg.proxyPassword() != null ? cfg.proxyPassword().toCharArray() : new char[0];
                    builder.authenticator(new Authenticator() {
                        @Override
                        protected PasswordAuthentication getPasswordAuthentication() {
                            return new PasswordAuthentication(user, pass);
                        }
                    });
                }
            }
            cachedClient = builder.build();
            cachedKey = key;
            return cachedClient;
        }
    }
}
