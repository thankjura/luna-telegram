package ru.slie.luna.plugins.telegram.bot;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Lightweight DTO records for Telegram Bot API JSON payloads and client configuration.
 */
public final class TelegramModels {
    private TelegramModels() {
    }

    public record TelegramClientConfig(
            String botToken,
            String apiBaseUrl,
            String proxyType,
            @Nullable String proxyHost,
            @Nullable Integer proxyPort,
            @Nullable String proxyUsername,
            @Nullable String proxyPassword
    ) {
        public String normalizedBaseUrl() {
            String base = apiBaseUrl == null || apiBaseUrl.isBlank()
                    ? "https://api.telegram.org"
                    : apiBaseUrl.trim();
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            return base;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BotInfo(
            long id,
            @JsonProperty("is_bot") boolean isBot,
            @JsonProperty("first_name") String firstName,
            @Nullable String username
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramUser(
            long id,
            @JsonProperty("is_bot") boolean isBot,
            @JsonProperty("first_name") @Nullable String firstName,
            @JsonProperty("last_name") @Nullable String lastName,
            @Nullable String username,
            @JsonProperty("language_code") @Nullable String languageCode
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramChat(
            long id,
            String type,
            @Nullable String username,
            @JsonProperty("first_name") @Nullable String firstName,
            @JsonProperty("last_name") @Nullable String lastName
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramMessage(
            @JsonProperty("message_id") long messageId,
            @Nullable TelegramUser from,
            TelegramChat chat,
            @Nullable String text,
            @JsonProperty("reply_to_message") @Nullable TelegramMessage replyToMessage
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramCallbackQuery(
            String id,
            TelegramUser from,
            @Nullable TelegramMessage message,
            @Nullable String data
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramUpdate(
            @JsonProperty("update_id") long updateId,
            @Nullable TelegramMessage message,
            @JsonProperty("callback_query") @Nullable TelegramCallbackQuery callbackQuery
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SendMessageResult(
            @JsonProperty("message_id") long messageId,
            @Nullable TelegramChat chat
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record InlineKeyboardButton(
            String text,
            @Nullable String url,
            @JsonProperty("callback_data") @Nullable String callbackData
    ) {
        public static InlineKeyboardButton urlButton(String text, String url) {
            return new InlineKeyboardButton(text, url, null);
        }

        public static InlineKeyboardButton callbackButton(String text, String callbackData) {
            return new InlineKeyboardButton(text, null, callbackData);
        }
    }

    public record InlineKeyboardMarkup(
            @JsonProperty("inline_keyboard") List<List<InlineKeyboardButton>> inlineKeyboard
    ) {
    }
}
