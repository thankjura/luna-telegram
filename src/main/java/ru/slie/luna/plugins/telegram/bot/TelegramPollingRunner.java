package ru.slie.luna.plugins.telegram.bot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;
import ru.slie.luna.locale.I18nResolver;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramClientConfig;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramUpdate;
import ru.slie.luna.plugins.telegram.service.TelegramConfigService;
import ru.slie.luna.plugins.telegram.service.TelegramUserLinkService;
import ru.slie.luna.scheduler.Schedule;
import ru.slie.luna.scheduler.SchedulerManager;
import ru.slie.luna.scheduler.job.JobConfig;
import ru.slie.luna.scheduler.job.JobId;
import ru.slie.luna.scheduler.job.RunMode;
import ru.slie.luna.scheduler.runner.JobRunner;
import ru.slie.luna.scheduler.runner.JobRunnerKey;
import ru.slie.luna.scheduler.runner.JobRunnerResponse;
import ru.slie.luna.system.cluster.ClusterLockManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Periodically polls Telegram Bot API {@code getUpdates} on a single cluster node.
 */
@Component
public class TelegramPollingRunner implements JobRunner, InitializingBean, DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(TelegramPollingRunner.class);
    public static final JobRunnerKey JOB_RUNNER_KEY = JobRunnerKey.of("TelegramBotPolling");
    public static final JobId JOB_ID = JobId.of(JOB_RUNNER_KEY, "main");
    private static final Duration POLL_WINDOW = Duration.ofSeconds(8);
    private static final int MAX_LONG_POLL_SECONDS = 8;
    private static final Duration LOCK_DURATION = Duration.ofSeconds(45);
    private static final Duration CLEANUP_INTERVAL = Duration.ofHours(1);

    private final TelegramConfigService configService;
    private final TelegramUserLinkService linkService;
    private final TelegramBotClient botClient;
    private final TelegramUpdateProcessor updateProcessor;
    private final ClusterLockManager clusterLockManager;
    private final SchedulerManager schedulerManager;
    private final I18nResolver i18n;
    private final AtomicReference<Instant> lastCleanup = new AtomicReference<>(Instant.EPOCH);
    private volatile boolean stopping = false;

    public TelegramPollingRunner(TelegramConfigService configService,
                                 TelegramUserLinkService linkService,
                                 TelegramBotClient botClient,
                                 TelegramUpdateProcessor updateProcessor,
                                 ClusterLockManager clusterLockManager,
                                 SchedulerManager schedulerManager,
                                 I18nResolver i18n) {
        this.configService = configService;
        this.linkService = linkService;
        this.botClient = botClient;
        this.updateProcessor = updateProcessor;
        this.clusterLockManager = clusterLockManager;
        this.schedulerManager = schedulerManager;
        this.i18n = i18n;
    }

    @Override
    public String getName() {
        return i18n.getText("tg.job.polling.label");
    }

    @Override
    public String getDescription() {
        return i18n.getText("tg.job.polling.description");
    }

    @Override
    public JobRunnerResponse runJob(JobId jobId, JobConfig jobConfig) {
        if (stopping) {
            return JobRunnerResponse.success("stopping");
        }
        TelegramConfigService.ConfigSnapshot cfg = configService.getConfig();
        if (!cfg.isReady()) {
            return JobRunnerResponse.success("disabled");
        }

        int[] processed = {0};
        boolean acquired = clusterLockManager.runExclusively("telegram_bot_polling", LOCK_DURATION, () -> {
            TelegramConfigService.ConfigSnapshot lockedCfg = configService.getConfig();
            if (!lockedCfg.isReady()) {
                return;
            }
            TelegramClientConfig lockedClientCfg = configService.getClientConfig().orElse(null);
            if (lockedClientCfg == null) {
                return;
            }

            long lastUpdateId = lockedCfg.lastUpdateId();
            boolean webhookCleared = false;
            Instant deadline = Instant.now().plus(POLL_WINDOW);

            while (!stopping && Instant.now().isBefore(deadline)) {
                long offset = lastUpdateId > 0 ? lastUpdateId + 1 : 0L;
                long remainingSeconds = Duration.between(Instant.now(), deadline).toSeconds();
                int waitSeconds = (int) Math.clamp(remainingSeconds, 1, MAX_LONG_POLL_SECONDS);
                List<TelegramUpdate> updates;
                try {
                    updates = botClient.getUpdates(lockedClientCfg, offset, waitSeconds);
                } catch (TelegramApiException e) {
                    if (isWebhookConflict(e) && !webhookCleared) {
                        webhookCleared = true;
                        log.warn("Telegram getUpdates returned 409 webhook conflict; calling deleteWebhook(drop_pending_updates=false)");
                        try {
                            botClient.deleteWebhook(lockedClientCfg, false);
                            continue;
                        } catch (TelegramApiException deleteEx) {
                            log.warn("Telegram deleteWebhook failed (status={}): {}", deleteEx.getStatusCode(), deleteEx.getMessage());
                            break;
                        }
                    }
                    log.warn("Telegram getUpdates failed (status={}): {}", e.getStatusCode(), e.getMessage());
                    break;
                }

                if (updates.isEmpty()) {
                    break;
                }
                for (TelegramUpdate update : updates) {
                    updateProcessor.process(update, lockedClientCfg, lockedCfg);
                    configService.updateLastUpdateId(update.updateId());
                    lastUpdateId = Math.max(lastUpdateId, update.updateId());
                    processed[0]++;
                }
            }

            Instant now = Instant.now();
            Instant prev = lastCleanup.get();
            if (prev.plus(CLEANUP_INTERVAL).isBefore(now) && lastCleanup.compareAndSet(prev, now)) {
                try {
                    linkService.cleanupExpired(now);
                } catch (Exception e) {
                    log.warn("Telegram cleanup failed: {}", e.getMessage());
                }
            }
        });
        return JobRunnerResponse.success(acquired ? "updates: " + processed[0] : "locked");
    }

    private static boolean isWebhookConflict(TelegramApiException e) {
        String msg = e.getMessage();
        return e.getStatusCode() == 409 && msg != null && msg.toLowerCase(java.util.Locale.ROOT).contains("webhook");
    }

    @Override
    public void afterPropertiesSet() {
        stopping = false;
        schedulerManager.registerJobRunner(JOB_RUNNER_KEY, this);
        JobConfig config = JobConfig.builder(JOB_RUNNER_KEY, Schedule.forCronExpression("*/3 * * * * *"))
                .runMode(RunMode.RUN_ONCE_PER_CLUSTER)
                .build();
        schedulerManager.scheduleJob(JOB_ID, config);
        log.info("Registered Telegram bot polling job ({})", JOB_ID.getId());
    }

    @Override
    public void destroy() {
        stopping = true;
        schedulerManager.unscheduleJob(JOB_ID);
        schedulerManager.unregisterJobRunner(JOB_RUNNER_KEY);
        log.info("Unregistered Telegram bot polling job ({})", JOB_ID.getId());
    }
}
