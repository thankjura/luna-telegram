package ru.slie.luna.plugins.telegram.bot;

import org.jspecify.annotations.Nullable;

/**
 * Error returned by the Telegram Bot API or HTTP transport.
 */
public class TelegramApiException extends Exception {
    private final int statusCode;
    private final @Nullable String description;
    private final @Nullable Integer retryAfterSeconds;

    public TelegramApiException(int statusCode, @Nullable String description, @Nullable Integer retryAfterSeconds) {
        super(formatMessage(statusCode, description));
        this.statusCode = statusCode;
        this.description = description;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public TelegramApiException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = 0;
        this.description = message;
        this.retryAfterSeconds = null;
    }

    private static String formatMessage(int statusCode, @Nullable String description) {
        if (description == null || description.isBlank()) {
            return "Telegram API error " + statusCode;
        }
        return "Telegram API error " + statusCode + ": " + description;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public @Nullable String getDescription() {
        return description;
    }

    public @Nullable Integer getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    public boolean isBotBlocked() {
        if (statusCode == 403) {
            return true;
        }
        if (description != null) {
            String lower = description.toLowerCase();
            return lower.contains("bot was blocked")
                    || lower.contains("user is deactivated")
                    || lower.contains("chat not found");
        }
        return false;
    }

    public boolean isRetryable() {
        return statusCode == 0 || statusCode == 429 || statusCode >= 500;
    }
}
