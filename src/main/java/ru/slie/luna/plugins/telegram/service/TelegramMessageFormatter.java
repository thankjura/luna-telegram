package ru.slie.luna.plugins.telegram.service;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import ru.slie.luna.event.type.IssueEventType;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.notification.channel.DirectNotification;
import ru.slie.luna.notification.channel.FilterSubscriptionNotification;
import ru.slie.luna.notification.channel.IssueNotificationItem;
import ru.slie.luna.notification.channel.NotificationFieldChange;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.InlineKeyboardButton;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.InlineKeyboardMarkup;
import ru.slie.luna.user.User;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Formats Luna notifications into Telegram Bot API HTML messages (safe escaping, 4096-char cap).
 */
@Component
public class TelegramMessageFormatter {
    static final int MAX_MESSAGE_LENGTH = 3800;
    private static final int MAX_COMMENT_LENGTH = 600;
    private static final int MAX_FIELD_VALUE_LENGTH = 160;
    private static final Pattern IPV4_PATTERN = Pattern.compile("\\d{1,3}(?:\\.\\d{1,3}){3}");

    private final I18nResolver i18n;

    public TelegramMessageFormatter(I18nResolver i18n) {
        this.i18n = i18n;
    }

    public record FormattedMessage(
            String html,
            @Nullable InlineKeyboardMarkup replyMarkup,
            @Nullable Long issueId,
            @Nullable String issueKey,
            @Nullable Long commentId
    ) {}

    public List<FormattedMessage> formatIssueEvents(List<IssueNotificationItem> items,
                                                    Locale locale,
                                                    boolean enableStatusActions) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        Map<String, List<IssueNotificationItem>> byIssue = new LinkedHashMap<>();
        for (IssueNotificationItem item : items) {
            String groupKey = item.issueId() != null ? "id:" + item.issueId() : "ev:" + item.eventId();
            byIssue.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(item);
        }

        List<FormattedMessage> out = new ArrayList<>(byIssue.size());
        for (List<IssueNotificationItem> group : byIssue.values()) {
            IssueNotificationItem first = group.getFirst();
            IssueNotificationItem last = group.getLast();
            boolean deleted = last.eventType() != null && IssueEventType.DELETED_ID.equals(last.eventType().getBaseEventTypeId());

            StringBuilder sb = new StringBuilder();
            String issueKey = last.issueKey() != null ? last.issueKey() : first.issueKey();
            String issueSummary = last.issueSummary() != null ? last.issueSummary() : first.issueSummary();
            String issueUrl = last.issueUrl() != null ? last.issueUrl() : first.issueUrl();

            if (issueKey != null) {
                if (isTelegramSafeUrl(issueUrl) && !deleted) {
                    sb.append("<a href=\"").append(escapeAttr(issueUrl)).append("\"><b>")
                            .append(escapeHtml(issueKey)).append("</b></a>");
                } else {
                    sb.append("<b>").append(escapeHtml(issueKey)).append("</b>");
                }
                if (issueSummary != null && !issueSummary.isBlank()) {
                    sb.append(" — ").append(escapeHtml(issueSummary));
                }
                sb.append("\n");
            }

            if (group.size() > 1) {
                sb.append("<i>").append(escapeHtml(i18n.getText(locale, "tg.msg.batch_events", String.valueOf(group.size()))))
                        .append("</i>\n");
            }

            Long lastCommentId = null;
            for (IssueNotificationItem item : group) {
                sb.append("\n");
                String actor = actorName(item.actors());
                String header = eventHeader(item, locale);
                if (!actor.isEmpty()) {
                    sb.append("<b>").append(escapeHtml(actor)).append("</b> · ");
                }
                sb.append(escapeHtml(header)).append("\n");

                if (!item.changes().isEmpty()) {
                    for (NotificationFieldChange ch : item.changes()) {
                        String from = ch.from() != null && !ch.from().isBlank() ? truncate(ch.from(), MAX_FIELD_VALUE_LENGTH) : "—";
                        String to = ch.to() != null && !ch.to().isBlank() ? truncate(ch.to(), MAX_FIELD_VALUE_LENGTH) : "—";
                        sb.append("• ").append(escapeHtml(ch.fieldName())).append(": ")
                                .append(escapeHtml(from)).append(" → <b>").append(escapeHtml(to)).append("</b>\n");
                    }
                }

                if (item.comment() != null) {
                    if (item.comment().id() != null) {
                        lastCommentId = item.comment().id();
                    }
                    String text = item.comment().text();
                    if (text != null && !text.isBlank()) {
                        sb.append("<blockquote>").append(escapeHtml(truncate(text.trim(), MAX_COMMENT_LENGTH))).append("</blockquote>\n");
                    }
                }

                if (item.worklog() != null && item.worklog().timeSpent() != null) {
                    long minutes = item.worklog().timeSpent().toMinutes();
                    String wlText = (minutes >= 60 ? (minutes / 60) + "h " : "") + (minutes % 60) + "m";
                    sb.append("• ").append(escapeHtml(wlText));
                    if (item.worklog().comment() != null && !item.worklog().comment().isBlank()) {
                        sb.append(" — ").append(escapeHtml(truncate(item.worklog().comment().trim(), 200)));
                    }
                    sb.append("\n");
                }
            }

            InlineKeyboardMarkup markup = null;
            List<InlineKeyboardButton> row = new ArrayList<>();
            if (isTelegramSafeUrl(issueUrl) && !deleted) {
                row.add(InlineKeyboardButton.urlButton(i18n.getText(locale, "tg.msg.open_issue"), issueUrl));
            }
            if (enableStatusActions && !deleted && last.issueId() != null) {
                row.add(InlineKeyboardButton.callbackButton(i18n.getText(locale, "tg.msg.status_button"), "st:list:" + last.issueId()));
            }
            if (!row.isEmpty()) {
                markup = new InlineKeyboardMarkup(List.of(row));
            }

            out.add(new FormattedMessage(
                    truncateHtml(sb.toString().trim(), MAX_MESSAGE_LENGTH),
                    markup,
                    deleted ? null : last.issueId(),
                    issueKey,
                    lastCommentId
            ));
        }
        return out;
    }

    public FormattedMessage formatFilterSubscription(FilterSubscriptionNotification notification,
                                                     Locale locale,
                                                     int maxIssues) {
        StringBuilder sb = new StringBuilder();
        sb.append("<b>").append(escapeHtml(notification.subscriptionName())).append("</b>");
        sb.append(" (").append(notification.totalIssues()).append(")\n");

        List<FilterSubscriptionNotification.IssueSummary> issues = notification.issues();
        if (issues.isEmpty()) {
            sb.append("\n").append(escapeHtml(i18n.getText(locale, "tg.msg.empty_filter")));
        } else {
            int limit = Math.clamp(maxIssues, 1, 25);
            int shown = Math.min(limit, issues.size());
            sb.append("\n");
            for (int i = 0; i < shown; i++) {
                FilterSubscriptionNotification.IssueSummary issue = issues.get(i);
                sb.append("• ");
                if (isTelegramSafeUrl(issue.url())) {
                    sb.append("<a href=\"").append(escapeAttr(issue.url())).append("\"><b>")
                            .append(escapeHtml(issue.key())).append("</b></a>");
                } else {
                    sb.append("<b>").append(escapeHtml(issue.key())).append("</b>");
                }
                if (issue.summary() != null && !issue.summary().isBlank()) {
                    sb.append(" — ").append(escapeHtml(truncate(issue.summary(), 120)));
                }
                sb.append("\n");
            }
            long remaining = notification.totalIssues() - shown;
            if (remaining > 0) {
                sb.append("\n<i>").append(escapeHtml(i18n.getText(locale, "tg.msg.more_issues", String.valueOf(remaining))))
                        .append("</i>");
            }
        }

        InlineKeyboardMarkup markup = null;
        if (isTelegramSafeUrl(notification.filterUrl())) {
            markup = new InlineKeyboardMarkup(List.of(List.of(
                    InlineKeyboardButton.urlButton(i18n.getText(locale, "tg.msg.open_filter"), notification.filterUrl())
            )));
        }
        return new FormattedMessage(truncateHtml(sb.toString().trim(), MAX_MESSAGE_LENGTH), markup, null, null, null);
    }

    public FormattedMessage formatDirect(DirectNotification notification, Locale locale) {
        StringBuilder sb = new StringBuilder();
        if (notification.title() != null && !notification.title().isBlank()) {
            sb.append("<b>").append(escapeHtml(notification.title())).append("</b>\n\n");
        }
        sb.append(escapeHtml(notification.message()));

        InlineKeyboardMarkup markup = null;
        if (isTelegramSafeUrl(notification.targetUrl())) {
            markup = new InlineKeyboardMarkup(List.of(List.of(
                    InlineKeyboardButton.urlButton(i18n.getText(locale, "tg.msg.open_in_luna"), notification.targetUrl())
            )));
        }
        return new FormattedMessage(truncateHtml(sb.toString().trim(), MAX_MESSAGE_LENGTH), markup,
                notification.issue() != null ? notification.issue().getId() : null,
                notification.issue() != null ? notification.issue().getKey() : null,
                null);
    }

    private String eventHeader(IssueNotificationItem item, Locale locale) {
        if (item.eventType() == null) {
            return i18n.getText(locale, "tg.msg.issue_updated");
        }
        Long base = item.eventType().getBaseEventTypeId();
        if (IssueEventType.CREATED_ID.equals(base)) return i18n.getText(locale, "tg.msg.issue_created");
        if (IssueEventType.DELETED_ID.equals(base)) return i18n.getText(locale, "tg.msg.issue_deleted");
        if (IssueEventType.COMMENT_MENTIONED_ID.equals(base)) return i18n.getText(locale, "tg.msg.comment_mentioned");
        if (IssueEventType.COMMENT_REPLIED_ID.equals(base)) return i18n.getText(locale, "tg.msg.comment_replied");
        if (IssueEventType.COMMENT_REACTED_ID.equals(base)) return i18n.getText(locale, "tg.msg.comment_reacted");
        if (IssueEventType.COMMENT_EDITED_ID.equals(base)) return i18n.getText(locale, "tg.msg.comment_edited");
        if (IssueEventType.COMMENT_DELETED_ID.equals(base)) return i18n.getText(locale, "tg.msg.comment_deleted");
        if (IssueEventType.COMMENTED_ID.equals(base)) return i18n.getText(locale, "tg.msg.comment_added");
        if (IssueEventType.WORKLOG_CREATED_ID.equals(base)) return i18n.getText(locale, "tg.msg.worklog_added");
        return i18n.getText(locale, "tg.msg.issue_updated");
    }

    private static String actorName(List<User> actors) {
        if (actors == null || actors.isEmpty()) {
            return "";
        }
        User first = actors.getFirst();
        if (first == null) {
            return "";
        }
        return first.getDisplayName() != null && !first.getDisplayName().isBlank()
                ? first.getDisplayName()
                : (first.getLogin() != null ? first.getLogin() : "");
    }

    /**
     * Checks whether a URL is accepted by the Telegram Bot API for inline keyboard buttons and links.
     * Telegram rejects non-HTTP(S) schemes, localhost, private/loopback IP literals, and single-label hosts.
     */
    public static boolean isTelegramSafeUrl(@Nullable String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            return false;
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return false;
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            host = host.substring(1, host.length() - 1);
        }
        if ("localhost".equals(host) || host.endsWith(".localhost")) {
            return false;
        }
        if (host.contains(":")) {
            return isPublicIpv6Literal(host);
        }
        if (IPV4_PATTERN.matcher(host).matches()) {
            return isPublicIpv4Literal(host);
        }
        return host.contains(".") && !host.startsWith(".") && !host.endsWith(".") && !host.endsWith(".local");
    }

    private static boolean isPublicIpv6Literal(String host) {
        if ("::1".equals(host)
                || "0:0:0:0:0:0:0:1".equals(host)
                || "::".equals(host)
                || "0:0:0:0:0:0:0:0".equals(host)
                || host.startsWith("fc")
                || host.startsWith("fd")
                || host.startsWith("fe8")
                || host.startsWith("fe9")
                || host.startsWith("fea")
                || host.startsWith("feb")
                || host.startsWith("::ffff:")
                || host.startsWith("0:0:0:0:0:ffff:")) {
            return false;
        }
        return true;
    }

    private static boolean isPublicIpv4Literal(String host) {
        String[] parts = host.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        int[] octets = new int[4];
        for (int i = 0; i < 4; i++) {
            int val = Integer.parseInt(parts[i]);
            if (val < 0 || val > 255) {
                return false;
            }
            octets[i] = val;
        }
        int a = octets[0];
        int b = octets[1];
        return !(a == 0
                || a == 10
                || a == 127
                || (a == 169 && b == 254)
                || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168)
                || (a == 100 && b >= 64 && b <= 127));
    }

    public static String escapeHtml(@Nullable String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    private static String escapeAttr(@Nullable String value) {
        return escapeHtml(value).replace("\"", "&quot;");
    }

    private static String truncate(String value, int maxLen) {
        if (value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen - 1) + "…";
    }

    /** Truncates while ensuring we don't cut in the middle of an HTML tag or leave open blockquote/bold tags. */
    private static String truncateHtml(String html, int maxLen) {
        if (html.length() <= maxLen) {
            return html;
        }
        String cut = html.substring(0, maxLen - 1);
        int lastLt = cut.lastIndexOf('<');
        int lastGt = cut.lastIndexOf('>');
        if (lastLt > lastGt) {
            cut = cut.substring(0, lastLt);
        }
        int lastAmp = cut.lastIndexOf('&');
        int lastSemi = cut.lastIndexOf(';');
        if (lastAmp > lastSemi && cut.length() - lastAmp < 10) {
            cut = cut.substring(0, lastAmp);
        }
        StringBuilder sb = new StringBuilder(cut).append("…");
        if (countOccurrences(cut, "<blockquote>") > countOccurrences(cut, "</blockquote>")) {
            sb.append("</blockquote>");
        }
        if (countOccurrences(cut, "<b>") > countOccurrences(cut, "</b>")) {
            sb.append("</b>");
        }
        if (countOccurrences(cut, "<i>") > countOccurrences(cut, "</i>")) {
            sb.append("</i>");
        }
        if (countOccurrences(cut, "<a ") > countOccurrences(cut, "</a>")) {
            sb.append("</a>");
        }
        return sb.toString();
    }

    private static int countOccurrences(String text, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(sub, idx)) != -1) {
            count++;
            idx += sub.length();
        }
        return count;
    }
}
