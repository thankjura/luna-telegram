import { client } from '@/utils/client.ts';

export interface TelegramSettingsDto {
  enabled: boolean;
  hasBotToken: boolean;
  botUsername: string | null;
  botDisplayName: string | null;
  apiBaseUrl: string | null;
  proxyType: 'NONE' | 'HTTP' | 'SOCKS';
  proxyHost: string | null;
  proxyPort: number | null;
  proxyUsername: string | null;
  hasProxyPassword: boolean;
  recipientScope: 'PERSONAL' | 'SCHEMA';
  coalesceSeconds: number;
  maxFilterIssues: number;
  enableReplyComments: boolean;
  enableStatusActions: boolean;
}

export interface UpdateTelegramSettingsRequest {
  enabled: boolean;
  botToken?: string | null;
  clearBotToken: boolean;
  apiBaseUrl?: string | null;
  proxyType: 'NONE' | 'HTTP' | 'SOCKS';
  proxyHost?: string | null;
  proxyPort?: number | null;
  proxyUsername?: string | null;
  proxyPassword?: string | null;
  clearProxyPassword: boolean;
  recipientScope: 'PERSONAL' | 'SCHEMA';
  coalesceSeconds: number;
  maxFilterIssues: number;
  enableReplyComments: boolean;
  enableStatusActions: boolean;
}

export interface TestConnectionResponse {
  ok: boolean;
  username: string | null;
  firstName: string | null;
  error: string | null;
}

export interface LinkedUserDto {
  userId: number;
  login: string | null;
  displayName: string | null;
  telegramUsername: string | null;
  telegramDisplayName: string | null;
  blocked: boolean;
  mutedUntil: string | null;
  linkedAt: string;
}

export interface ProfileTelegramStatusDto {
  botConfigured: boolean;
  botUsername: string | null;
  linked: boolean;
  telegramUsername: string | null;
  telegramDisplayName: string | null;
  blocked: boolean;
  mutedUntil: string | null;
  linkedAt: string | null;
  replyCommentsEnabled: boolean;
  statusActionsEnabled: boolean;
}

export interface LinkTokenDto {
  token: string;
  command: string;
  deepLink: string | null;
  expiresAt: string;
}

export interface TestSendResult {
  ok: boolean;
  error: string | null;
}

export const telegramService = {
  getSettings: () => client.get<TelegramSettingsDto>('/admin/settings'),
  updateSettings: (payload: UpdateTelegramSettingsRequest) =>
    client.put<TelegramSettingsDto>('/admin/settings', payload),
  testConnection: (payload: {
    botToken?: string | null;
    apiBaseUrl?: string | null;
    proxyType?: string | null;
    proxyHost?: string | null;
    proxyPort?: number | null;
    proxyUsername?: string | null;
    proxyPassword?: string | null;
  }) => client.post<TestConnectionResponse>('/admin/test-connection', payload),
  listLinks: () => client.get<LinkedUserDto[]>('/admin/links'),
  adminUnlink: (userId: number) => client.delete<{ unlinked: boolean }>(`/admin/links/${userId}`),

  getProfileStatus: () => client.get<ProfileTelegramStatusDto>('/profile/status'),
  createLinkToken: () => client.post<LinkTokenDto>('/profile/link-token', {}),
  sendProfileTest: () => client.post<TestSendResult>('/profile/test', {}),
  setMute: (minutes: number | null) =>
    client.put<ProfileTelegramStatusDto>('/profile/mute', { minutes }),
  unlinkProfile: () => client.delete<{ unlinked: boolean }>('/profile/link'),
};
