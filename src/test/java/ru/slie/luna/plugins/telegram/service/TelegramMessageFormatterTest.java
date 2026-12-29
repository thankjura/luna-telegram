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
                null, 10L, 1L, "PRJ-1", "Fix <XSS> & bug", "https://luna.test/browse/PRJ-1",
                List.of(new NotificationFieldChange("status", "Status", "Open", "In Progress")),
                null, null, NotificationDelivery.DIGEST, null, null, null, Map.of());
        IssueNotificationItem e2 = new IssueNotificationItem(
                2L, "core.issue.commented", commented, List.of(alice), Instant.now(),
                null, 10L, 1L, "PRJ-1", "Fix <XSS> & bug", "https://luna.test/browse/PRJ-1",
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
                        new FilterSubscriptionNotification.IssueSummary(1L, "BUG-1", "One", "https://luna.test/browse/BUG-1"),
                        new FilterSubscriptionNotification.IssueSummary(2L, "BUG-2", "Two", "https://luna.test/browse/BUG-2"),
                        new FilterSubscriptionNotification.IssueSummary(3L, "BUG-3", "Three", "https://luna.test/browse/BUG-3")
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
}
