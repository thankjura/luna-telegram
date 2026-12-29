package ru.slie.luna.plugins.telegram.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import ru.slie.luna.regolith.ActiveDocEntity;

import java.time.Instant;

@Entity
@Table(name = "tg_config", indexes = {
        @Index(name = "tg_config_key_uidx", columnList = "config_key", unique = true)
})
public class TelegramConfigEntity extends ActiveDocEntity {
    public static final String GLOBAL_KEY = "global";

    @Column(name = "config_key", nullable = false, length = 64)
    public String configKey = GLOBAL_KEY;

    @Column(name = "enabled", nullable = false)
    public boolean enabled = false;

    @Column(name = "encrypted_bot_token", columnDefinition = "text")
    public String encryptedBotToken;

    @Column(name = "bot_username", length = 128)
    public String botUsername;

    @Column(name = "bot_display_name", length = 255)
    public String botDisplayName;

    @Column(name = "api_base_url", length = 255)
    public String apiBaseUrl;

    @Column(name = "proxy_type", nullable = false, length = 16)
    public String proxyType = "NONE";

    @Column(name = "proxy_host", length = 255)
    public String proxyHost;

    @Column(name = "proxy_port")
    public Integer proxyPort;

    @Column(name = "proxy_username", length = 255)
    public String proxyUsername;

    @Column(name = "encrypted_proxy_password", columnDefinition = "text")
    public String encryptedProxyPassword;

    @Column(name = "recipient_scope", nullable = false, length = 16)
    public String recipientScope = "PERSONAL";

    @Column(name = "coalesce_seconds", nullable = false)
    public int coalesceSeconds = 5;

    @Column(name = "max_filter_issues", nullable = false)
    public int maxFilterIssues = 10;

    @Column(name = "enable_reply_comments", nullable = false)
    public boolean enableReplyComments = true;

    @Column(name = "enable_status_actions", nullable = false)
    public boolean enableStatusActions = true;

    @Column(name = "last_update_id", nullable = false)
    public long lastUpdateId = 0L;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt = Instant.now();

    @Column(name = "updated_by_id")
    public Long updatedById;
}
