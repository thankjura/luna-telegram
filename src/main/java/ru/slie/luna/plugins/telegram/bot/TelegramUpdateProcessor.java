package ru.slie.luna.plugins.telegram.bot;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import ru.slie.luna.issue.Issue;
import ru.slie.luna.issue.IssueManager;
import ru.slie.luna.issue.TransitionService;
import ru.slie.luna.issue.comment.Comment;
import ru.slie.luna.issue.comment.CommentManager;
import ru.slie.luna.issue.workflow.action.WorkflowAction;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.permission.PermissionKey;
import ru.slie.luna.permission.PermissionManager;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.*;
import ru.slie.luna.plugins.telegram.db.TelegramMessageLinkEntity;
import ru.slie.luna.plugins.telegram.db.TelegramUserLinkEntity;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService;
import ru.slie.luna.plugins.telegram.service.TelegramMessageFormatter;
import ru.slie.luna.plugins.telegram.service.TelegramUserLinkService;
import ru.slie.luna.security.AuthenticationContext;
import ru.slie.luna.system.ApplicationProperties;
import ru.slie.luna.user.User;
import ru.slie.luna.user.UserManager;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Processes incoming Telegram updates: deep-link onboarding, commands, reply-to-comment,
 * and one-click workflow transitions via inline buttons.
 */
@Component
public class TelegramUpdateProcessor {
    private static final Logger log = LoggerFactory.getLogger(TelegramUpdateProcessor.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final TelegramConfigService configService;
    private final TelegramUserLinkService linkService;
    private final TelegramBotClient botClient;
    private final UserManager userManager;
    private final IssueManager issueManager;
    private final CommentManager commentManager;
    private final TransitionService transitionService;
    private final PermissionManager permissionManager;
    private final AuthenticationContext authenticationContext;
    private final ApplicationProperties applicationProperties;
    private final I18nResolver i18n;

    public TelegramUpdateProcessor(TelegramConfigService configService,
                                   TelegramUserLinkService linkService,
                                   TelegramBotClient botClient,
                                   UserManager userManager,
                                   IssueManager issueManager,
                                   CommentManager commentManager,
                                   TransitionService transitionService,
                                   PermissionManager permissionManager,
                                   AuthenticationContext authenticationContext,
                                   ApplicationProperties applicationProperties,
                                   I18nResolver i18n) {
        this.configService = configService;
        this.linkService = linkService;
        this.botClient = botClient;
        this.userManager = userManager;
        this.issueManager = issueManager;
        this.commentManager = commentManager;
        this.transitionService = transitionService;
        this.permissionManager = permissionManager;
        this.authenticationContext = authenticationContext;
        this.applicationProperties = applicationProperties;
        this.i18n = i18n;
    }

    public void process(TelegramUpdate update, TelegramClientConfig clientCfg, TelegramConfigService.ConfigSnapshot cfg) {
        if (update == null) {
            return;
        }
        try {
            if (update.callbackQuery() != null) {
                handleCallbackQuery(update.callbackQuery(), clientCfg, cfg);
            } else if (update.message() != null) {
                handleMessage(update.message(), clientCfg, cfg);
            }
        } catch (Exception e) {
            log.warn("Failed to process Telegram update {}", update.updateId(), e);
        }
    }

    private void handleMessage(TelegramMessage message, TelegramClientConfig clientCfg, TelegramConfigService.ConfigSnapshot cfg) {
        if (message.chat() == null || !"private".equals(message.chat().type())) {
            return;
        }
        long chatId = message.chat().id();
        String text = message.text() != null ? message.text().trim() : "";
        if (text.isEmpty()) {
            return;
        }

        if (text.startsWith("/")) {
            handleCommand(chatId, message, text, clientCfg);
            return;
        }

        if (message.replyToMessage() != null) {
            handleReplyComment(chatId, message, text, clientCfg, cfg);
        }
    }

    private void handleCommand(long chatId, TelegramMessage message, String text, TelegramClientConfig clientCfg) {
        String[] parts = text.split("\\s+", 2);
        String cmd = parts[0].toLowerCase(Locale.ROOT);
        int atIdx = cmd.indexOf('@');
        if (atIdx != -1) {
            cmd = cmd.substring(0, atIdx);
        }
        String arg = parts.length > 1 ? parts[1].trim() : "";

        TelegramUserLinkEntity existingLink = linkService.getByChatId(chatId).orElse(null);
        User linkedUser = existingLink != null ? userManager.getById(existingLink.userId).orElse(null) : null;
        Locale locale = resolveLocale(linkedUser, message.from());

        switch (cmd) {
            case "/start" -> {
                if (!arg.isEmpty()) {
                    Optional<TelegramUserLinkEntity> linked = linkService.completeLink(arg, chatId, message.from());
                    if (linked.isPresent()) {
                        log.info("Linked Telegram chat {} to Luna user {}", chatId, linked.get().userId);
                        User user = userManager.getById(linked.get().userId).orElse(null);
                        Locale userLocale = resolveLocale(user, message.from());
                        String name = user != null ? displayName(user) : "#" + linked.get().userId;
                        sendQuietly(clientCfg, chatId, i18n.getText(userLocale, "tg.bot.welcome", TelegramMessageFormatter.escapeHtml(name)), null, null);
                    } else {
                        log.warn("Rejected invalid or expired Telegram link token from chat {}", chatId);
                        sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.token_invalid"), null, null);
                    }
                } else if (linkedUser != null) {
                    sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.already_linked",
                            TelegramMessageFormatter.escapeHtml(displayName(linkedUser))), null, null);
                } else {
                    sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.not_linked"), null, null);
                }
            }
            case "/status" -> {
                if (existingLink == null || linkedUser == null) {
                    sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.not_linked"), null, null);
                    return;
                }
                String state = linkService.isMuted(existingLink)
                        ? i18n.getText(locale, "tg.bot.status_muted", formatInstant(existingLink.mutedUntil, linkedUser))
                        : i18n.getText(locale, "tg.bot.status_active");
                sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.status_linked",
                        TelegramMessageFormatter.escapeHtml(displayName(linkedUser)), state), null, null);
            }
            case "/unlink" -> {
                if (linkService.unlinkByChatId(chatId)) {
                    sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.unlinked"), null, null);
                } else {
                    sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.not_linked"), null, null);
                }
            }
            case "/mute" -> {
                if (existingLink == null || linkedUser == null) {
                    sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.not_linked"), null, null);
                    return;
                }
                Duration duration = parseMuteDuration(arg);
                if (duration == null) {
                    sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.mute_usage"), null, null);
                    return;
                }
                Instant until = Instant.now().plus(duration);
                linkService.setMutedUntil(existingLink.userId, until);
                sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.muted", formatInstant(until, linkedUser)), null, null);
            }
            case "/unmute" -> {
                if (existingLink == null || linkedUser == null) {
                    sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.not_linked"), null, null);
                    return;
                }
                linkService.setMutedUntil(existingLink.userId, null);
                sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.unmuted"), null, null);
            }
            case "/help" -> sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.help"), null, null);
            default -> {
                // Ignore unknown commands cleanly.
            }
        }
    }

    private void handleReplyComment(long chatId,
                                    TelegramMessage message,
                                    String text,
                                    TelegramClientConfig clientCfg,
                                    TelegramConfigService.ConfigSnapshot cfg) {
        TelegramUserLinkEntity link = linkService.getByChatId(chatId).orElse(null);
        User user = link != null ? userManager.getById(link.userId).orElse(null) : null;
        Locale locale = resolveLocale(user, message.from());

        if (link == null || user == null || !user.isActive()) {
            sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.not_linked"), null, message.messageId());
            return;
        }
        if (!cfg.enableReplyComments()) {
            sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.reply_disabled"), null, message.messageId());
            return;
        }

        TelegramMessageLinkEntity msgLink = linkService.findMessageLink(chatId, message.replyToMessage().messageId()).orElse(null);
        if (msgLink == null) {
            return;
        }

        Issue issue = issueManager.getById(msgLink.issueId).orElse(null);
        if (issue == null) {
            sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.issue_not_found"), null, message.messageId());
            return;
        }
        if (!permissionManager.hasPermission(PermissionKey.BROWSE_PROJECT, user, issue)) {
            sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.no_browse_permission"), null, message.messageId());
            return;
        }
        if (!permissionManager.hasPermission(PermissionKey.CREATE_COMMENTS, user, issue)) {
            sendQuietly(clientCfg, chatId, i18n.getText(locale, "tg.bot.no_comment_permission"), null, message.messageId());
            return;
        }

        try {
            Comment created = runAsUser(user, () -> commentManager.create(user, issue, text, msgLink.commentId, true, true));
            SendMessageResult sent = sendQuietly(clientCfg, chatId,
                    i18n.getText(locale, "tg.bot.comment_added", TelegramMessageFormatter.escapeHtml(issue.getKey())),
                    null, message.messageId());
            if (sent != null && created != null) {
                linkService.recordMessageLink(chatId, sent.messageId(), issue.getId(), issue.getKey(), created.getId());
            }
        } catch (Exception e) {
            sendQuietly(clientCfg, chatId,
                    i18n.getText(locale, "tg.bot.comment_failed", TelegramMessageFormatter.escapeHtml(String.valueOf(e.getMessage()))),
                    null, message.messageId());
        }
    }

    private void handleCallbackQuery(TelegramCallbackQuery query,
                                     TelegramClientConfig clientCfg,
                                     TelegramConfigService.ConfigSnapshot cfg) {
        String data = query.data();
        if (data == null || query.message() == null || query.message().chat() == null) {
            return;
        }
        long chatId = query.message().chat().id();
        long messageId = query.message().messageId();

        TelegramUserLinkEntity link = linkService.getByChatId(chatId).orElse(null);
        User user = link != null ? userManager.getById(link.userId).orElse(null) : null;
        Locale locale = resolveLocale(user, query.from());

        if (link == null || user == null || !user.isActive()) {
            answerQuietly(clientCfg, query.id(), i18n.getText(locale, "tg.bot.not_linked"), true);
            return;
        }
        if (!cfg.enableStatusActions()) {
            answerQuietly(clientCfg, query.id(), i18n.getText(locale, "tg.bot.status_disabled"), true);
            return;
        }

        if (data.startsWith("st:list:")) {
            Long issueId = parseLong(data.substring("st:list:".length()));
            if (issueId != null) {
                showStatusActions(query.id(), chatId, messageId, user, issueId, locale, clientCfg);
            }
        } else if (data.startsWith("st:back:")) {
            Long issueId = parseLong(data.substring("st:back:".length()));
            if (issueId != null) {
                restoreDefaultKeyboard(chatId, messageId, issueId, locale, clientCfg);
                answerQuietly(clientCfg, query.id(), null, false);
            }
        } else if (data.startsWith("st:do:")) {
            String[] parts = data.substring("st:do:".length()).split(":");
            if (parts.length == 2) {
                Long issueId = parseLong(parts[0]);
                Integer actionId = parseInt(parts[1]);
                if (issueId != null && actionId != null) {
                    executeTransition(query.id(), chatId, messageId, user, issueId, actionId, locale, clientCfg);
                }
            }
        }
    }

    private void showStatusActions(String callbackId,
                                   long chatId,
                                   long messageId,
                                   User user,
                                   Long issueId,
                                   Locale locale,
                                   TelegramClientConfig clientCfg) {
        Issue issue = issueManager.getById(issueId).orElse(null);
        if (issue == null) {
            answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.issue_not_found"), true);
            return;
        }
        if (!permissionManager.hasPermission(PermissionKey.BROWSE_PROJECT, user, issue)) {
            answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.no_browse_permission"), true);
            return;
        }
        if (!permissionManager.hasPermission(PermissionKey.TRANSITION_ISSUES, user, issue)) {
            answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.no_transition_permission"), true);
            return;
        }

        List<WorkflowAction> actions = runAsUserQuietly(user, () -> transitionService.getAvailableActions(user, issue));
        if (actions == null || actions.isEmpty()) {
            answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.no_actions"), true);
            return;
        }

        List<List<InlineKeyboardButton>> rows = new ArrayList<>();
        for (WorkflowAction action : actions) {
            boolean needsFields = needsFields(user, issue, action);
            String label = action.getName() + (needsFields ? " ↗" : "");
            if (needsFields) {
                String url = issueUrl(issue.getKey());
                if (url != null) {
                    rows.add(List.of(InlineKeyboardButton.urlButton(label, url)));
                    continue;
                }
            }
            rows.add(List.of(InlineKeyboardButton.callbackButton(label, "st:do:" + issueId + ":" + action.getId())));
        }
        rows.add(List.of(InlineKeyboardButton.callbackButton("← " + i18n.getText(locale, "tg.msg.back_button"), "st:back:" + issueId)));

        editMarkupQuietly(clientCfg, chatId, messageId, new InlineKeyboardMarkup(rows));
        answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.select_status"), false);
    }

    private void executeTransition(String callbackId,
                                   long chatId,
                                   long messageId,
                                   User user,
                                   Long issueId,
                                   int actionId,
                                   Locale locale,
                                   TelegramClientConfig clientCfg) {
        Issue issue = issueManager.getById(issueId).orElse(null);
        if (issue == null) {
            answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.issue_not_found"), true);
            return;
        }
        if (!permissionManager.hasPermission(PermissionKey.BROWSE_PROJECT, user, issue)) {
            answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.no_browse_permission"), true);
            return;
        }
        if (!permissionManager.hasPermission(PermissionKey.TRANSITION_ISSUES, user, issue)) {
            answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.no_transition_permission"), true);
            return;
        }

        WorkflowAction action = runAsUserQuietly(user, () -> transitionService.getAvailableAction(user, issue, actionId).orElse(null));
        if (action == null) {
            answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.no_actions"), true);
            restoreDefaultKeyboard(chatId, messageId, issueId, locale, clientCfg);
            return;
        }
        if (needsFields(user, issue, action)) {
            answerQuietly(clientCfg, callbackId, i18n.getText(locale, "tg.bot.transition_needs_fields"), true);
            return;
        }

        try {
            runAsUserVoid(user, () -> transitionService.transitIssue(user, issue, actionId));
            restoreDefaultKeyboard(chatId, messageId, issueId, locale, clientCfg);
            String msg = i18n.getText(locale, "tg.bot.transition_done",
                    TelegramMessageFormatter.escapeHtml(issue.getKey()),
                    TelegramMessageFormatter.escapeHtml(action.getName()));
            answerQuietly(clientCfg, callbackId, action.getName(), false);
            SendMessageResult sent = sendQuietly(clientCfg, chatId, msg, null, messageId);
            if (sent != null) {
                linkService.recordMessageLink(chatId, sent.messageId(), issue.getId(), issue.getKey(), null);
            }
        } catch (Exception e) {
            answerQuietly(clientCfg, callbackId,
                    i18n.getText(locale, "tg.bot.transition_failed", String.valueOf(e.getMessage())), true);
        }
    }

    private boolean needsFields(User user, Issue issue, WorkflowAction action) {
        if (action.getScreenId() != null) {
            return true;
        }
        Set<String> required = runAsUserQuietly(user, () -> transitionService.getRequiredFields(user, issue, action.getId()));
        return required != null && !required.isEmpty();
    }

    private void restoreDefaultKeyboard(long chatId, long messageId, Long issueId, Locale locale, TelegramClientConfig clientCfg) {
        Issue issue = issueManager.getById(issueId).orElse(null);
        List<InlineKeyboardButton> row = new ArrayList<>();
        if (issue != null) {
            String url = issueUrl(issue.getKey());
            if (url != null) {
                row.add(InlineKeyboardButton.urlButton(i18n.getText(locale, "tg.msg.open_issue"), url));
            }
        }
        row.add(InlineKeyboardButton.callbackButton(i18n.getText(locale, "tg.msg.status_button"), "st:list:" + issueId));
        editMarkupQuietly(clientCfg, chatId, messageId, new InlineKeyboardMarkup(List.of(row)));
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private <T> T runAsUser(User user, ThrowingSupplier<T> action) throws Exception {
        User prev = authenticationContext.getCurrentUser();
        authenticationContext.setCurrentUser(user);
        try {
            return action.get();
        } finally {
            authenticationContext.setCurrentUser(prev);
        }
    }

    private void runAsUserVoid(User user, ThrowingRunnable action) throws Exception {
        User prev = authenticationContext.getCurrentUser();
        authenticationContext.setCurrentUser(user);
        try {
            action.run();
        } finally {
            authenticationContext.setCurrentUser(prev);
        }
    }

    private <T> @Nullable T runAsUserQuietly(User user, ThrowingSupplier<T> action) {
        try {
            return runAsUser(user, action);
        } catch (Exception e) {
            log.warn("Action failed for user {}", user.getId(), e);
            return null;
        }
    }

    private @Nullable SendMessageResult sendQuietly(TelegramClientConfig clientCfg,
                                                    long chatId,
                                                    String html,
                                                    @Nullable InlineKeyboardMarkup markup,
                                                    @Nullable Long replyToMessageId) {
        try {
            return botClient.sendMessage(clientCfg, chatId, html, markup, replyToMessageId);
        } catch (TelegramApiException e) {
            log.warn("Failed to send Telegram reply to chat {}: {}", chatId, e.getMessage());
            return null;
        }
    }

    private void editMarkupQuietly(TelegramClientConfig clientCfg, long chatId, long messageId, InlineKeyboardMarkup markup) {
        try {
            botClient.editMessageReplyMarkup(clientCfg, chatId, messageId, markup);
        } catch (TelegramApiException e) {
            log.warn("Failed to update Telegram keyboard for chat {} message {}: {}", chatId, messageId, e.getMessage());
        }
    }

    private void answerQuietly(TelegramClientConfig clientCfg, String callbackId, @Nullable String text, boolean showAlert) {
        try {
            botClient.answerCallbackQuery(clientCfg, callbackId, text, showAlert);
        } catch (TelegramApiException e) {
            log.warn("Failed to answer Telegram callback {}: {}", callbackId, e.getMessage());
        }
    }

    private @Nullable String issueUrl(String issueKey) {
        String base = applicationProperties.getBaseUrl();
        if (base == null || base.isBlank() || issueKey == null || issueKey.isBlank()) {
            return null;
        }
        String url = base.replaceAll("/+$", "") + "/view/" + issueKey;
        return TelegramMessageFormatter.isTelegramSafeUrl(url) ? url : null;
    }

    private Locale resolveLocale(@Nullable User user, @Nullable TelegramUser tgUser) {
        if (user != null && user.getLocale() != null) {
            return user.getLocale();
        }
        if (tgUser != null && tgUser.languageCode() != null && tgUser.languageCode().toLowerCase(Locale.ROOT).startsWith("ru")) {
            return Locale.forLanguageTag("ru");
        }
        return i18n.getLocale();
    }

    private static String displayName(User user) {
        return user.getDisplayName() != null && !user.getDisplayName().isBlank() ? user.getDisplayName() : user.getLogin();
    }

    private static String formatInstant(Instant instant, User user) {
        ZoneId zone = user.getTimeZone() != null ? user.getTimeZone() : ZoneId.systemDefault();
        return TIME_FMT.withZone(zone).format(instant);
    }

    static @Nullable Duration parseMuteDuration(String arg) {
        if (arg == null || arg.isBlank()) {
            return Duration.ofHours(1);
        }
        return switch (arg.trim().toLowerCase(Locale.ROOT)) {
            case "30m" -> Duration.ofMinutes(30);
            case "1h" -> Duration.ofHours(1);
            case "2h" -> Duration.ofHours(2);
            case "4h" -> Duration.ofHours(4);
            case "8h" -> Duration.ofHours(8);
            case "24h", "1d" -> Duration.ofHours(24);
            default -> null;
        };
    }

    private static @Nullable Long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static @Nullable Integer parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
