<script setup lang="ts">
import { computed, onMounted, ref, useTemplateRef, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import type { ComponentExposed } from 'vue-component-type-helpers';
import {
  $notify,
  BaseDialog,
  ButtonBusy,
  InputNumber,
  LoadOverlayComponent,
  RelativeTime,
  SingleSelect,
  ToggleComponent,
  type Errors,
  type Option,
} from 'luna';
import { $i18n } from '@/utils/i18n.ts';
import {
  type LinkedUserDto,
  type TelegramSettingsDto,
  type UpdateTelegramSettingsRequest,
  telegramService,
} from '@/services/telegramService.ts';
import '@/assets/general.scss';

type AdminTab = 'bot' | 'connection' | 'delivery' | 'users';
type SettingsTab = Exclude<AdminTab, 'users'>;

const parseTab = (value: unknown): AdminTab =>
  value === 'connection' || value === 'delivery' || value === 'users' ? value : 'bot';

const route = useRoute();
const router = useRouter();
const activeTab = ref<AdminTab>(parseTab(route.query.tab));

const loading = ref(false);
const loadError = ref(false);
const savingTab = ref<SettingsTab | null>(null);
const testing = ref(false);

const settings = ref<TelegramSettingsDto | null>(null);
const links = ref<LinkedUserDto[]>([]);
const linksLoading = ref(false);

const botForm = ref({
  enabled: false,
  botToken: '',
  clearBotToken: false,
});

const connectionForm = ref({
  apiBaseUrl: '',
  proxyType: 'NONE' as 'NONE' | 'HTTP' | 'SOCKS',
  proxyHost: '',
  proxyPort: undefined as number | undefined,
  proxyUsername: '',
  proxyPassword: '',
  clearProxyPassword: false,
});

const deliveryForm = ref({
  recipientScope: 'PERSONAL' as 'PERSONAL' | 'SCHEMA',
  coalesceSeconds: 5 as number | undefined,
  maxFilterIssues: 10 as number | undefined,
  enableReplyComments: true,
  enableStatusActions: true,
});

const botErrors = ref<Errors>({});
const connectionErrors = ref<Errors>({});
const deliveryErrors = ref<Errors>({});

const unlinkDialog = useTemplateRef<ComponentExposed<typeof BaseDialog>>('unlinkDialog');
const pendingUnlink = ref<LinkedUserDto | null>(null);
const unlinking = ref(false);

const proxyOptions = computed<Array<Option<'NONE' | 'HTTP' | 'SOCKS'>>>(() => [
  { id: 'NONE', name: $i18n.t('No proxy') },
  { id: 'HTTP', name: 'HTTP' },
  { id: 'SOCKS', name: 'SOCKS' },
]);

const scopeOptions = computed<Array<Option<'PERSONAL' | 'SCHEMA'>>>(() => [
  { id: 'PERSONAL', name: $i18n.t('Personal (watchers, author, assignee, mentions)') },
  { id: 'SCHEMA', name: $i18n.t('Notification schema (same as email)') },
]);

const selectTab = (tab: AdminTab) => {
  activeTab.value = tab;
  const currentTab = parseTab(route.query.tab);
  if (currentTab !== tab) {
    router.replace({
      query: tab === 'bot' ? { ...route.query, tab: undefined } : { ...route.query, tab },
    });
  }
};

watch(() => route.query.tab, (tab) => {
  activeTab.value = parseTab(tab);
});

const syncBotFromSettings = (data: TelegramSettingsDto) => {
  botForm.value = {
    enabled: data.enabled,
    botToken: '',
    clearBotToken: false,
  };
  botErrors.value = {};
};

const syncConnectionFromSettings = (data: TelegramSettingsDto) => {
  connectionForm.value = {
    apiBaseUrl: data.apiBaseUrl ?? '',
    proxyType: data.proxyType ?? 'NONE',
    proxyHost: data.proxyHost ?? '',
    proxyPort: data.proxyPort ?? undefined,
    proxyUsername: data.proxyUsername ?? '',
    proxyPassword: '',
    clearProxyPassword: false,
  };
  connectionErrors.value = {};
};

const syncDeliveryFromSettings = (data: TelegramSettingsDto) => {
  deliveryForm.value = {
    recipientScope: data.recipientScope ?? 'PERSONAL',
    coalesceSeconds: data.coalesceSeconds ?? 5,
    maxFilterIssues: data.maxFilterIssues ?? 10,
    enableReplyComments: data.enableReplyComments,
    enableStatusActions: data.enableStatusActions,
  };
  deliveryErrors.value = {};
};

const isBotDirty = computed(() => {
  const s = settings.value;
  if (!s) {
    return false;
  }
  return (
    botForm.value.enabled !== s.enabled ||
    botForm.value.botToken.trim() !== '' ||
    botForm.value.clearBotToken
  );
});

const isConnectionDirty = computed(() => {
  const s = settings.value;
  if (!s) {
    return false;
  }
  if (connectionForm.value.apiBaseUrl.trim() !== (s.apiBaseUrl ?? '')) {
    return true;
  }
  const savedProxyType = s.proxyType ?? 'NONE';
  if (connectionForm.value.proxyType !== savedProxyType) {
    return true;
  }
  if (connectionForm.value.proxyType !== 'NONE') {
    return (
      connectionForm.value.proxyHost.trim() !== (s.proxyHost ?? '') ||
      (connectionForm.value.proxyPort ?? null) !== (s.proxyPort ?? null) ||
      connectionForm.value.proxyUsername.trim() !== (s.proxyUsername ?? '') ||
      connectionForm.value.proxyPassword !== '' ||
      connectionForm.value.clearProxyPassword
    );
  }
  return false;
});

const isDeliveryDirty = computed(() => {
  const s = settings.value;
  if (!s) {
    return false;
  }
  return (
    deliveryForm.value.recipientScope !== (s.recipientScope ?? 'PERSONAL') ||
    Number(deliveryForm.value.coalesceSeconds ?? -1) !== s.coalesceSeconds ||
    Number(deliveryForm.value.maxFilterIssues ?? -1) !== s.maxFilterIssues ||
    deliveryForm.value.enableReplyComments !== s.enableReplyComments ||
    deliveryForm.value.enableStatusActions !== s.enableStatusActions
  );
});

const hasBotErrors = computed(() => Object.keys(botErrors.value).length > 0);
const hasConnectionErrors = computed(() => Object.keys(connectionErrors.value).length > 0);
const hasDeliveryErrors = computed(() => Object.keys(deliveryErrors.value).length > 0);

const buildBasePayload = (s: TelegramSettingsDto): UpdateTelegramSettingsRequest => ({
  enabled: s.enabled,
  botToken: null,
  clearBotToken: false,
  apiBaseUrl: s.apiBaseUrl,
  proxyType: s.proxyType ?? 'NONE',
  proxyHost: s.proxyHost,
  proxyPort: s.proxyPort,
  proxyUsername: s.proxyUsername,
  proxyPassword: null,
  clearProxyPassword: false,
  recipientScope: s.recipientScope ?? 'PERSONAL',
  coalesceSeconds: s.coalesceSeconds,
  maxFilterIssues: s.maxFilterIssues,
  enableReplyComments: s.enableReplyComments,
  enableStatusActions: s.enableStatusActions,
});

const resetBot = () => {
  if (settings.value) {
    syncBotFromSettings(settings.value);
  }
};

const resetConnection = () => {
  if (settings.value) {
    syncConnectionFromSettings(settings.value);
  }
};

const resetDelivery = () => {
  if (settings.value) {
    syncDeliveryFromSettings(settings.value);
  }
};

const loadLinks = async () => {
  linksLoading.value = true;
  try {
    const resp = await telegramService.listLinks();
    links.value = resp.data ?? [];
  } catch {
    links.value = [];
  } finally {
    linksLoading.value = false;
  }
};

const loadAll = async () => {
  loading.value = true;
  loadError.value = false;
  try {
    const [cfgResp, linksResp] = await Promise.all([
      telegramService.getSettings(),
      telegramService.listLinks(),
    ]);
    settings.value = cfgResp.data;
    syncBotFromSettings(cfgResp.data);
    syncConnectionFromSettings(cfgResp.data);
    syncDeliveryFromSettings(cfgResp.data);
    links.value = linksResp.data ?? [];
  } catch {
    loadError.value = true;
    $notify.error($i18n.t('Failed to load data'));
  } finally {
    loading.value = false;
  }
};

const saveBot = async () => {
  if (!settings.value || savingTab.value !== null) {
    return;
  }
  savingTab.value = 'bot';
  botErrors.value = {};
  try {
    const resp = await telegramService.updateSettings({
      ...buildBasePayload(settings.value),
      enabled: botForm.value.enabled,
      botToken: botForm.value.botToken.trim() || null,
      clearBotToken: botForm.value.clearBotToken,
    });
    settings.value = resp.data;
    syncBotFromSettings(resp.data);
    $notify.ok($i18n.t('Saved'));
  } catch (e: unknown) {
    const err = e as { data?: { errors?: Errors; reason?: string } };
    botErrors.value = err.data?.errors ?? {};
    $notify.error($i18n.t('Failed to save'), err.data?.reason);
  } finally {
    savingTab.value = null;
  }
};

const saveConnection = async () => {
  if (!settings.value || savingTab.value !== null) {
    return;
  }
  savingTab.value = 'connection';
  connectionErrors.value = {};
  const isProxy = connectionForm.value.proxyType !== 'NONE';
  try {
    const resp = await telegramService.updateSettings({
      ...buildBasePayload(settings.value),
      apiBaseUrl: connectionForm.value.apiBaseUrl.trim() || null,
      proxyType: connectionForm.value.proxyType,
      proxyHost: isProxy ? connectionForm.value.proxyHost.trim() || null : null,
      proxyPort: isProxy ? (connectionForm.value.proxyPort ?? null) : null,
      proxyUsername: isProxy ? connectionForm.value.proxyUsername.trim() || null : null,
      proxyPassword: isProxy ? (connectionForm.value.proxyPassword || null) : null,
      clearProxyPassword: isProxy ? connectionForm.value.clearProxyPassword : false,
    });
    settings.value = resp.data;
    syncConnectionFromSettings(resp.data);
    $notify.ok($i18n.t('Saved'));
  } catch (e: unknown) {
    const err = e as { data?: { errors?: Errors; reason?: string } };
    connectionErrors.value = err.data?.errors ?? {};
    $notify.error($i18n.t('Failed to save'), err.data?.reason);
  } finally {
    savingTab.value = null;
  }
};

const saveDelivery = async () => {
  if (!settings.value || savingTab.value !== null) {
    return;
  }
  savingTab.value = 'delivery';
  deliveryErrors.value = {};
  try {
    const resp = await telegramService.updateSettings({
      ...buildBasePayload(settings.value),
      recipientScope: deliveryForm.value.recipientScope,
      coalesceSeconds: Number(deliveryForm.value.coalesceSeconds ?? 5),
      maxFilterIssues: Number(deliveryForm.value.maxFilterIssues ?? 10),
      enableReplyComments: deliveryForm.value.enableReplyComments,
      enableStatusActions: deliveryForm.value.enableStatusActions,
    });
    settings.value = resp.data;
    syncDeliveryFromSettings(resp.data);
    $notify.ok($i18n.t('Saved'));
  } catch (e: unknown) {
    const err = e as { data?: { errors?: Errors; reason?: string } };
    deliveryErrors.value = err.data?.errors ?? {};
    $notify.error($i18n.t('Failed to save'), err.data?.reason);
  } finally {
    savingTab.value = null;
  }
};

const testConnection = async () => {
  if (testing.value) {
    return;
  }
  testing.value = true;
  const isProxy = connectionForm.value.proxyType !== 'NONE';
  try {
    const resp = await telegramService.testConnection({
      botToken: botForm.value.botToken.trim() || null,
      apiBaseUrl: connectionForm.value.apiBaseUrl.trim(),
      proxyType: connectionForm.value.proxyType,
      proxyHost: isProxy ? connectionForm.value.proxyHost.trim() : '',
      proxyPort: isProxy ? (connectionForm.value.proxyPort ?? null) : null,
      proxyUsername: isProxy ? connectionForm.value.proxyUsername.trim() : '',
      proxyPassword: isProxy ? (connectionForm.value.proxyPassword || null) : null,
    });
    if (resp.data.ok) {
      const name = resp.data.username || resp.data.firstName || '';
      $notify.ok($i18n.t('Connected as @{0}', name));
      if (!botForm.value.botToken.trim() && settings.value) {
        settings.value.botUsername = resp.data.username;
        settings.value.botDisplayName = resp.data.firstName;
      }
    } else {
      $notify.error($i18n.t('Connection failed'), resp.data.error ?? undefined);
    }
  } catch (e: unknown) {
    const err = e as { data?: { reason?: string } };
    $notify.error($i18n.t('Connection failed'), err.data?.reason);
  } finally {
    testing.value = false;
  }
};

const askUnlink = (link: LinkedUserDto) => {
  pendingUnlink.value = link;
  unlinkDialog.value?.show();
};

const confirmUnlink = async () => {
  if (!pendingUnlink.value || unlinking.value) {
    return;
  }
  unlinking.value = true;
  try {
    await telegramService.adminUnlink(pendingUnlink.value.userId);
    $notify.ok($i18n.t('Unlinked'));
    unlinkDialog.value?.hide();
    pendingUnlink.value = null;
    await loadLinks();
  } catch {
    $notify.error($i18n.t('Failed to save'));
  } finally {
    unlinking.value = false;
  }
};

const isMuted = (link: LinkedUserDto) =>
  Boolean(link.mutedUntil && new Date(link.mutedUntil).getTime() > Date.now());

onMounted(loadAll);
</script>

<template>
  <div class="pad tg-admin-page">
    <nav class="breadcrumbs header">
      <ol role="list">
        <li><span>{{ $i18n.t('Telegram integration') }}</span></li>
      </ol>
      <div v-if="settings?.botUsername" class="actions">
        <span class="tg-badge is-ok">{{ $i18n.t('Bot: @{0}', settings.botUsername) }}</span>
      </div>
    </nav>

    <div class="tabs-header no-border">
      <ul>
        <li :class="{ active: activeTab === 'bot', dirty: isBotDirty, error: hasBotErrors }">
          <button type="button" @click="selectTab('bot')">{{ $i18n.t('Bot settings') }}</button>
        </li>
        <li :class="{ active: activeTab === 'connection', dirty: isConnectionDirty, error: hasConnectionErrors }">
          <button type="button" @click="selectTab('connection')">{{ $i18n.t('Connection settings') }}</button>
        </li>
        <li :class="{ active: activeTab === 'delivery', dirty: isDeliveryDirty, error: hasDeliveryErrors }">
          <button type="button" @click="selectTab('delivery')">{{ $i18n.t('Delivery and interactions') }}</button>
        </li>
        <li :class="{ active: activeTab === 'users' }">
          <button type="button" @click="selectTab('users')">
            <span>{{ $i18n.t('Linked users') }}</span>
            <span v-if="settings" class="tab-count">{{ links.length }}</span>
          </button>
        </li>
      </ul>
    </div>

    <div v-if="loadError" class="panel pad empty-panel">
      <div class="message error">{{ $i18n.t('Failed to load data') }}</div>
      <button type="button" @click="loadAll">{{ $i18n.t('Retry') }}</button>
    </div>

    <div v-else-if="activeTab === 'bot'" class="panel tg-tab-panel">
      <LoadOverlayComponent v-if="loading && !settings" :absolute="true" />
      <form v-if="settings" class="ui pad tg-settings-form" @submit.prevent="saveBot">
        <div class="tg-toggle-list">
          <div class="tg-toggle-row">
            <ToggleComponent id="tg-enabled" v-model="botForm.enabled" />
            <label for="tg-enabled" class="tg-toggle-label">{{ $i18n.t('Enable Telegram channel') }}</label>
          </div>
        </div>

        <div class="field-group">
          <label for="tg-bot-token">{{ $i18n.t('Bot token') }}</label>
          <input
            id="tg-bot-token"
            v-model="botForm.botToken"
            class="full-width"
            type="password"
            autocomplete="off"
            :disabled="botForm.clearBotToken"
            :placeholder="settings.hasBotToken ? $i18n.t('Token is saved (leave blank to keep)') : $i18n.t('Enter token from @BotFather')"
          />
          <div v-if="settings.hasBotToken" class="tg-checkbox-row">
            <input id="tg-clear-bot-token" v-model="botForm.clearBotToken" type="checkbox" />
            <label for="tg-clear-bot-token">{{ $i18n.t('Clear saved token') }}</label>
          </div>
          <div v-if="botErrors['botToken']" class="error">{{ botErrors['botToken'] }}</div>
        </div>

        <div class="form-footer tg-form-footer">
          <button type="button" :disabled="!isBotDirty || savingTab !== null" @click="resetBot">
            {{ $i18n.t('Cancel') }}
          </button>
          <ButtonBusy
            class="primary"
            type="submit"
            :busy="savingTab === 'bot'"
            :disabled="!isBotDirty || savingTab !== null"
          >
            {{ $i18n.t('Save') }}
          </ButtonBusy>
          <ButtonBusy
            class="tg-footer-secondary"
            :busy="testing"
            :disabled="testing"
            type="button"
            @click="testConnection"
          >
            {{ $i18n.t('Test connection') }}
          </ButtonBusy>
        </div>
      </form>
    </div>

    <div v-else-if="activeTab === 'connection'" class="panel tg-tab-panel">
      <LoadOverlayComponent v-if="loading && !settings" :absolute="true" />
      <form v-if="settings" class="ui pad tg-settings-form" @submit.prevent="saveConnection">
        <div class="field-group">
          <label for="tg-api-url">{{ $i18n.t('API base URL (optional)') }}</label>
          <input
            id="tg-api-url"
            v-model="connectionForm.apiBaseUrl"
            class="full-width"
            type="text"
            placeholder="https://api.telegram.org"
          />
          <div v-if="connectionErrors['apiBaseUrl']" class="error">{{ connectionErrors['apiBaseUrl'] }}</div>
        </div>

        <div class="field-group">
          <label for="tg-proxy-type">{{ $i18n.t('Proxy type') }}</label>
          <SingleSelect
            id="tg-proxy-type"
            v-model="connectionForm.proxyType"
            class="tg-select-compact"
            :options="proxyOptions"
            :enable-clear="false"
          />
        </div>

        <template v-if="connectionForm.proxyType !== 'NONE'">
          <div class="tg-row-host-port">
            <div class="field-group">
              <label for="tg-proxy-host">{{ $i18n.t('Proxy host') }}</label>
              <input
                id="tg-proxy-host"
                v-model="connectionForm.proxyHost"
                class="full-width"
                type="text"
                placeholder="proxy.internal"
              />
              <div v-if="connectionErrors['proxyHost']" class="error">{{ connectionErrors['proxyHost'] }}</div>
            </div>
            <div class="field-group">
              <label for="tg-proxy-port">{{ $i18n.t('Proxy port') }}</label>
              <InputNumber
                id="tg-proxy-port"
                v-model="connectionForm.proxyPort"
                class="tg-input-number"
                :min="1"
                :max="65535"
                placeholder="8080"
                :label="$i18n.t('Proxy port')"
              />
              <div v-if="connectionErrors['proxyPort']" class="error">{{ connectionErrors['proxyPort'] }}</div>
            </div>
          </div>

          <div class="tg-grid-2">
            <div class="field-group">
              <label for="tg-proxy-user">{{ $i18n.t('Proxy username (optional)') }}</label>
              <input
                id="tg-proxy-user"
                v-model="connectionForm.proxyUsername"
                class="full-width"
                type="text"
                autocomplete="off"
              />
            </div>
            <div class="field-group">
              <label for="tg-proxy-pass">{{ $i18n.t('Proxy password (optional)') }}</label>
              <input
                id="tg-proxy-pass"
                v-model="connectionForm.proxyPassword"
                class="full-width"
                type="password"
                autocomplete="off"
                :disabled="connectionForm.clearProxyPassword"
                :placeholder="settings.hasProxyPassword ? $i18n.t('Password is saved (leave blank to keep)') : ''"
              />
              <div v-if="settings.hasProxyPassword" class="tg-checkbox-row">
                <input id="tg-clear-proxy-pass" v-model="connectionForm.clearProxyPassword" type="checkbox" />
                <label for="tg-clear-proxy-pass">{{ $i18n.t('Clear saved password') }}</label>
              </div>
            </div>
          </div>
        </template>

        <div class="form-footer tg-form-footer">
          <button type="button" :disabled="!isConnectionDirty || savingTab !== null" @click="resetConnection">
            {{ $i18n.t('Cancel') }}
          </button>
          <ButtonBusy
            class="primary"
            type="submit"
            :busy="savingTab === 'connection'"
            :disabled="!isConnectionDirty || savingTab !== null"
          >
            {{ $i18n.t('Save') }}
          </ButtonBusy>
          <ButtonBusy
            class="tg-footer-secondary"
            :busy="testing"
            :disabled="testing"
            type="button"
            @click="testConnection"
          >
            {{ $i18n.t('Test connection') }}
          </ButtonBusy>
        </div>
      </form>
    </div>

    <div v-else-if="activeTab === 'delivery'" class="panel tg-tab-panel">
      <LoadOverlayComponent v-if="loading && !settings" :absolute="true" />
      <form v-if="settings" class="ui pad tg-settings-form" @submit.prevent="saveDelivery">
        <div class="field-group">
          <label for="tg-scope">{{ $i18n.t('Issue event recipients') }}</label>
          <SingleSelect
            id="tg-scope"
            v-model="deliveryForm.recipientScope"
            class="full-width"
            :options="scopeOptions"
            :enable-clear="false"
          />
        </div>

        <div class="tg-grid-2">
          <div class="field-group">
            <label for="tg-coalesce">{{ $i18n.t('Coalesce window') }}</label>
            <InputNumber
              id="tg-coalesce"
              v-model="deliveryForm.coalesceSeconds"
              class="tg-input-number tg-input-number--unit"
              :min="0"
              :max="300"
              :unit="$i18n.t('sec')"
              :label="$i18n.t('Coalesce window')"
            />
            <div v-if="deliveryErrors['coalesceSeconds']" class="error">{{ deliveryErrors['coalesceSeconds'] }}</div>
          </div>
          <div class="field-group">
            <label for="tg-max-filter">{{ $i18n.t('Max issues per filter digest') }}</label>
            <InputNumber
              id="tg-max-filter"
              v-model="deliveryForm.maxFilterIssues"
              class="tg-input-number"
              :min="1"
              :max="25"
              :label="$i18n.t('Max issues per filter digest')"
            />
            <div v-if="deliveryErrors['maxFilterIssues']" class="error">{{ deliveryErrors['maxFilterIssues'] }}</div>
          </div>
        </div>

        <div class="tg-toggle-list">
          <div class="tg-toggle-row">
            <ToggleComponent id="tg-reply-comments" v-model="deliveryForm.enableReplyComments" />
            <label for="tg-reply-comments" class="tg-toggle-label">
              {{ $i18n.t('Allow comments by replying to notifications') }}
            </label>
          </div>
          <div class="tg-toggle-row">
            <ToggleComponent id="tg-status-actions" v-model="deliveryForm.enableStatusActions" />
            <label for="tg-status-actions" class="tg-toggle-label">
              {{ $i18n.t('Allow quick status transitions via buttons') }}
            </label>
          </div>
        </div>

        <div class="form-footer tg-form-footer">
          <button type="button" :disabled="!isDeliveryDirty || savingTab !== null" @click="resetDelivery">
            {{ $i18n.t('Cancel') }}
          </button>
          <ButtonBusy
            class="primary"
            type="submit"
            :busy="savingTab === 'delivery'"
            :disabled="!isDeliveryDirty || savingTab !== null"
          >
            {{ $i18n.t('Save') }}
          </ButtonBusy>
        </div>
      </form>
    </div>

    <div v-else class="panel pad tg-tab-panel">
      <LoadOverlayComponent v-if="(loading && !settings) || linksLoading" :absolute="true" />
      <div class="tg-users-toolbar">
        <span class="muted">{{ $i18n.t('Linked users') }}: {{ links.length }}</span>
        <button type="button" class="button-small" :disabled="linksLoading" @click="loadLinks">
          {{ $i18n.t('Refresh') }}
        </button>
      </div>

      <div v-if="!linksLoading && links.length === 0" class="muted">
        {{ $i18n.t('No linked users yet.') }}
      </div>
      <div v-else-if="links.length > 0" class="tg-users-scroll panel">
        <table class="table full-width">
          <thead>
            <tr>
              <th>{{ $i18n.t('Luna user') }}</th>
              <th>{{ $i18n.t('Telegram account') }}</th>
              <th>{{ $i18n.t('Status') }}</th>
              <th>{{ $i18n.t('Linked at') }}</th>
              <th class="fit">{{ $i18n.t('Actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="link in links" :key="link.userId">
              <td>
                <strong>{{ link.displayName || link.login || `#${link.userId}` }}</strong>
                <div v-if="link.login" class="muted">{{ link.login }}</div>
              </td>
              <td>
                <span v-if="link.telegramUsername">@{{ link.telegramUsername }}</span>
                <span v-if="link.telegramDisplayName" class="muted">
                  {{ link.telegramUsername ? ` · ${link.telegramDisplayName}` : link.telegramDisplayName }}
                </span>
              </td>
              <td>
                <span v-if="link.blocked" class="tg-badge is-danger">{{ $i18n.t('Blocked') }}</span>
                <span v-else-if="isMuted(link)" class="tg-badge is-warn">{{ $i18n.t('Muted') }}</span>
                <span v-else class="tg-badge is-ok">{{ $i18n.t('Active') }}</span>
              </td>
              <td>
                <RelativeTime :value="link.linkedAt" />
              </td>
              <td class="fit">
                <button type="button" class="button-small dangerous" @click="askUnlink(link)">
                  {{ $i18n.t('Disconnect') }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <BaseDialog ref="unlinkDialog" :busy="unlinking">
      <template #header>{{ $i18n.t('Unlink Telegram account') }}</template>
      <template #default>
        <div v-if="pendingUnlink" class="pad">
          {{ $i18n.t('Unlink Telegram for "{0}"?', pendingUnlink.displayName || pendingUnlink.login || String(pendingUnlink.userId)) }}
        </div>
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
