package ru.slie.luna.plugins.telegram.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import ru.slie.luna.regolith.ActiveDocEntity;

import java.time.Instant;

@Entity
@Table(name = "tg_link_token", indexes = {
        @Index(name = "tg_link_token_uidx", columnList = "token", unique = true),
        @Index(name = "tg_link_token_user_idx", columnList = "user_id"),
        @Index(name = "tg_link_token_expires_idx", columnList = "expires_at")
})
public class TelegramLinkTokenEntity extends ActiveDocEntity {
    @Column(name = "token", nullable = false, length = 64)
    public String token;

    @Column(name = "user_id", nullable = false)
    public Long userId;

    @Column(name = "expires_at", nullable = false)
    public Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt = Instant.now();
}
