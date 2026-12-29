<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, useTemplateRef } from 'vue';
import { useRoute } from 'vue-router';
import QRCode from 'qrcode';
import type { ComponentExposed } from 'vue-component-type-helpers';
import { $notify, BaseDialog, ButtonBusy } from 'luna';
import { $i18n } from '@/utils/i18n.ts';
import {
  type LinkTokenDto,
  type ProfileTelegramStatusDto,
  telegramService,
} from '@/services/telegramService.ts';
import '@/assets/general.scss';

const route = useRoute();
const loading = ref(false);
const loadError = ref(false);
const status = ref<ProfileTelegramStatusDto | null>(null);

const generating = ref(false);
const linkToken = ref<LinkTokenDto | null>(null);
const qrSvg = ref('');
const testing = ref(false);
const muting = ref(false);
const unlinking = ref(false);
const unlinkDialog = useTemplateRef<ComponentExposed<typeof BaseDialog>>('unlinkDialog');

let pollTimer: ReturnType<typeof setInterval> | null = null;

const loginParam = computed(() => String(route.params.login || 'self'));

const isMuted = computed(() =>
  Boolean(status.value?.mutedUntil && new Date(status.value.mutedUntil).getTime() > Date.now()),
);

const stopPolling = () => {
  if (pollTimer !== null) {
    clearInterval(pollTimer);
    pollTimer = null;
  }
};

const startPolling = () => {
  stopPolling();
  pollTimer = setInterval(async () => {
    try {
      const resp = await telegramService.getProfileStatus();
      status.value = resp.data;
      if (resp.data.linked) {
        stopPolling();
        linkToken.value = null;
        qrSvg.value = '';
        $notify.ok($i18n.t('Connected'));
      }
    } catch {
      // Retry on next tick.
    }
  }, 3000);
};

const loadStatus = async () => {
  loading.value = true;
  loadError.value = false;
  try {
    const resp = await telegramService.getProfileStatus();
    status.value = resp.data;
    if (resp.data.linked) {
      stopPolling();
      linkToken.value = null;
      qrSvg.value = '';
    }
  } catch {
    loadError.value = true;
    $notify.error($i18n.t('Failed to load data'));
  } finally {
    loading.value = false;
  }
};

const createLink = async () => {
  if (generating.value) {
    return;
  }
  generating.value = true;
  try {
    const resp = await telegramService.createLinkToken();
    linkToken.value = resp.data;
    if (resp.data.deepLink) {
      qrSvg.value = await QRCode.toString(resp.data.deepLink, { type: 'svg', margin: 1 });
    } else {
      qrSvg.value = '';
    }
    startPolling();
  } catch (e: unknown) {
    const err = e as { data?: { reason?: string } };
    $notify.error($i18n.t('Failed to load data'), err.data?.reason);
  } finally {
    generating.value = false;
  }
};

const copyCommand = async () => {
  if (!linkToken.value) {
    return;
  }
  try {
    await navigator.clipboard.writeText(linkToken.value.command);
    $notify.ok($i18n.t('Copied'));
  } catch {
    $notify.error($i18n.t('Failed to save'));
  }
};

const sendTest = async () => {
  if (testing.value) {
    return;
  }
  testing.value = true;
  try {
    const resp = await telegramService.sendProfileTest();
    if (resp.data.ok) {
      $notify.ok($i18n.t('Test message sent'));
      await loadStatus();
    } else {
      $notify.error($i18n.t('Failed to send test message'), resp.data.error ?? undefined);
    }
  } catch {
    $notify.error($i18n.t('Failed to send test message'));
  } finally {
    testing.value = false;
  }
};

const setMute = async (minutes: number | null) => {
  if (muting.value) {
    return;
  }
  muting.value = true;
  try {
    const resp = await telegramService.setMute(minutes);
    status.value = resp.data;
  } catch {
    $notify.error($i18n.t('Failed to save'));
  } finally {
    muting.value = false;
  }
};

const confirmUnlink = async () => {
  if (unlinking.value) {
    return;
  }
  unlinking.value = true;
  try {
    await telegramService.unlinkProfile();
    $notify.ok($i18n.t('Unlinked'));
    unlinkDialog.value?.hide();
    await loadStatus();
  } catch {
    $notify.error($i18n.t('Failed to save'));
  } finally {
    unlinking.value = false;
  }
};

const formatTime = (iso: string) => {
  return new Date(iso).toLocaleString();
};

onMounted(loadStatus);
onBeforeUnmount(stopPolling);
</script>

<template>
  <div class="pad tg-page tg-profile-page">
    <nav class="breadcrumbs header">
      <ol role="list">
        <li>{{ $i18n.t('Telegram') }}</li>
      </ol>
    </nav>

    <div class="page-body">
      <div v-if="loading" class="panel pad muted">{{ $i18n.t('Loading...') }}</div>

      <div v-else-if="loadError" class="panel pad empty-panel">
        <div class="message error">{{ $i18n.t('Failed to load data') }}</div>
        <button type="button" @click="loadStatus">{{ $i18n.t('Retry') }}</button>
      </div>

      <div v-else-if="status && !status.botConfigured" class="panel pad empty-panel muted">
        {{ $i18n.t('Telegram integration is not configured by the administrator yet.') }}
      </div>

      <template v-else-if="status && !status.linked">
        <div class="panel pad tg-page">
          <p class="muted" style="margin: 0;">
            {{ $i18n.t('Connect your Telegram account to receive notifications, filter digests, and interact with issues right from the chat.') }}
          </p>

          <div v-if="!linkToken">
            <ButtonBusy type="button" class="primary" :busy="generating" :disabled="generating" @click="createLink">
              {{ $i18n.t('Connect Telegram') }}
            </ButtonBusy>
          </div>

          <div v-else class="tg-page">
            <div class="tg-inline-row">
              <a
                v-if="linkToken.deepLink"
                :href="linkToken.deepLink"
                target="_blank"
                rel="noopener noreferrer"
                class="button primary"
              >
                {{ $i18n.t('Open in Telegram') }}
              </a>
              <ButtonBusy type="button" :busy="generating" :disabled="generating" @click="createLink">
                {{ $i18n.t('Generate new link') }}
              </ButtonBusy>
            </div>

            <div v-if="qrSvg" class="tg-page" style="gap: 6px;">
              <div class="tg-qr-box" v-html="qrSvg"></div>
              <span class="muted">{{ $i18n.t('Scan QR code with your phone to open the bot.') }}</span>
            </div>

            <div class="tg-page" style="gap: 6px;">
              <span class="muted">{{ $i18n.t('Or send this command to the bot:') }}</span>
              <div class="tg-token-cmd">
                <code>{{ linkToken.command }}</code>
                <button type="button" class="button-small" @click="copyCommand">{{ $i18n.t('Copy') }}</button>
              </div>
            </div>

            <div class="muted">
              {{ $i18n.t('Waiting for confirmation in Telegram...') }} · {{ $i18n.t('Link expires at {0}', formatTime(linkToken.expiresAt)) }}
            </div>
          </div>
        </div>
      </template>

      <template v-else-if="status && status.linked">
        <div class="panel pad tg-page">
          <div class="tg-inline-row" style="justify-content: space-between;">
            <div class="tg-inline-row">
              <span class="tg-badge" :class="status.blocked ? 'is-danger' : (isMuted ? 'is-warn' : 'is-ok')">
                {{ status.blocked ? $i18n.t('Blocked') : (isMuted ? $i18n.t('Muted') : $i18n.t('Connected')) }}
              </span>
              <strong v-if="status.telegramUsername">@{{ status.telegramUsername }}</strong>
              <span v-if="status.telegramDisplayName" class="muted">{{ status.telegramDisplayName }}</span>
            </div>
            <router-link
              class="button"
              :to="{ name: 'profileNotifications', params: { login: loginParam } }"
            >
              {{ $i18n.t('Notification preferences') }}
            </router-link>
          </div>

          <div v-if="status.blocked" class="message error">
            {{ $i18n.t('Bot is blocked in Telegram. Unblock the bot in Telegram and send a test message.') }}
          </div>

          <div v-if="isMuted && status.mutedUntil" class="message warning">
            {{ $i18n.t('Notifications are paused until {0}', formatTime(status.mutedUntil)) }}
          </div>

          <div class="tg-inline-row">
            <span class="muted">{{ $i18n.t('Pause notifications') }}:</span>
            <button type="button" class="button-small" :disabled="muting" @click="setMute(60)">{{ $i18n.t('1 hour') }}</button>
            <button type="button" class="button-small" :disabled="muting" @click="setMute(480)">{{ $i18n.t('8 hours') }}</button>
            <button type="button" class="button-small" :disabled="muting" @click="setMute(1440)">{{ $i18n.t('24 hours') }}</button>
            <button v-if="isMuted" type="button" class="button-small" :disabled="muting" @click="setMute(null)">{{ $i18n.t('Resume') }}</button>
          </div>

          <div class="tg-inline-row">
            <ButtonBusy type="button" :busy="testing" :disabled="testing" @click="sendTest">
              {{ $i18n.t('Send test message') }}
            </ButtonBusy>
            <button type="button" class="dangerous" @click="unlinkDialog?.show()">
              {{ $i18n.t('Disconnect') }}
            </button>
          </div>
        </div>
      </template>

      <div class="panel pad" style="margin-top: 16px;">
        <h4 class="tg-section-title">{{ $i18n.t('What you can do in Telegram') }}</h4>
        <ul class="tg-hint-list">
          <li>{{ $i18n.t('Receive notifications about issue events, filter subscriptions, and direct plugin alerts.') }}</li>
          <li v-if="!status || status.replyCommentsEnabled">
            {{ $i18n.t('Reply to any issue notification to add a comment (threaded when replying to a comment).') }}
          </li>
          <li v-if="!status || status.statusActionsEnabled">
            {{ $i18n.t('Change issue status in one click using the Status button for transitions without required fields.') }}
          </li>
          <li>{{ $i18n.t('Use /mute 1h, /unmute, /status, or /help directly in the chat with the bot.') }}</li>
        </ul>
      </div>
    </div>

    <BaseDialog ref="unlinkDialog" :busy="unlinking">
      <template #header>{{ $i18n.t('Disconnect Telegram') }}</template>
      <template #default>
        <div class="pad">{{ $i18n.t('Disconnect your Telegram account from Luna?') }}</div>
      </template>
      <template #footer>
        <div>
          <button type="button" :disabled="unlinking" @click="unlinkDialog?.hide()">{{ $i18n.t('Cancel') }}</button>
          <ButtonBusy type="button" class="dangerous" :busy="unlinking" :disabled="unlinking" @click="confirmUnlink">
            {{ $i18n.t('Disconnect') }}
          </ButtonBusy>
        </div>
      </template>
    </BaseDialog>
  </div>
</template>
