package ru.slie.luna.plugins.telegram.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import ru.slie.luna.regolith.ActiveDocEntity;

import java.time.Instant;

@Entity
@Table(name = "tg_user_link", indexes = {
        @Index(name = "tg_user_link_user_uidx", columnList = "user_id", unique = true),
        @Index(name = "tg_user_link_chat_uidx", columnList = "chat_id", unique = true)
})
public class TelegramUserLinkEntity extends ActiveDocEntity {
    @Column(name = "user_id", nullable = false)
    public Long userId;

    @Column(name = "chat_id", nullable = false)
    public Long chatId;

    @Column(name = "telegram_user_id")
    public Long telegramUserId;

    @Column(name = "telegram_username", length = 128)
    public String telegramUsername;

    @Column(name = "telegram_first_name", length = 255)
    public String telegramFirstName;

    @Column(name = "telegram_last_name", length = 255)
    public String telegramLastName;

    @Column(name = "blocked", nullable = false)
    public boolean blocked = false;

    @Column(name = "muted_until")
    public Instant mutedUntil;

    @Column(name = "linked_at", nullable = false)
    public Instant linkedAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt = Instant.now();
}
