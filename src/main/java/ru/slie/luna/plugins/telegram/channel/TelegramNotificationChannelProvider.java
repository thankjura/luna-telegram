package ru.slie.luna.plugins.telegram.channel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.notification.channel.DirectNotification;
import ru.slie.luna.notification.channel.FilterSubscriptionNotification;
import ru.slie.luna.notification.channel.IssueNotificationItem;
import ru.slie.luna.notification.channel.NotificationChannelDeliveryMode;
import ru.slie.luna.notification.channel.NotificationChannelDescriptor;
import ru.slie.luna.notification.channel.NotificationChannelProvider;
import ru.slie.luna.notification.channel.NotificationChannelUserStatus;
import ru.slie.luna.notification.channel.NotificationDeliveryContext;
import ru.slie.luna.notification.channel.NotificationDeliveryException;
import ru.slie.luna.plugins.telegram.bot.TelegramApiException;
import ru.slie.luna.plugins.telegram.bot.TelegramBotClient;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.SendMessageResult;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramClientConfig;
import ru.slie.luna.plugins.telegram.db.TelegramUserLinkEntity;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService;
import ru.slie.luna.plugins.telegram.service.TelegramIcons;
import ru.slie.luna.plugins.telegram.service.TelegramMessageFormatter;
import ru.slie.luna.plugins.telegram.service.TelegramMessageFormatter.FormattedMessage;
import ru.slie.luna.plugins.telegram.service.TelegramUserLinkService;
import ru.slie.luna.user.User;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class TelegramNotificationChannelProvider implements NotificationChannelProvider {
    public static final String CHANNEL_KEY = "telegram";
    private static final Logger log = LoggerFactory.getLogger(TelegramNotificationChannelProvider.class);

    private final TelegramConfigService configService;
    private final TelegramUserLinkService linkService;
    private final TelegramMessageFormatter formatter;
    private final TelegramBotClient botClient;
    private final I18nResolver i18n;

    public TelegramNotificationChannelProvider(TelegramConfigService configService,
                                               TelegramUserLinkService linkService,
                                               TelegramMessageFormatter formatter,
                                               TelegramBotClient botClient,
                                               I18nResolver i18n) {
        this.configService = configService;
        this.linkService = linkService;
        this.formatter = formatter;
        this.botClient = botClient;
        this.i18n = i18n;
    }

    @Override
    public NotificationChannelDescriptor getDescriptor(Locale locale) {
        TelegramConfigService.ConfigSnapshot cfg = configService.getConfig();
        return new NotificationChannelDescriptor(
                CHANNEL_KEY,
                text(locale, "tg.channel.name", "Telegram"),
                text(locale, "tg.channel.description", "Telegram notifications"),
                TelegramIcons.TELEGRAM_MASK_ICON,
                100,
                true,
                true,
                cfg.recipientScope(),
                NotificationChannelDeliveryMode.IMMEDIATE,
                Duration.ofSeconds(cfg.coalesceSeconds())
        );
    }

    @Override
    public boolean isAvailable() {
        return configService.getConfig().isReady();
    }

    @Override
    public Map<Long, NotificationChannelUserStatus> getUserStatuses(Collection<User> users, Locale locale) {
        Map<Long, NotificationChannelUserStatus> out = new HashMap<>();
        if (users == null || users.isEmpty()) {
            return out;
        }
        List<Long> ids = users.stream().map(User::getId).toList();
        Map<Long, TelegramUserLinkEntity> links = linkService.getLinksForUsers(ids);
        String unlinkedHint = text(locale, "tg.channel.status.unlinked", "Link your Telegram account");
        String blockedHint = text(locale, "tg.channel.status.blocked", "Bot is blocked in Telegram");

        for (User user : users) {
            if (user == null || user.getId() == null) {
                continue;
            }
            TelegramUserLinkEntity link = links.get(user.getId());
            if (link == null) {
                out.put(user.getId(), NotificationChannelUserStatus.unconfigured(unlinkedHint, "profileTelegramSettings"));
            } else if (link.blocked) {
                out.put(user.getId(), NotificationChannelUserStatus.unconfigured(blockedHint, "profileTelegramSettings"));
            } else {
                out.put(user.getId(), NotificationChannelUserStatus.ready());
            }
        }
        return out;
    }

    @Override
    public void deliverIssueEvents(User recipient, List<IssueNotificationItem> events, NotificationDeliveryContext context)
            throws NotificationDeliveryException {
        if (events == null || events.isEmpty()) {
            return;
        }
        TelegramUserLinkEntity link = resolveActiveLink(recipient);
        if (link == null) {
            return;
        }
        TelegramConfigService.ConfigSnapshot cfg = configService.getConfig();
        TelegramClientConfig clientCfg = requireClientConfig(cfg);

        List<FormattedMessage> messages = formatter.formatIssueEvents(events, context.recipientLocale(), cfg.enableStatusActions());
        for (FormattedMessage msg : messages) {
            SendMessageResult sent = send(recipient.getId(), clientCfg, link.chatId, msg);
            if (sent != null && msg.issueId() != null) {
                try {
                    linkService.recordMessageLink(link.chatId, sent.messageId(), msg.issueId(), msg.issueKey(), msg.commentId());
                } catch (RuntimeException e) {
                    log.warn("Failed to record Telegram message link for issue {}", msg.issueKey(), e);
                }
            }
        }
    }

    @Override
    public void deliverFilterSubscription(User recipient,
                                          FilterSubscriptionNotification notification,
                                          NotificationDeliveryContext context) throws NotificationDeliveryException {
        if (notification == null) {
            return;
        }
        TelegramUserLinkEntity link = resolveActiveLink(recipient);
        if (link == null) {
            return;
        }
        TelegramConfigService.ConfigSnapshot cfg = configService.getConfig();
        TelegramClientConfig clientCfg = requireClientConfig(cfg);

        FormattedMessage msg = formatter.formatFilterSubscription(notification, context.recipientLocale(), cfg.maxFilterIssues());
        send(recipient.getId(), clientCfg, link.chatId, msg);
    }

    @Override
    public void deliverDirect(User recipient, DirectNotification notification, NotificationDeliveryContext context)
            throws NotificationDeliveryException {
        if (notification == null) {
            return;
        }
        TelegramUserLinkEntity link = resolveActiveLink(recipient);
        if (link == null) {
            return;
        }
        TelegramConfigService.ConfigSnapshot cfg = configService.getConfig();
        TelegramClientConfig clientCfg = requireClientConfig(cfg);

        FormattedMessage msg = formatter.formatDirect(notification, context.recipientLocale());
        SendMessageResult sent = send(recipient.getId(), clientCfg, link.chatId, msg);
        if (sent != null && msg.issueId() != null) {
            try {
                linkService.recordMessageLink(link.chatId, sent.messageId(), msg.issueId(), msg.issueKey(), null);
            } catch (RuntimeException e) {
                log.warn("Failed to record Telegram message link for direct notification issue {}", msg.issueKey(), e);
            }
        }
    }

    private TelegramUserLinkEntity resolveActiveLink(User recipient) {
        if (recipient == null || recipient.getId() == null) {
            return null;
        }
        TelegramUserLinkEntity link = linkService.getByUserId(recipient.getId()).orElse(null);
        if (link == null || link.blocked || linkService.isMuted(link)) {
            return null;
        }
        return link;
    }

    private TelegramClientConfig requireClientConfig(TelegramConfigService.ConfigSnapshot cfg)
            throws NotificationDeliveryException {
        if (!cfg.isReady()) {
            throw new NotificationDeliveryException("Telegram bot is not configured or disabled", true, Duration.ofMinutes(5));
        }
        return configService.getClientConfig()
                .orElseThrow(() -> new NotificationDeliveryException("Telegram bot token could not be decrypted", false));
    }

    private SendMessageResult send(Long userId,
                                   TelegramClientConfig clientCfg,
                                   long chatId,
                                   FormattedMessage msg) throws NotificationDeliveryException {
        try {
            return botClient.sendMessage(clientCfg, chatId, msg.html(), msg.replyMarkup(), null);
        } catch (TelegramApiException e) {
            if (e.isBotBlocked()) {
                log.info("Marking Telegram link for user {} as blocked: {}", userId, e.getMessage());
                linkService.markBlocked(userId);
                throw new NotificationDeliveryException("Telegram bot blocked by user: " + e.getMessage(), e, false);
            }
            Duration retryAfter = e.getRetryAfterSeconds() != null && e.getRetryAfterSeconds() > 0
                    ? Duration.ofSeconds(e.getRetryAfterSeconds())
                    : null;
            throw new NotificationDeliveryException(e.getMessage(), e, e.isRetryable(), retryAfter);
        }
    }

    private String text(Locale locale, String key, String fallback) {
        String value = i18n.getText(locale, key);
        return value == null || value.isBlank() || key.equals(value) ? fallback : value;
    }
}
