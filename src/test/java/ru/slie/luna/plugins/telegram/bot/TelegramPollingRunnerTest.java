package ru.slie.luna.plugins.telegram.bot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.notification.channel.NotificationRecipientScope;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramChat;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramClientConfig;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramMessage;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramUpdate;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService.ConfigSnapshot;
import ru.slie.luna.plugins.telegram.service.TelegramUserLinkService;
import ru.slie.luna.scheduler.SchedulerManager;
import ru.slie.luna.scheduler.job.JobConfig;
import ru.slie.luna.scheduler.job.JobId;
import ru.slie.luna.scheduler.runner.JobRunnerResponse;
import ru.slie.luna.system.cluster.ClusterLockManager;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TelegramPollingRunnerTest {
    private TelegramConfigService configService;
    private TelegramUserLinkService linkService;
    private TelegramBotClient botClient;
    private TelegramUpdateProcessor updateProcessor;
    private ClusterLockManager clusterLockManager;
    private SchedulerManager schedulerManager;
    private TelegramPollingRunner runner;
    private TelegramClientConfig clientCfg;

    @BeforeEach
    void setUp() {
        configService = mock(TelegramConfigService.class);
        linkService = mock(TelegramUserLinkService.class);
        botClient = mock(TelegramBotClient.class);
        updateProcessor = mock(TelegramUpdateProcessor.class);
        clusterLockManager = mock(ClusterLockManager.class);
        schedulerManager = mock(SchedulerManager.class);
        I18nResolver i18n = mock(I18nResolver.class);

        when(i18n.getText(any())).thenAnswer(inv -> inv.getArgument(0));
        when(clusterLockManager.runExclusively(eq("telegram_bot_polling"), any(Duration.class), any(Runnable.class)))
                .thenAnswer(inv -> {
                    Runnable action = inv.getArgument(2);
                    action.run();
                    return true;
                });

        clientCfg = new TelegramClientConfig("123:abc", "https://api.telegram.org", "NONE", null, null, null, null);
        when(configService.getClientConfig()).thenReturn(Optional.of(clientCfg));

        runner = new TelegramPollingRunner(
                configService,
                linkService,
                botClient,
                updateProcessor,
                clusterLockManager,
                schedulerManager,
                i18n
        );
    }

    private static ConfigSnapshot config(boolean enabled, boolean hasToken, long lastUpdateId) {
        return new ConfigSnapshot(
                enabled,
                hasToken,
                "test_bot",
                "Test Bot",
                null,
                "NONE",
                null,
                null,
                null,
                false,
                NotificationRecipientScope.PERSONAL,
                5,
                10,
                true,
                true,
                lastUpdateId
        );
    }

    private static TelegramUpdate startUpdate(long updateId, long chatId, String token) {
        TelegramChat chat = new TelegramChat(chatId, "private", "alice", "Alice", null);
        TelegramMessage message = new TelegramMessage(1L, null, chat, "/start " + token, null);
        return new TelegramUpdate(updateId, message, null);
    }

    @Test
    void afterPropertiesSetAndDestroyManageSchedulerRegistration() {
        runner.afterPropertiesSet();
        verify(schedulerManager).registerJobRunner(TelegramPollingRunner.JOB_RUNNER_KEY, runner);
        verify(schedulerManager).scheduleJob(eq(TelegramPollingRunner.JOB_ID), any(JobConfig.class));

        runner.destroy();
        verify(schedulerManager).unscheduleJob(TelegramPollingRunner.JOB_ID);
        verify(schedulerManager).unregisterJobRunner(TelegramPollingRunner.JOB_RUNNER_KEY);
    }

    @Test
    void runJobReturnsImmediatelyWhenDisabled() {
        when(configService.getConfig()).thenReturn(config(false, true, 0L));

        JobRunnerResponse response = runner.runJob(mock(JobId.class), mock(JobConfig.class));

        assertEquals("disabled", response.getMessage());
        verify(clusterLockManager, never()).runExclusively(any(), any(), any());
        verifyNoInteractions(botClient);
    }

    @Test
    void runJobReadsFreshConfigInsideLockProcessesUpdatesAndPersistsOffset() throws Exception {
        ConfigSnapshot staleCfg = config(true, true, 100L);
        ConfigSnapshot freshCfg = config(true, true, 105L);
        when(configService.getConfig()).thenReturn(staleCfg, freshCfg);

        TelegramUpdate u106 = startUpdate(106L, 500L, "tok1");
        TelegramUpdate u107 = startUpdate(107L, 501L, "tok2");
        when(botClient.getUpdates(eq(clientCfg), eq(106L), anyInt())).thenReturn(List.of(u106, u107));
        when(botClient.getUpdates(eq(clientCfg), eq(108L), anyInt())).thenReturn(List.of());

        JobRunnerResponse response = runner.runJob(mock(JobId.class), mock(JobConfig.class));

        assertEquals("updates: 2", response.getMessage());
        verify(updateProcessor).process(u106, clientCfg, freshCfg);
        verify(updateProcessor).process(u107, clientCfg, freshCfg);
        verify(configService).updateLastUpdateId(106L);
        verify(configService).updateLastUpdateId(107L);
        verify(botClient).getUpdates(eq(clientCfg), eq(108L), anyInt());
    }

    @Test
    void runJobClearsWebhookOn409ConflictAndRetriesGetUpdates() throws Exception {
        ConfigSnapshot cfg = config(true, true, 0L);
        when(configService.getConfig()).thenReturn(cfg);

        TelegramUpdate u1 = startUpdate(1L, 777L, "deepToken");
        when(botClient.getUpdates(eq(clientCfg), eq(0L), anyInt()))
                .thenThrow(new TelegramApiException(409, "Conflict: can't use getUpdates method while webhook is active", null))
                .thenReturn(List.of(u1));
        when(botClient.getUpdates(eq(clientCfg), eq(2L), anyInt())).thenReturn(List.of());
        doAnswer(inv -> null).when(botClient).deleteWebhook(clientCfg, false);

        JobRunnerResponse response = runner.runJob(mock(JobId.class), mock(JobConfig.class));

        assertEquals("updates: 1", response.getMessage());
        verify(botClient).deleteWebhook(clientCfg, false);
        verify(updateProcessor).process(u1, clientCfg, cfg);
        verify(configService).updateLastUpdateId(1L);
    }

    @Test
    void runJobStopsCleanlyOnNonWebhookApiError() throws Exception {
        when(configService.getConfig()).thenReturn(config(true, true, 10L));
        when(botClient.getUpdates(eq(clientCfg), eq(11L), anyInt()))
                .thenThrow(new TelegramApiException(502, "Bad Gateway", null));

        JobRunnerResponse response = runner.runJob(mock(JobId.class), mock(JobConfig.class));

        assertEquals("updates: 0", response.getMessage());
        verify(botClient, never()).deleteWebhook(any(), eq(false));
        verify(botClient, never()).deleteWebhook(any(), eq(true));
        verify(updateProcessor, never()).process(any(), any(), any());
        verify(configService, never()).updateLastUpdateId(anyLong());
    }
}
