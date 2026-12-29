package ru.slie.luna.plugins.telegram.service;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.slie.luna.db.filter.Filters;
import ru.slie.luna.exception.ValidateException;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.notification.channel.NotificationRecipientScope;
import ru.slie.luna.plugins.telegram.bot.TelegramApiException;
import ru.slie.luna.plugins.telegram.bot.TelegramBotClient;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.BotInfo;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramClientConfig;
import ru.slie.luna.plugins.telegram.db.TelegramConfigEntity;
import ru.slie.luna.regolith.ActiveDocManager;
import ru.slie.luna.security.SecretEncryptor;
import ru.slie.luna.user.User;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

@Component
@Transactional(readOnly = true)
public class TelegramConfigService {
    private static final Logger log = LoggerFactory.getLogger(TelegramConfigService.class);
    private static final Set<String> VALID_PROXY_TYPES = Set.of("NONE", "HTTP", "SOCKS");
    private static final Set<String> VALID_SCOPES = Set.of("PERSONAL", "SCHEMA");

    public record ConfigSnapshot(
            boolean enabled,
            boolean hasBotToken,
            @Nullable String botUsername,
            @Nullable String botDisplayName,
            @Nullable String apiBaseUrl,
            String proxyType,
            @Nullable String proxyHost,
            @Nullable Integer proxyPort,
            @Nullable String proxyUsername,
            boolean hasProxyPassword,
            NotificationRecipientScope recipientScope,
            int coalesceSeconds,
            int maxFilterIssues,
            boolean enableReplyComments,
            boolean enableStatusActions,
            long lastUpdateId
    ) {
        public boolean isReady() {
            return enabled && hasBotToken;
        }
    }

    public record UpdateConfigRequest(
            boolean enabled,
            @Nullable String botToken,
            boolean clearBotToken,
            @Nullable String apiBaseUrl,
            @Nullable String proxyType,
            @Nullable String proxyHost,
            @Nullable Integer proxyPort,
            @Nullable String proxyUsername,
            @Nullable String proxyPassword,
            boolean clearProxyPassword,
            @Nullable String recipientScope,
            int coalesceSeconds,
            int maxFilterIssues,
            boolean enableReplyComments,
            boolean enableStatusActions
    ) {
    }

    private final ActiveDocManager docs;
    private final SecretEncryptor encryptor;
    private final TelegramBotClient botClient;
    private final I18nResolver i18n;

    public TelegramConfigService(ActiveDocManager docs,
                                 SecretEncryptor encryptor,
                                 TelegramBotClient botClient,
                                 I18nResolver i18n) {
        this.docs = docs;
        this.encryptor = encryptor;
        this.botClient = botClient;
        this.i18n = i18n;
    }

    public ConfigSnapshot getConfig() {
        TelegramConfigEntity entity = findEntity();
        if (entity == null) {
            return new ConfigSnapshot(
                    false, false, null, null, null, "NONE", null, null, null, false,
                    NotificationRecipientScope.PERSONAL, 5, 10, true, true, 0L);
        }
        NotificationRecipientScope scope = "SCHEMA".equalsIgnoreCase(entity.recipientScope)
                ? NotificationRecipientScope.SCHEMA
                : NotificationRecipientScope.PERSONAL;
        return new ConfigSnapshot(
                entity.enabled,
                entity.encryptedBotToken != null && !entity.encryptedBotToken.isBlank(),
                entity.botUsername,
                entity.botDisplayName,
                entity.apiBaseUrl,
                entity.proxyType != null ? entity.proxyType : "NONE",
                entity.proxyHost,
                entity.proxyPort,
                entity.proxyUsername,
                entity.encryptedProxyPassword != null && !entity.encryptedProxyPassword.isBlank(),
                scope,
                Math.clamp(entity.coalesceSeconds, 0, 300),
                Math.clamp(entity.maxFilterIssues, 1, 25),
                entity.enableReplyComments,
                entity.enableStatusActions,
                entity.lastUpdateId
        );
    }

    public Optional<TelegramClientConfig> getClientConfig() {
        TelegramConfigEntity entity = findEntity();
        if (entity == null || entity.encryptedBotToken == null || entity.encryptedBotToken.isBlank()) {
            return Optional.empty();
        }
        String token = decryptQuietly(entity.encryptedBotToken);
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String proxyPass = decryptQuietly(entity.encryptedProxyPassword);
        return Optional.of(new TelegramClientConfig(
                token,
                entity.apiBaseUrl,
                entity.proxyType != null ? entity.proxyType : "NONE",
                entity.proxyHost,
                entity.proxyPort,
                entity.proxyUsername,
                proxyPass
        ));
    }

    @Transactional
    public ConfigSnapshot updateConfig(UpdateConfigRequest req, @Nullable User actor) throws ValidateException {
        TelegramConfigEntity entity = findEntity();
        boolean isNew = entity == null;
        if (isNew) {
            entity = new TelegramConfigEntity();
            entity.configKey = TelegramConfigEntity.GLOBAL_KEY;
        }

        String proxyType = req.proxyType() == null || req.proxyType().isBlank()
                ? "NONE"
                : req.proxyType().trim().toUpperCase();
        if (!VALID_PROXY_TYPES.contains(proxyType)) {
            proxyType = "NONE";
        }
        String scope = req.recipientScope() == null || req.recipientScope().isBlank()
                ? "PERSONAL"
                : req.recipientScope().trim().toUpperCase();
        if (!VALID_SCOPES.contains(scope)) {
            scope = "PERSONAL";
        }

        boolean willHaveToken;
        if (req.clearBotToken()) {
            willHaveToken = false;
        } else if (req.botToken() != null && !req.botToken().isBlank()) {
            willHaveToken = true;
        } else {
            willHaveToken = entity.encryptedBotToken != null && !entity.encryptedBotToken.isBlank();
        }

        ValidateException ve = new ValidateException();
        if (req.enabled() && !willHaveToken) {
            ve.addError("botToken", i18n.getText("tg.validation.token_required"));
        }
        String apiUrl = req.apiBaseUrl() != null ? req.apiBaseUrl().trim() : "";
        if (!apiUrl.isEmpty() && !apiUrl.startsWith("http://") && !apiUrl.startsWith("https://")) {
            ve.addError("apiBaseUrl", i18n.getText("tg.validation.api_url_invalid"));
        }
        if (!"NONE".equals(proxyType)) {
            if (req.proxyHost() == null || req.proxyHost().isBlank()) {
                ve.addError("proxyHost", i18n.getText("tg.validation.proxy_host_required"));
            }
            if (req.proxyPort() == null || req.proxyPort() < 1 || req.proxyPort() > 65535) {
                ve.addError("proxyPort", i18n.getText("tg.validation.proxy_port_invalid"));
            }
        }
        if (req.coalesceSeconds() < 0 || req.coalesceSeconds() > 300) {
            ve.addError("coalesceSeconds", i18n.getText("tg.validation.coalesce_range"));
        }
        if (req.maxFilterIssues() < 1 || req.maxFilterIssues() > 25) {
            ve.addError("maxFilterIssues", i18n.getText("tg.validation.max_filter_issues_range"));
        }
        ve.raise();

        boolean tokenChanged = false;
        if (req.clearBotToken()) {
            entity.encryptedBotToken = null;
            entity.botUsername = null;
            entity.botDisplayName = null;
            tokenChanged = true;
        } else if (req.botToken() != null && !req.botToken().isBlank()) {
            entity.encryptedBotToken = encryptor.encrypt(req.botToken().trim());
            tokenChanged = true;
        }

        if (req.clearProxyPassword()) {
            entity.encryptedProxyPassword = null;
        } else if (req.proxyPassword() != null && !req.proxyPassword().isBlank()) {
            entity.encryptedProxyPassword = encryptor.encrypt(req.proxyPassword());
        }

        entity.enabled = req.enabled();
        entity.apiBaseUrl = apiUrl.isEmpty() ? null : apiUrl;
        entity.proxyType = proxyType;
        entity.proxyHost = "NONE".equals(proxyType) ? null : trimOrNull(req.proxyHost());
        entity.proxyPort = "NONE".equals(proxyType) ? null : req.proxyPort();
        entity.proxyUsername = "NONE".equals(proxyType) ? null : trimOrNull(req.proxyUsername());
        entity.recipientScope = scope;
        entity.coalesceSeconds = req.coalesceSeconds();
        entity.maxFilterIssues = req.maxFilterIssues();
        entity.enableReplyComments = req.enableReplyComments();
        entity.enableStatusActions = req.enableStatusActions();
        entity.updatedAt = Instant.now();
        entity.updatedById = actor != null ? actor.getId() : null;
        if (tokenChanged) {
            entity.lastUpdateId = 0L;
        }

        docs.save(entity);
        return getConfig();
    }

    @Transactional
    public BotInfo testConnection(@Nullable String overrideToken,
                                  @Nullable String apiBaseUrl,
                                  @Nullable String proxyType,
                                  @Nullable String proxyHost,
                                  @Nullable Integer proxyPort,
                                  @Nullable String proxyUsername,
                                  @Nullable String overrideProxyPassword) throws TelegramApiException {
        TelegramConfigEntity stored = findEntity();
        String token = overrideToken != null && !overrideToken.isBlank()
                ? overrideToken.trim()
                : (stored != null ? decryptQuietly(stored.encryptedBotToken) : null);
        if (token == null || token.isBlank()) {
            throw new TelegramApiException(400, i18n.getText("tg.validation.token_required"), null);
        }
        String effectiveProxyType = proxyType != null && !proxyType.isBlank()
                ? proxyType.trim().toUpperCase()
                : (stored != null && stored.proxyType != null ? stored.proxyType : "NONE");
        String proxyPass = overrideProxyPassword != null && !overrideProxyPassword.isBlank()
                ? overrideProxyPassword
                : (stored != null ? decryptQuietly(stored.encryptedProxyPassword) : null);
        TelegramClientConfig cfg = new TelegramClientConfig(
                token,
                apiBaseUrl != null ? apiBaseUrl : (stored != null ? stored.apiBaseUrl : null),
                effectiveProxyType,
                proxyHost != null ? proxyHost : (stored != null ? stored.proxyHost : null),
                proxyPort != null ? proxyPort : (stored != null ? stored.proxyPort : null),
                proxyUsername != null ? proxyUsername : (stored != null ? stored.proxyUsername : null),
                proxyPass
        );
        BotInfo info = botClient.getMe(cfg);
        if (stored != null && (overrideToken == null || overrideToken.isBlank())) {
            stored.botUsername = info.username();
            stored.botDisplayName = info.firstName();
            stored.updatedAt = Instant.now();
            docs.save(stored);
        }
        return info;
    }

    @Transactional
    public void saveBotInfo(BotInfo info) {
        TelegramConfigEntity stored = findEntity();
        if (stored == null) {
            return;
        }
        stored.botUsername = info.username();
        stored.botDisplayName = info.firstName();
        stored.updatedAt = Instant.now();
        docs.save(stored);
    }

    @Transactional
    public void updateLastUpdateId(long updateId) {
        TelegramConfigEntity stored = findEntity();
        if (stored == null || updateId <= stored.lastUpdateId) {
            return;
        }
        stored.lastUpdateId = updateId;
        stored.updatedAt = Instant.now();
        docs.save(stored);
    }

    private @Nullable TelegramConfigEntity findEntity() {
        return docs.query(TelegramConfigEntity.class)
                .filter(Filters.eq("configKey", TelegramConfigEntity.GLOBAL_KEY))
                .first();
    }

    private @Nullable String decryptQuietly(@Nullable String encrypted) {
        if (encrypted == null || encrypted.isBlank()) {
            return null;
        }
        try {
            return encryptor.decrypt(encrypted);
        } catch (Exception e) {
            log.warn("Failed to decrypt Telegram secret: {}", e.getMessage());
            return null;
        }
    }

    private static @Nullable String trimOrNull(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
