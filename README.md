# Telegram Integration — Luna Plugin

English | [Русский](README.ru.md)

A pluggable notification delivery channel and quick-actions plugin for **Luna** (`ru.slie.luna.plugins.telegram`).

## Features

- **Pluggable notification channel (`telegram`)** — delivers:
  - Issue events (creation, deletion, updates, comments, edits, deletions, mentions, replies, reactions, worklogs).
  - Saved filter subscriptions (digests with a configurable issue limit).
  - Direct notifications sent by other Luna plugins.
- **Event coalescing & per-user preferences** — batches rapid updates within a configurable window (default `5s`) and integrates with **Profile → Notifications** and Filter Subscriptions dialogs.
- **Deep-link & QR code onboarding** — users link their Telegram account in one click via `https://t.me/<bot>?start=<token>`, a QR code, or `/start <token>` (single-use token valid for 15 minutes with automatic confirmation polling).
- **Interactive chat actions**:
  - **Reply-to-comment** — reply to any issue notification in Telegram to post a comment in Luna (preserves comment threading when replying to a comment notification; enforces `BROWSE_PROJECT` and `CREATE_COMMENTS` permissions).
  - **Quick status transitions** — inline **Status** button lists available workflow transitions (enforces `TRANSITION_ISSUES`; transitions requiring additional fields or a screen open the issue in Luna).
- **Bot commands** — `/start`, `/status`, `/mute`, `/unmute`, `/unlink`, and `/help`.
- **Administration UI (4 tabs)** — `Bot settings`, `Connection settings`, `Delivery and interactions`, and `Linked users`, with independent per-tab Save buttons, dirty indicator dots, encrypted bot token & proxy password (`SecretEncryptor`), HTTP/SOCKS proxy and custom Bot API URL support, and a live connection test.
- **Cluster-safe Long Polling** — `TelegramPollingRunner` runs exclusively on a single cluster node via `ClusterLockManager` (`telegram_bot_polling`), uses an 8-second long-polling window, and automatically clears conflicting active webhooks (`deleteWebhook` with `drop_pending_updates=false`) on HTTP `409`.

## Requirements

- **Luna** `4.0.0-SNAPSHOT` (with pluggable `NotificationChannelProvider` API).
- **`luna-maven-plugin`** `1.0.4-SNAPSHOT`.
- **JDK 21** and **Maven**.
- Node.js `v24.16.0` (installed automatically into `frontend/node` by `frontend-maven-plugin`).

## Build & Installation

Full build (frontend + backend + unit tests + descriptor validation):

```bash
mvn package
```

Fast rebuild when frontend dependencies are already installed:

```bash
npm --prefix frontend run build
mvn -o package -Dskip.npm -Dskip.installnodenpm
```

Output artifact: `target/telegram-1.0.0.jar`.

Installation options:

1. **Web UI**: **Administration → Plugins** → upload `target/telegram-1.0.0.jar`.
2. **REST**: `POST /rest/plugins/upload` (multipart form field `file`).
3. **Filesystem**: copy the JAR into `<luna-home>/plugins/installed/` and restart Luna.

## Configuration

### 1. Create a Telegram bot

Open [@BotFather](https://t.me/BotFather) in Telegram, run `/newbot`, and copy the generated Bot API token.

### 2. Administrator setup (`Administration → Telegram`)

The settings page is organized into four tabs, each with independent saving:

- **Bot settings**:
  - Enable or disable the `telegram` notification channel.
  - Enter the bot token from `@BotFather` (stored encrypted; can be cleared explicitly).
  - Run **Test connection** to verify credentials and cache `@bot_username`.
- **Connection settings**:
  - Optional custom **API base URL** (defaults to `https://api.telegram.org`).
  - Optional **Proxy** (`NONE`, `HTTP`, or `SOCKS`) with host, port (`1–65535`), username, and encrypted password.
  - Run **Test connection** using the current unsaved connection settings.
- **Delivery and interactions**:
  - **Issue event recipients**: `PERSONAL` (watchers, author, assignee, mentions — default) or `SCHEMA` (project notification scheme, same as email).
  - **Coalesce window**: `0–300` seconds (default `5`).
  - **Max issues per filter digest**: `1–25` (default `10`).
  - Toggles for **Allow comments by replying to notifications** (default on) and **Allow quick status transitions via buttons** (default on).
- **Linked users**:
  - Shows all connected Luna ↔ Telegram accounts with status (`Active`, `Muted`, `Blocked`), link timestamp, refresh button, and admin unlink action.

### 3. User setup (`Profile → Telegram`)

1. Open **Profile → Telegram**.
2. Click **Connect Telegram** to generate a deep link, QR code, and `/start <token>` command (valid for 15 minutes).
3. Open the bot in Telegram and send `/start <token>` (or scan the QR code and tap **Start**). The profile page updates automatically.
4. Use **Send test message**, temporary pause (**1 hour**, **8 hours**, **24 hours**, **Resume**), or **Disconnect** as needed.
5. Configure which event types are sent to Telegram in **Profile → Notifications** (and filter subscriptions).

## Bot Commands

| Command | Description |
| --- | --- |
| `/start [<token>]` | Links the Telegram chat to a Luna user (with token) or reports link status. |
| `/status` | Shows the linked Luna user and whether notifications are active or muted. |
| `/mute [duration]` | Pauses notifications (`30m`, `1h`, `2h`, `4h`, `8h`, `24h`, `1d`; defaults to `1h`). |
| `/unmute` | Resumes Telegram notifications immediately. |
| `/unlink` | Disconnects this Telegram account from Luna. |
| `/help` | Displays available commands and usage hints. |

## REST API

Base prefix: `/rest/plugin/ru.slie.luna.plugins.telegram`

### Admin endpoints (global admin required)

| Method & Path | Description |
| --- | --- |
| `GET /admin/settings` | Returns current plugin settings (secrets are returned as boolean flags only). |
| `PUT /admin/settings` | Validates and updates plugin settings. |
| `POST /admin/test-connection` | Calls `getMe` with supplied overrides or stored settings. |
| `GET /admin/links` | Lists all linked Luna ↔ Telegram accounts. |
| `DELETE /admin/links/{userId}` | Unlinks Telegram for the specified user. |

### Profile endpoints (authenticated user required)

| Method & Path | Description |
| --- | --- |
| `GET /profile/status` | Returns bot availability, link state, mute/blocked state, and enabled chat actions. |
| `POST /profile/link-token` | Generates a new 15-minute `/start` token and `t.me` deep link. |
| `POST /profile/test` | Sends a test message to the current user's linked Telegram chat. |
| `PUT /profile/mute` | Pauses notifications for `{ "minutes": <n> }` or resumes when omitted/`null`. |
| `DELETE /profile/link` | Unlinks the current user's Telegram account. |

## Architecture & Project Structure

```text
pom.xml                                    packaging: luna-plugin
README.md                                  English documentation
README.ru.md                               Russian documentation
src/main/resources/
  luna-plugin.yaml                         descriptor: routes, activeDocs, channel provider, components, webItems
  messages*.properties                     server-side i18n messages (EN / RU)
  META-INF/luna/migrations/V1__init.sql    ActiveDocs schema migration
  frontend/                                built frontend bundle (generated, do not edit manually)
src/main/java/ru/slie/luna/plugins/telegram/
  bot/
    TelegramApiException.java              API / transport error wrapper
    TelegramBotClient.java                 JDK HttpClient wrapper with proxy support
    TelegramModels.java                    Bot API DTO records
    TelegramPollingRunner.java             eagerly registered cluster-safe Long Polling job
    TelegramUpdateProcessor.java           /start linking, commands, replies, status callbacks
  channel/
    TelegramNotificationChannelProvider.java  NotificationChannelProvider implementation ("telegram")
  db/
    TelegramConfigEntity.java              global config & encrypted secrets (tg_config)
    TelegramUserLinkEntity.java            userId <-> chatId link & mute/block flags (tg_user_link)
    TelegramLinkTokenEntity.java           single-use /start tokens (tg_link_token)
    TelegramMessageLinkEntity.java         sent message <-> issue/comment mapping (tg_message_link)
  rest/
    TelegramAdminRest.java                 /admin/* REST controller
    TelegramProfileRest.java               /profile/* REST controller
  service/
    TelegramConfigService.java             settings validation, encryption, Bot API check
    TelegramIcons.java                     Telegram mask icon data
    TelegramMessageFormatter.java          HTML message formatting & inline keyboards
    TelegramUserLinkService.java           link tokens, links, mute/block state, message link cleanup
  web/
    TelegramAdminWebItem.java              Administration sidebar item
    TelegramProfileWebItem.java            User profile sidebar item
src/test/java/                             JUnit 5 + Mockito unit tests
frontend/src/
  views/admin/TelegramAdminView.vue        4-tab admin settings & linked users UI
  views/profile/TelegramProfileView.vue    QR onboarding, mute, test & unlink UI
  services/telegramService.ts              REST client
  assets/general.scss                      plugin styles using Luna theme variables
  locales/messages_ru.ts                   Russian frontend translations
  shims-luna.d.ts                          Luna host component/type declarations
```

### Implementation Notes

- **`TelegramPollingRunner` registration**: all `@Component` classes discovered via `scanPackages` are registered as lazy in Luna core, so `TelegramPollingRunner` is explicitly declared under `components:` in `luna-plugin.yaml` to ensure eager startup (`afterPropertiesSet()`) and clean shutdown (`destroy()`).
- **Retention**: unused link tokens expire after **15 minutes**; `tg_message_link` records used for Reply-to-comment threading are retained for **30 days** and cleaned up hourly inside the polling job.
- **Security**: bot tokens and proxy passwords are encrypted using Luna's `SecretEncryptor` and never returned in REST responses. Incoming replies and status button clicks always verify the linked Luna user's active status and issue permissions.
