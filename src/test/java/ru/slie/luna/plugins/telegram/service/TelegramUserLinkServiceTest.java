package ru.slie.luna.plugins.telegram.service;

import org.junit.jupiter.api.Test;
import ru.slie.luna.db.query.Query;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramUser;
import ru.slie.luna.plugins.telegram.db.TelegramLinkTokenEntity;
import ru.slie.luna.plugins.telegram.db.TelegramUserLinkEntity;
import ru.slie.luna.regolith.ActiveDocManager;
import ru.slie.luna.user.User;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TelegramUserLinkServiceTest {

    @Test
    void createsAndConsumesTokenAndRejectsExpiredToken() {
        ActiveDocManager docs = mock(ActiveDocManager.class);
        @SuppressWarnings("unchecked")
        Query<TelegramLinkTokenEntity> tokenQuery = mock(Query.class, RETURNS_SELF);
        @SuppressWarnings("unchecked")
        Query<TelegramUserLinkEntity> linkQuery = mock(Query.class, RETURNS_SELF);
        when(docs.query(TelegramLinkTokenEntity.class)).thenReturn(tokenQuery);
        when(docs.query(TelegramUserLinkEntity.class)).thenReturn(linkQuery);

        Instant now = Instant.parse("2026-12-29T12:00:00Z");
        TelegramUserLinkService service = new TelegramUserLinkService(docs, Clock.fixed(now, ZoneOffset.UTC));

        User user = mock(User.class);
        when(user.getId()).thenReturn(42L);
        TelegramLinkTokenEntity created = service.createLinkToken(user);
        assertNotNull(created.token);
        assertEquals(now.plus(TelegramUserLinkService.TOKEN_TTL), created.expiresAt);
        verify(docs).save(created);

        when(tokenQuery.first()).thenReturn(created);
        when(linkQuery.first()).thenReturn(null);
        Optional<TelegramUserLinkEntity> linked = service.completeLink(
                created.token, 555L, new TelegramUser(777L, false, "Ivan", "Petrov", "ivan_p", "ru"));
        assertTrue(linked.isPresent());
        assertEquals(42L, linked.get().userId);
        assertEquals(555L, linked.get().chatId);
        assertEquals("ivan_p", linked.get().telegramUsername);
        verify(docs).delete(created);
        verify(docs).save(any(TelegramUserLinkEntity.class));

        TelegramLinkTokenEntity expired = new TelegramLinkTokenEntity();
        expired.token = "expired";
        expired.userId = 42L;
        expired.expiresAt = now.minusSeconds(1);
        when(tokenQuery.first()).thenReturn(expired);
        assertTrue(service.completeLink("expired", 555L, null).isEmpty());
        verify(docs).delete(expired);
    }
}
