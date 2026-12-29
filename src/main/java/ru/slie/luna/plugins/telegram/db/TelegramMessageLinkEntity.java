package ru.slie.luna.plugins.telegram.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import ru.slie.luna.regolith.ActiveDocEntity;

import java.time.Instant;

@Entity
@Table(name = "tg_message_link", indexes = {
        @Index(name = "tg_msg_link_chat_msg_uidx", columnList = "chat_id, message_id", unique = true),
        @Index(name = "tg_msg_link_created_idx", columnList = "created_at")
})
public class TelegramMessageLinkEntity extends ActiveDocEntity {
    @Column(name = "chat_id", nullable = false)
    public Long chatId;

    @Column(name = "message_id", nullable = false)
    public Long messageId;

    @Column(name = "issue_id", nullable = false)
    public Long issueId;

    @Column(name = "issue_key", length = 64)
    public String issueKey;

    @Column(name = "comment_id")
    public Long commentId;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt = Instant.now();
}
