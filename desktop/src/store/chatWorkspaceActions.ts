import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import { filterSessionsByWorkspace } from "./chatModelHelpers";
import { pruneWorkspaceCaches, refreshWorkspaceConfig } from "./chatSessionConfigActions";
import type { ChatState } from "./chatStateTypes";
import { captureEpoch } from "./epochGuard";
import { writeNodeLastWorkspaceId } from "./nodeScopeReset";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

export interface WorkspaceActionContext {
  set: SetState;
  get: GetState;
  getEpoch: () => number;
  getNodeScopeId: () => string;
}

export async function runSelectWorkspace(
  ctx: WorkspaceActionContext,
  client: MioBackendClient | null,
  workspaceId: string,
): Promise<void> {
  const guard = captureEpoch(ctx.getEpoch);
  const state = ctx.get();
  if (state.activeWorkspaceId === workspaceId) return;
  writeNodeLastWorkspaceId(ctx.getNodeScopeId(), workspaceId);
  const scoped = filterSessionsByWorkspace(state.sessions, state.workspaces, workspaceId);
  const first = scoped[0] ?? null;
  ctx.set({ activeWorkspaceId: workspaceId });
  await ctx.get().selectSession(client, first?.id ?? null);
  guard.apply(() => {
    void refreshWorkspaceConfig(ctx.set, client, workspaceId);
  });
}

export async function runCreateWorkspace(
  ctx: WorkspaceActionContext,
  client: MioBackendClient | null,
  name: string,
  path: string,
): Promise<string | null> {
  const cleanName = name.trim();
  const cleanPath = path.trim();
  if (!client) return "当前未连接到服务器节点";
  if (!cleanName || !cleanPath) return "名称与目录不能为空";
  const guard = captureEpoch(ctx.getEpoch);
  try {
    const created = await client.createWorkspace(cleanName, cleanPath);
    if (!guard.isFresh()) return null;
    const workspaces = await client.listWorkspaces();
    if (!guard.isFresh()) return null;
    writeNodeLastWorkspaceId(ctx.getNodeScopeId(), created.id);
    ctx.set((s) => {
      const nextDrafts = { ...s.draftConfigByWorkspace };
      delete nextDrafts[created.id];
      const nextDraftPerms = { ...s.draftPermissionByWorkspace };
      delete nextDraftPerms[created.id];
      return {
        workspaces: workspaces.length > 0 ? workspaces : [created, ...s.workspaces],
        activeWorkspaceId: created.id,
        draftConfigByWorkspace: nextDrafts,
        draftPermissionByWorkspace: nextDraftPerms,
      };
    });
    await ctx.get().selectSession(client, null);
    guard.apply(() => {
      void refreshWorkspaceConfig(ctx.set, client, created.id);
    });
    return null;
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    guard.apply(() => {
      ctx.set({ bannerError: msg, bannerErrorRetry: null });
    });
    return msg;
  }
}

export async function runRenameWorkspace(
  ctx: WorkspaceActionContext,
  client: MioBackendClient | null,
  workspaceId: string,
  name: string,
): Promise<string | null> {
  const clean = name.trim();
  if (!client) return "当前未连接到服务器节点";
  if (!clean) return "工作区名称不能为空";
  const guard = captureEpoch(ctx.getEpoch);
  try {
    await client.renameWorkspace(workspaceId, clean);
    guard.apply(() => {
      ctx.set((s) => ({
        workspaces: s.workspaces.map((w) => (w.id === workspaceId ? { ...w, name: clean } : w)),
      }));
    });
    return null;
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    guard.apply(() => {
      ctx.set({ bannerError: msg, bannerErrorRetry: null });
    });
    return guard.isFresh() ? msg : null;
  }
}

export async function runUpdateWorkspaceAvatar(
  ctx: WorkspaceActionContext,
  client: MioBackendClient | null,
  workspaceId: string,
  avatar: string | null,
): Promise<string | null> {
  if (!client) return "当前未连接到服务器节点";
  const guard = captureEpoch(ctx.getEpoch);
  try {
    const nextAvatar = avatar ?? "";
    await client.updateWorkspaceAvatar(workspaceId, nextAvatar);
    guard.apply(() => {
      ctx.set((s) => ({
        workspaces: s.workspaces.map((w) =>
          w.id === workspaceId ? { ...w, avatar: nextAvatar } : w,
        ),
      }));
    });
    return null;
  } catch (err) {
    const msg = `更新工作区头像失败：${err instanceof Error ? err.message : String(err)}`;
    guard.apply(() => {
      ctx.set({
        bannerError: msg,
        bannerErrorRetry: null,
      });
    });
    return guard.isFresh() ? msg : null;
  }
}

export async function runDeleteWorkspace(
  ctx: WorkspaceActionContext,
  client: MioBackendClient | null,
  workspaceId: string,
): Promise<string | null> {
  if (!client) return "当前未连接到服务器节点";
  const guard = captureEpoch(ctx.getEpoch);
  try {
    await client.deleteWorkspace(workspaceId);
    if (!guard.isFresh()) return null;
    // 同步清理该工作区的记忆空间（对齐安卓 ChatDrawerViewModel）
    await client.deleteMemoryScope({ type: "WORKSPACE", id: workspaceId }).catch((err) => {
      guard.apply(() => {
        console.warn(`[chatStore] deleteMemoryScope failed (${workspaceId}):`, err);
      });
    });
    if (!guard.isFresh()) return null;
    const wasActive = ctx.get().activeWorkspaceId === workspaceId;
    const remaining = ctx.get().workspaces.filter((w) => w.id !== workspaceId);
    const keepIds = new Set(remaining.map((w) => w.id));
    const nextWsId = wasActive ? (remaining[0]?.id ?? null) : ctx.get().activeWorkspaceId;
    if (wasActive) {
      writeNodeLastWorkspaceId(ctx.getNodeScopeId(), nextWsId);
    }
    ctx.set((s) => ({
      workspaces: remaining,
      activeWorkspaceId: nextWsId,
      ...pruneWorkspaceCaches(s, keepIds),
    }));
    if (!wasActive) return null;
    const scoped = filterSessionsByWorkspace(ctx.get().sessions, remaining, nextWsId);
    await ctx.get().selectSession(client, scoped[0]?.id ?? null);
    guard.apply(() => {
      void refreshWorkspaceConfig(ctx.set, client, nextWsId);
    });
    return null;
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    guard.apply(() => {
      ctx.set({ bannerError: msg, bannerErrorRetry: null });
    });
    return guard.isFresh() ? msg : null;
  }
}
