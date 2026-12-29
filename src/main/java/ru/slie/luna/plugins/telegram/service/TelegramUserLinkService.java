package ru.slie.luna.plugins.telegram.service;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.slie.luna.db.filter.Filters;
import ru.slie.luna.db.query.FindOptions;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramUser;
import ru.slie.luna.plugins.telegram.db.TelegramLinkTokenEntity;
import ru.slie.luna.plugins.telegram.db.TelegramMessageLinkEntity;
import ru.slie.luna.plugins.telegram.db.TelegramUserLinkEntity;
import ru.slie.luna.regolith.ActiveDocManager;
import ru.slie.luna.user.User;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Component
@Transactional(readOnly = true)
public class TelegramUserLinkService {
    public static final Duration TOKEN_TTL = Duration.ofMinutes(15);
    public static final Duration MESSAGE_LINK_RETENTION = Duration.ofDays(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ActiveDocManager docs;
    private final Clock clock;

    @Autowired
    public TelegramUserLinkService(ActiveDocManager docs) {
        this(docs, Clock.systemUTC());
    }

    public TelegramUserLinkService(ActiveDocManager docs, Clock clock) {
        this.docs = docs;
        this.clock = clock;
    }

    public Optional<TelegramUserLinkEntity> getByUserId(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(docs.query(TelegramUserLinkEntity.class)
                .filter(Filters.eq("userId", userId))
                .first());
    }

    public Optional<TelegramUserLinkEntity> getByChatId(long chatId) {
        return Optional.ofNullable(docs.query(TelegramUserLinkEntity.class)
                .filter(Filters.eq("chatId", chatId))
                .first());
    }

    public Map<Long, TelegramUserLinkEntity> getLinksForUsers(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<TelegramUserLinkEntity> list = docs.query(TelegramUserLinkEntity.class)
                .filter(Filters.in("userId", ids))
                .list();
        if (list == null || list.isEmpty()) {
            return Map.of();
        }
        Map<Long, TelegramUserLinkEntity> map = new HashMap<>(list.size());
        for (TelegramUserLinkEntity entity : list) {
            map.put(entity.userId, entity);
        }
        return map;
    }

    public List<TelegramUserLinkEntity> listAll() {
        List<TelegramUserLinkEntity> list = docs.query(TelegramUserLinkEntity.class)
                .list(new FindOptions().sort("linkedAt", false));
        return list != null ? list : List.of();
    }

    @Transactional
    public TelegramLinkTokenEntity createLinkToken(User user) {
        // Drop previous unused tokens for this user
        docs.query(TelegramLinkTokenEntity.class)
                .filter(Filters.eq("userId", user.getId()))
                .delete();

        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();

        TelegramLinkTokenEntity entity = new TelegramLinkTokenEntity();
        entity.token = token;
        entity.userId = user.getId();
        entity.createdAt = now;
        entity.expiresAt = now.plus(TOKEN_TTL);
        docs.save(entity);
        return entity;
    }

    @Transactional
    public Optional<TelegramUserLinkEntity> completeLink(String token, long chatId, @Nullable TelegramUser tgUser) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        TelegramLinkTokenEntity tokenEntity = docs.query(TelegramLinkTokenEntity.class)
                .filter(Filters.eq("token", token.trim()))
                .first();
        if (tokenEntity == null) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        if (tokenEntity.expiresAt.isBefore(now)) {
            docs.delete(tokenEntity);
            return Optional.empty();
        }
        Long userId = tokenEntity.userId;
        docs.delete(tokenEntity);

        // Remove any conflicting link on either userId or chatId before saving.
        TelegramUserLinkEntity byChat = getByChatId(chatId).orElse(null);
        if (byChat != null && !Objects.equals(byChat.userId, userId)) {
            docs.delete(byChat);
        }
        TelegramUserLinkEntity link = getByUserId(userId).orElse(null);
        if (link == null) {
            link = new TelegramUserLinkEntity();
            link.userId = userId;
            link.linkedAt = now;
        }
        link.chatId = chatId;
        link.telegramUserId = tgUser != null ? tgUser.id() : null;
        link.telegramUsername = tgUser != null ? tgUser.username() : null;
        link.telegramFirstName = tgUser != null ? tgUser.firstName() : null;
        link.telegramLastName = tgUser != null ? tgUser.lastName() : null;
        link.blocked = false;
        link.mutedUntil = null;
        link.updatedAt = now;
        docs.save(link);
        return Optional.of(link);
    }

    @Transactional
    public boolean unlinkUser(Long userId) {
        if (userId == null) {
            return false;
        }
        TelegramUserLinkEntity link = getByUserId(userId).orElse(null);
        if (link == null) {
            return false;
        }
        docs.delete(link);
        return true;
    }

    @Transactional
    public boolean unlinkByChatId(long chatId) {
        TelegramUserLinkEntity link = getByChatId(chatId).orElse(null);
        if (link == null) {
            return false;
        }
        docs.delete(link);
        return true;
    }

    @Transactional
    public void markBlocked(Long userId) {
        TelegramUserLinkEntity link = getByUserId(userId).orElse(null);
        if (link == null || link.blocked) {
            return;
        }
        link.blocked = true;
        link.updatedAt = clock.instant();
        docs.save(link);
    }

    @Transactional
    public Optional<TelegramUserLinkEntity> setMutedUntil(Long userId, @Nullable Instant mutedUntil) {
        TelegramUserLinkEntity link = getByUserId(userId).orElse(null);
        if (link == null) {
            return Optional.empty();
        }
        link.mutedUntil = mutedUntil;
        link.updatedAt = clock.instant();
        docs.save(link);
        return Optional.of(link);
    }

    @Transactional
    public void recordMessageLink(long chatId, long messageId, long issueId, @Nullable String issueKey, @Nullable Long commentId) {
        TelegramMessageLinkEntity entity = new TelegramMessageLinkEntity();
        entity.chatId = chatId;
        entity.messageId = messageId;
        entity.issueId = issueId;
        entity.issueKey = issueKey;
        entity.commentId = commentId;
        entity.createdAt = clock.instant();
        docs.save(entity);
    }

    public Optional<TelegramMessageLinkEntity> findMessageLink(long chatId, long messageId) {
        return Optional.ofNullable(docs.query(TelegramMessageLinkEntity.class)
                .filter(Filters.eq("chatId", chatId), Filters.eq("messageId", messageId))
                .first());
    }

    public boolean isMuted(TelegramUserLinkEntity link) {
        return link.mutedUntil != null && link.mutedUntil.isAfter(clock.instant());
    }

    @Transactional
    public void cleanupExpired(Instant now) {
        docs.query(TelegramLinkTokenEntity.class)
                .filter(Filters.lt("expiresAt", now))
                .delete();
        docs.query(TelegramMessageLinkEntity.class)
                .filter(Filters.lt("createdAt", now.minus(MESSAGE_LINK_RETENTION)))
                .delete();
    }
}
