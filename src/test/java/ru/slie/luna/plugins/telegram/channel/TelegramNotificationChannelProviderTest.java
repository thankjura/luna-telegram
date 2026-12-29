package ru.slie.luna.plugins.telegram.channel;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.slie.luna.event.type.IssueEventType;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.notification.NotificationDelivery;
import ru.slie.luna.notification.channel.IssueNotificationItem;
import ru.slie.luna.notification.channel.NotificationDeliveryContext;
import ru.slie.luna.notification.channel.NotificationDeliveryException;
import ru.slie.luna.notification.channel.NotificationRecipientScope;
import ru.slie.luna.plugins.telegram.bot.TelegramApiException;
import ru.slie.luna.plugins.telegram.bot.TelegramBotClient;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.SendMessageResult;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramClientConfig;
import ru.slie.luna.plugins.telegram.db.TelegramUserLinkEntity;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService;
import ru.slie.luna.plugins.telegram.service.TelegramMessageFormatter;
import ru.slie.luna.plugins.telegram.service.TelegramUserLinkService;
import ru.slie.luna.user.User;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelegramNotificationChannelProviderTest {
    private TelegramConfigService configService;
    private TelegramUserLinkService linkService;
    private TelegramBotClient botClient;
    private TelegramNotificationChannelProvider provider;
    private User user1;
    private User user2;
    private User user3;

    @BeforeEach
    void setUp() {
        configService = mock(TelegramConfigService.class);
        linkService = mock(TelegramUserLinkService.class);
        botClient = mock(TelegramBotClient.class);
        I18nResolver i18n = mock(I18nResolver.class);
        when(i18n.getText(any(Locale.class), anyString())).thenAnswer(inv -> inv.getArgument(1));
        when(i18n.getText(any(Locale.class), anyString(), any())).thenAnswer(inv -> inv.getArgument(1));

        when(configService.getConfig()).thenReturn(new TelegramConfigService.ConfigSnapshot(
                true, true, "luna_bot", "Luna", null, "NONE", null, null, null, false,
                NotificationRecipientScope.PERSONAL, 5, 10, true, true, 0L));
        when(configService.getClientConfig()).thenReturn(Optional.of(
                new TelegramClientConfig("tok", null, "NONE", null, null, null, null)));

        provider = new TelegramNotificationChannelProvider(
                configService, linkService, new TelegramMessageFormatter(i18n), botClient, i18n);

        user1 = mock(User.class); when(user1.getId()).thenReturn(1L);
        user2 = mock(User.class); when(user2.getId()).thenReturn(2L);
        user3 = mock(User.class); when(user3.getId()).thenReturn(3L);
    }

    @Test
    void reportsReadyBlockedAndUnlinkedStatusesInBatch() {
        TelegramUserLinkEntity ready = new TelegramUserLinkEntity();
        ready.userId = 1L; ready.blocked = false;
        TelegramUserLinkEntity blocked = new TelegramUserLinkEntity();
        blocked.userId = 2L; blocked.blocked = true;
        when(linkService.getLinksForUsers(anyCollection())).thenReturn(Map.of(1L, ready, 2L, blocked));

        var statuses = provider.getUserStatuses(List.of(user1, user2, user3), Locale.ENGLISH);
        assertTrue(statuses.get(1L).configured());
        assertFalse(statuses.get(2L).configured());
        assertFalse(statuses.get(3L).configured());
        assertEquals("profileTelegramSettings", statuses.get(3L).setupRouteName());
    }

    @Test
    void recordsMessageLinkOnSuccessAndSkipsMutedUser() throws Exception {
        TelegramUserLinkEntity link = new TelegramUserLinkEntity();
        link.userId = 1L; link.chatId = 999L; link.blocked = false;
        when(linkService.getByUserId(1L)).thenReturn(Optional.of(link));
        when(linkService.isMuted(link)).thenReturn(false);
        when(botClient.sendMessage(any(), eq(999L), anyString(), any(), isNull()))
                .thenReturn(new SendMessageResult(1234L, null));

        IssueEventType type = mock(IssueEventType.class);
        when(type.getBaseEventTypeId()).thenReturn(IssueEventType.COMMENTED_ID);
        IssueNotificationItem item = new IssueNotificationItem(
                1L, "core.issue.commented", type, List.of(), Instant.now(),
                null, 50L, 1L, "PRJ-50", "Summary", "https://luna.test/browse/PRJ-50",
                List.of(), null, null, NotificationDelivery.DIGEST, null, null, null, Map.of());

        provider.deliverIssueEvents(user1, List.of(item), new NotificationDeliveryContext("https://luna.test", Locale.ENGLISH, 1));
        verify(linkService).recordMessageLink(999L, 1234L, 50L, "PRJ-50", null);

        clearInvocations(botClient);
        when(linkService.isMuted(link)).thenReturn(true);
        provider.deliverIssueEvents(user1, List.of(item), new NotificationDeliveryContext("https://luna.test", Locale.ENGLISH, 1));
        verifyNoInteractions(botClient);
    }

    @Test
    void marksBlockedOn403AndPropagatesRetryAfterOn429() throws Exception {
        TelegramUserLinkEntity link = new TelegramUserLinkEntity();
        link.userId = 1L; link.chatId = 999L;
        when(linkService.getByUserId(1L)).thenReturn(Optional.of(link));
        when(linkService.isMuted(link)).thenReturn(false);

        IssueEventType type = mock(IssueEventType.class);
        when(type.getBaseEventTypeId()).thenReturn(IssueEventType.UPDATED_ID);
        IssueNotificationItem item = new IssueNotificationItem(
                1L, "core.issue.updated", type, List.of(), Instant.now(),
                null, 50L, 1L, "PRJ-50", "Summary", null,
                List.of(), null, null, NotificationDelivery.DIGEST, null, null, null, Map.of());

        when(botClient.sendMessage(any(), eq(999L), anyString(), any(), isNull()))
                .thenThrow(new TelegramApiException(403, "Forbidden: bot was blocked by the user", null));
        NotificationDeliveryException ex403 = assertThrows(NotificationDeliveryException.class, () ->
                provider.deliverIssueEvents(user1, List.of(item), new NotificationDeliveryContext("https://luna.test", Locale.ENGLISH, 1)));
        assertFalse(ex403.isRetryable());
        verify(linkService).markBlocked(1L);

        when(botClient.sendMessage(any(), eq(999L), anyString(), any(), isNull()))
                .thenThrow(new TelegramApiException(429, "Too Many Requests", 30));
        NotificationDeliveryException ex429 = assertThrows(NotificationDeliveryException.class, () ->
                provider.deliverIssueEvents(user1, List.of(item), new NotificationDeliveryContext("https://luna.test", Locale.ENGLISH, 1)));
        assertTrue(ex429.isRetryable());
        assertEquals(Duration.ofSeconds(30), ex429.getRetryAfter());
    }
}
