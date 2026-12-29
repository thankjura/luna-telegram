package ru.slie.luna.plugins.telegram.bot;

import org.junit.jupiter.api.Test;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.InlineKeyboardButton;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramClientConfig;
import ru.slie.luna.plugins.telegram.bot.TelegramModels.TelegramUpdate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TelegramBotClientTest {
    private static final JsonMapper JSON = TelegramBotClient.jsonMapper();
    private static final TelegramClientConfig CFG = new TelegramClientConfig(
            "123:abc", "https://api.telegram.org", "NONE", null, null, null, null);

    private static final class StubTelegramBotClient extends TelegramBotClient {
        private final JsonNode stubResult;
        private String lastMethod;
        private Map<String, Object> lastPayload;

        private StubTelegramBotClient(JsonNode stubResult) {
            this.stubResult = stubResult;
        }

        @Override
        protected JsonNode post(TelegramClientConfig cfg, String method, Map<String, Object> payload, Duration timeout) {
            this.lastMethod = method;
            this.lastPayload = payload;
            return stubResult;
        }
    }

    @Test
    void getUpdatesDeserializesStartCommandPayloadWithExtraFields() throws Exception {
        String rawJson = """
                [
                  {
                    "update_id": 42,
                    "message": {
                      "message_id": 9,
                      "from": {
                        "id": 1001,
                        "is_bot": false,
                        "first_name": "Ivan",
                        "username": "ivan_dev",
                        "language_code": "ru",
                        "is_premium": true
                      },
                      "chat": {
                        "id": 1001,
                        "first_name": "Ivan",
                        "username": "ivan_dev",
                        "type": "private"
                      },
                      "date": 1700000000,
                      "text": "/start EYndMmUHatkJlNpVyN3cVnjXok3BKd51",
                      "entities": [
                        { "offset": 0, "length": 6, "type": "bot_command" }
                      ]
                    }
                  }
                ]
                """;
        StubTelegramBotClient client = new StubTelegramBotClient(JSON.readTree(rawJson));

        List<TelegramUpdate> updates = client.getUpdates(CFG, 40L, 5);

        assertEquals("getUpdates", client.lastMethod);
        assertEquals(40L, client.lastPayload.get("offset"));
        assertEquals(5, client.lastPayload.get("timeout"));
        assertEquals(1, updates.size());
        TelegramUpdate update = updates.getFirst();
        assertEquals(42L, update.updateId());
        assertNotNull(update.message());
        assertEquals("/start EYndMmUHatkJlNpVyN3cVnjXok3BKd51", update.message().text());
        assertEquals(1001L, update.message().chat().id());
        assertEquals("private", update.message().chat().type());
        assertNotNull(update.message().from());
        assertEquals("ivan_dev", update.message().from().username());
    }

    @Test
    void deleteWebhookSendsDropPendingUpdatesFlag() throws Exception {
        StubTelegramBotClient client = new StubTelegramBotClient(JSON.readTree("true"));

        client.deleteWebhook(CFG, false);

        assertEquals("deleteWebhook", client.lastMethod);
        assertEquals(Boolean.FALSE, client.lastPayload.get("drop_pending_updates"));
    }

    @Test
    void inlineKeyboardButtonOmitsNullMutuallyExclusiveFields() {
        InlineKeyboardButton urlBtn = InlineKeyboardButton.urlButton("Open", "https://luna.test/browse/TEST-1");
        JsonNode urlNode = JSON.valueToTree(urlBtn);
        assertTrue(urlNode.has("url"));
        assertFalse(urlNode.has("callback_data"));

        InlineKeyboardButton cbBtn = InlineKeyboardButton.callbackButton("Status", "st:list:10");
        JsonNode cbNode = JSON.valueToTree(cbBtn);
        assertTrue(cbNode.has("callback_data"));
        assertFalse(cbNode.has("url"));
    }
}
