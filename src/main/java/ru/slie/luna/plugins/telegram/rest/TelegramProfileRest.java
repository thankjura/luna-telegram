package ru.slie.luna.plugins.telegram.rest;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.plugins.telegram.bot.TelegramApiException;
import ru.slie.luna.plugins.telegram.bot.TelegramBotClient;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.BotInfo;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramClientConfig;
import ru.slie.luna.plugins.telegram.db.TelegramLinkTokenEntity;
import ru.slie.luna.plugins.telegram.db.TelegramUserLinkEntity;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService;
import ru.slie.luna.plugins.telegram.service.TelegramUserLinkService;
import ru.slie.luna.security.AuthenticationContext;
import ru.slie.luna.user.User;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/profile")
public class TelegramProfileRest {
    private final AuthenticationContext auth;
    private final TelegramConfigService configService;
    private final TelegramUserLinkService linkService;
    private final TelegramBotClient botClient;
    private final I18nResolver i18n;

    public TelegramProfileRest(AuthenticationContext auth,
                               TelegramConfigService configService,
                               TelegramUserLinkService linkService,
                               TelegramBotClient botClient,
                               I18nResolver i18n) {
        this.auth = auth;
        this.configService = configService;
        this.linkService = linkService;
        this.botClient = botClient;
        this.i18n = i18n;
    }

    public record ProfileStatusDto(
            boolean botConfigured,
            @Nullable String botUsername,
            boolean linked,
            @Nullable String telegramUsername,
            @Nullable String telegramDisplayName,
            boolean blocked,
            @Nullable Instant mutedUntil,
            @Nullable Instant linkedAt,
            boolean replyCommentsEnabled,
            boolean statusActionsEnabled
    ) {}

    public record LinkTokenDto(String token, String command, @Nullable String deepLink, Instant expiresAt) {}

    public record MuteRequest(@Nullable Integer minutes) {}

    public record TestSendResult(boolean ok, @Nullable String error) {}

    private User requireUser() {
        User user = auth.getCurrentUser();
        if (user == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return user;
    }

    @GetMapping("/status")
    public ProfileStatusDto getStatus() {
        User user = requireUser();
        TelegramConfigService.ConfigSnapshot cfg = configService.getConfig();
        TelegramUserLinkEntity link = linkService.getByUserId(user.getId()).orElse(null);
        String tgDisplay = null;
        if (link != null) {
            String joined = ((link.telegramFirstName != null ? link.telegramFirstName : "") + " " +
                    (link.telegramLastName != null ? link.telegramLastName : "")).trim();
            tgDisplay = joined.isEmpty() ? null : joined;
        }
        return new ProfileStatusDto(
                cfg.isReady(),
                cfg.botUsername(),
                link != null,
                link != null ? link.telegramUsername : null,
                tgDisplay,
                link != null && link.blocked,
                link != null ? link.mutedUntil : null,
                link != null ? link.linkedAt : null,
                cfg.enableReplyComments(),
                cfg.enableStatusActions()
        );
    }

    @PostMapping("/link-token")
    public LinkTokenDto createLinkToken() {
        User user = requireUser();
        TelegramConfigService.ConfigSnapshot cfg = configService.getConfig();
        if (!cfg.isReady()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Telegram bot is not configured");
        }
        String botUsername = cfg.botUsername();
        if (botUsername == null || botUsername.isBlank()) {
            TelegramClientConfig clientCfg = configService.getClientConfig().orElse(null);
            if (clientCfg != null) {
                try {
                    BotInfo info = botClient.getMe(clientCfg);
                    botUsername = info.username();
                    configService.saveBotInfo(info);
                } catch (TelegramApiException ignored) {
                    // Fallback to text command only.
                }
            }
        }
        TelegramLinkTokenEntity entity = linkService.createLinkToken(user);
        String deepLink = botUsername != null && !botUsername.isBlank()
                ? "https://t.me/" + botUsername + "?start=" + entity.token
                : null;
        return new LinkTokenDto(entity.token, "/start " + entity.token, deepLink, entity.expiresAt);
    }

    @PostMapping("/test")
    public TestSendResult sendTest() {
        User user = requireUser();
        TelegramUserLinkEntity link = linkService.getByUserId(user.getId()).orElse(null);
        if (link == null) {
            return new TestSendResult(false, "Telegram account is not linked");
        }
        TelegramClientConfig clientCfg = configService.getClientConfig().orElse(null);
        if (clientCfg == null) {
            return new TestSendResult(false, "Telegram bot is not configured");
        }
        Locale locale = user.getLocale() != null ? user.getLocale() : i18n.getLocale();
        try {
            botClient.sendMessage(clientCfg, link.chatId, i18n.getText(locale, "tg.msg.test_message"), null, null);
            return new TestSendResult(true, null);
        } catch (TelegramApiException e) {
            if (e.isBotBlocked()) {
                linkService.markBlocked(user.getId());
            }
            return new TestSendResult(false, e.getMessage());
        }
    }

    @PutMapping("/mute")
    public ProfileStatusDto setMute(@RequestBody(required = false) MuteRequest request) {
        User user = requireUser();
        Instant mutedUntil = null;
        if (request != null && request.minutes() != null && request.minutes() > 0) {
            int minutes = Math.clamp(request.minutes(), 1, 60 * 24 * 30);
            mutedUntil = Instant.now().plus(Duration.ofMinutes(minutes));
        }
        linkService.setMutedUntil(user.getId(), mutedUntil);
        return getStatus();
    }

    @DeleteMapping("/link")
    public Map<String, Boolean> unlink() {
        User user = requireUser();
        return Map.of("unlinked", linkService.unlinkUser(user.getId()));
    }
}
