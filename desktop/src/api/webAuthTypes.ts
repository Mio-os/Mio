import type { LockWallpaperMeta, NodeBackgroundSlot } from "./configTypes";

export interface WebAuthStatus {
  authRequired: boolean;
  authenticated: boolean;
  setupRequired: boolean;
  requiresSetupCode: boolean;
  totpEnabled: boolean;
  adminUsername: string | null;
  principalKind: string | null;
  nodeId: string;
  nodeName: string;
  displayName: string;
  hasAvatar: boolean;
  avatarUrl: string | null;
  lockWallpaper: LockWallpaperMeta | null;
  webMode: boolean;
}

export interface AuthLoginResult {
  ok: boolean;
  statusCode: number;
  requiresTotp?: boolean;
  challengeToken?: string;
  adminSessionToken?: string;
  usedRecoveryCode?: boolean;
  username?: string;
  nodeId?: string;
  nodeName?: string;
  error?: string;
  retryAfterSeconds?: number;
}

export interface AuthSessionItem {
  id: string;
  label: string;
  userAgent: string;
  ipAddr: string;
  createdAt: number;
  lastSeenAt: number;
  expiresAt: number;
  current: boolean;
}

export interface ApiTokenItem {
  id: string;
  name: string;
  prefix: string;
  createdAt: number;
  lastUsedAt?: number | null;
  expiresAt?: number | null;
}

export interface CreatedApiToken {
  item: ApiTokenItem;
  token: string;
}

export interface TotpSetupResponse {
  secretBase32: string;
  otpauthUri: string;
  qrSize: number;
  qrModules: number[];
}

export interface TotpEnableResponse {
  ok: boolean;
  recoveryCodes: string[];
}

export interface TotpStatusResponse {
  ok: boolean;
  remaining: number;
  recoveryCodes?: string[];
}
export type { LockWallpaperMeta, NodeBackgroundSlot };
