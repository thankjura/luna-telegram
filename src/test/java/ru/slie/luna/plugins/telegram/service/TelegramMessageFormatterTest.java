package ru.slie.luna.plugins.telegram.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.slie.luna.event.type.IssueEventType;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.notification.NotificationDelivery;
import ru.slie.luna.notification.channel.DirectNotification;
import ru.slie.luna.notification.channel.FilterSubscriptionNotification;
import ru.slie.luna.notification.channel.IssueNotificationItem;
import ru.slie.luna.notification.channel.NotificationComment;
import ru.slie.luna.notification.channel.NotificationFieldChange;
import ru.slie.luna.user.User;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class TelegramMessageFormatterTest {
    private TelegramMessageFormatter formatter;

    @BeforeEach
    void setUp() {
        I18nResolver i18n = mock(I18nResolver.class);
        when(i18n.getText(any(Locale.class), anyString())).thenAnswer(inv -> inv.getArgument(1));
        when(i18n.getText(any(Locale.class), anyString(), any())).thenAnswer(inv -> inv.getArgument(1) + ":" + inv.getArgument(2));
        formatter = new TelegramMessageFormatter(i18n);
    }

    @Test
    void formatsAndEscapesMultipleEventsForSameIssueWithStatusButton() {
        User alice = mock(User.class);
        when(alice.getDisplayName()).thenReturn("Alice <Admin>");
        IssueEventType updated = mock(IssueEventType.class);
        when(updated.getBaseEventTypeId()).thenReturn(IssueEventType.UPDATED_ID);
        IssueEventType commented = mock(IssueEventType.class);
        when(commented.getBaseEventTypeId()).thenReturn(IssueEventType.COMMENTED_ID);

        IssueNotificationItem e1 = new IssueNotificationItem(
                1L, "core.issue.updated", updated, List.of(alice), Instant.now(),
                null, 10L, 1L, "PRJ-1", "Fix <XSS> & bug", "https://luna.test/view/PRJ-1",
                List.of(new NotificationFieldChange("status", "Status", "Open", "In Progress")),
                null, null, NotificationDelivery.DIGEST, null, null, null, Map.of());
        IssueNotificationItem e2 = new IssueNotificationItem(
                2L, "core.issue.commented", commented, List.of(alice), Instant.now(),
                null, 10L, 1L, "PRJ-1", "Fix <XSS> & bug", "https://luna.test/view/PRJ-1",
                List.of(), new NotificationComment(55L, alice, "Check <b>this</b>", Instant.now()), null,
                NotificationDelivery.DIGEST, null, null, null, Map.of());

        var result = formatter.formatIssueEvents(List.of(e1, e2), Locale.ENGLISH, true);
        assertEquals(1, result.size());
        var msg = result.getFirst();
        assertEquals(10L, msg.issueId());
        assertEquals(55L, msg.commentId());
        assertTrue(msg.html().contains("Fix &lt;XSS&gt; &amp; bug"));
        assertTrue(msg.html().contains("Alice &lt;Admin&gt;"));
        assertTrue(msg.html().contains("&lt;b&gt;this&lt;/b&gt;"));
        assertNotNull(msg.replyMarkup());
        assertEquals(2, msg.replyMarkup().inlineKeyboard().getFirst().size());
        assertEquals("st:list:10", msg.replyMarkup().inlineKeyboard().getFirst().get(1).callbackData());
    }

    @Test
    void omitsStatusButtonWhenDisabledOrDeleted() {
        IssueEventType deleted = mock(IssueEventType.class);
        when(deleted.getBaseEventTypeId()).thenReturn(IssueEventType.DELETED_ID);
        IssueNotificationItem item = new IssueNotificationItem(
                1L, "core.issue.updated", deleted, List.of(), Instant.now(),
                null, 10L, 1L, "PRJ-1", "Gone", null,
                List.of(), null, null, NotificationDelivery.DIGEST, null, null, null, Map.of());

        var result = formatter.formatIssueEvents(List.of(item), Locale.ENGLISH, true);
        assertNull(result.getFirst().replyMarkup());
        assertNull(result.getFirst().issueId());
    }

    @Test
    void formatsFilterSubscriptionRespectingMaxIssues() {
        FilterSubscriptionNotification sub = new FilterSubscriptionNotification(
                1L, "Open Bugs", 9L, "Bugs", "https://luna.test/issues?filter=9", 5,
                List.of(
                        new FilterSubscriptionNotification.IssueSummary(1L, "BUG-1", "One", "https://luna.test/view/BUG-1"),
                        new FilterSubscriptionNotification.IssueSummary(2L, "BUG-2", "Two", "https://luna.test/view/BUG-2"),
                        new FilterSubscriptionNotification.IssueSummary(3L, "BUG-3", "Three", "https://luna.test/view/BUG-3")
                ));

        var msg = formatter.formatFilterSubscription(sub, Locale.ENGLISH, 2);
        assertTrue(msg.html().contains("BUG-1"));
        assertTrue(msg.html().contains("BUG-2"));
        assertFalse(msg.html().contains("BUG-3"));
        assertTrue(msg.html().contains("tg.msg.more_issues:3"));
        assertNotNull(msg.replyMarkup());
    }

    @Test
    void formatsDirectNotificationAndTruncatesVeryLongText() {
        String longText = "A".repeat(5000);
        var msg = formatter.formatDirect(new DirectNotification("p.t", "Title", longText, "https://luna.test/x", null, null, null, Map.of()), Locale.ENGLISH);
        assertTrue(msg.html().length() <= TelegramMessageFormatter.MAX_MESSAGE_LENGTH + 20);
        assertTrue(msg.html().startsWith("<b>Title</b>"));
        assertNotNull(msg.replyMarkup());
    }

    @Test
    void validatesTelegramSafeUrls() {
        assertTrue(TelegramMessageFormatter.isTelegramSafeUrl("https://luna.test/view/PRJ-1"));
        assertTrue(TelegramMessageFormatter.isTelegramSafeUrl("http://tracker.example.com:8080/view/AA-1"));
        assertTrue(TelegramMessageFormatter.isTelegramSafeUrl("https://1.2.3.4/view/AA-1"));

        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl(null));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("   "));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://localhost:8081/view/AA-7"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://sub.localhost/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://127.0.0.1:8081/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://0.0.0.0:8081/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://[::1]:8081/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://10.0.0.5/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://172.16.0.5/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://192.168.1.5/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://169.254.1.1/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://intranet:8080/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("http://luna.local/x"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("javascript:alert(1)"));
        assertFalse(TelegramMessageFormatter.isTelegramSafeUrl("ftp://example.com"));
    }

    @Test
    void omitsUnsafeLocalhostLinksAndButtonsAcrossAllFormatters() {
        IssueEventType updated = mock(IssueEventType.class);
        when(updated.getBaseEventTypeId()).thenReturn(IssueEventType.UPDATED_ID);
        IssueNotificationItem item = new IssueNotificationItem(
                1L, "core.issue.updated", updated, List.of(), Instant.now(),
                null, 10L, 1L, "AA-7", "Local issue", "http://localhost:8081/view/AA-7",
                List.of(), null, null, NotificationDelivery.DIGEST, null, null, null, Map.of());

        var withStatus = formatter.formatIssueEvents(List.of(item), Locale.ENGLISH, true).getFirst();
        assertFalse(withStatus.html().contains("<a href="));
        assertTrue(withStatus.html().contains("<b>AA-7</b>"));
        assertNotNull(withStatus.replyMarkup());
        assertEquals(1, withStatus.replyMarkup().inlineKeyboard().getFirst().size());
        assertEquals("st:list:10", withStatus.replyMarkup().inlineKeyboard().getFirst().getFirst().callbackData());

        var withoutStatus = formatter.formatIssueEvents(List.of(item), Locale.ENGLISH, false).getFirst();
        assertNull(withoutStatus.replyMarkup());

        FilterSubscriptionNotification sub = new FilterSubscriptionNotification(
                1L, "Local Bugs", 9L, "Bugs", "http://localhost:8081/issues?filter=9", 1,
                List.of(new FilterSubscriptionNotification.IssueSummary(1L, "BUG-1", "One", "http://192.168.1.10/view/BUG-1")));
        var subMsg = formatter.formatFilterSubscription(sub, Locale.ENGLISH, 5);
        assertFalse(subMsg.html().contains("<a href="));
        assertTrue(subMsg.html().contains("<b>BUG-1</b>"));
        assertNull(subMsg.replyMarkup());

        var directMsg = formatter.formatDirect(
                new DirectNotification("p.t", "Title", "Body", "http://localhost:8081/view/AA-7", null, null, null, Map.of()),
                Locale.ENGLISH);
        assertNull(directMsg.replyMarkup());
    }
}
