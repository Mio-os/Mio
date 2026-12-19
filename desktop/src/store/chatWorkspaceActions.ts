import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import { filterSessionsByWorkspace } from "./chatModelHelpers";
import { pruneWorkspaceCaches, refreshWorkspaceConfig } from "./chatSessionConfigActions";
import type { ChatState } from "./chatStateTypes";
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
  const epoch = ctx.getEpoch();
  const state = ctx.get();
  if (state.activeWorkspaceId === workspaceId) return;
  writeNodeLastWorkspaceId(ctx.getNodeScopeId(), workspaceId);
  const scoped = filterSessionsByWorkspace(state.sessions, state.workspaces, workspaceId);
  const first = scoped[0] ?? null;
  ctx.set({ activeWorkspaceId: workspaceId });
  await ctx.get().selectSession(client, first?.id ?? null);
  if (epoch !== ctx.getEpoch()) return;
  void refreshWorkspaceConfig(ctx.set, client, workspaceId);
}

export async function runCreateWorkspace(
  ctx: WorkspaceActionContext,
  client: MioBackendClient | null,
  name: string,
  path: string,
): Promise<string | null> {
  const cleanName = name.trim();
  const cleanPath = path.trim();
  if (!client || !cleanName || !cleanPath) return "名称与目录不能为空";
  const epoch = ctx.getEpoch();
  try {
    const created = await client.createWorkspace(cleanName, cleanPath);
    if (epoch !== ctx.getEpoch()) return null;
    const workspaces = await client.listWorkspaces();
    if (epoch !== ctx.getEpoch()) return null;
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
    if (epoch !== ctx.getEpoch()) return null;
    void refreshWorkspaceConfig(ctx.set, client, created.id);
    return null;
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    if (epoch !== ctx.getEpoch()) return msg;
    ctx.set({ bannerError: msg, bannerErrorRetry: null });
    return msg;
  }
}

export async function runRenameWorkspace(
  ctx: WorkspaceActionContext,
  client: MioBackendClient | null,
  workspaceId: string,
  name: string,
): Promise<void> {
  const clean = name.trim();
  if (!client || !clean) return;
  const epoch = ctx.getEpoch();
  try {
    await client.renameWorkspace(workspaceId, clean);
    if (epoch !== ctx.getEpoch()) return;
    ctx.set((s) => ({
      workspaces: s.workspaces.map((w) => (w.id === workspaceId ? { ...w, name: clean } : w)),
    }));
  } catch (err) {
    if (epoch !== ctx.getEpoch()) return;
    ctx.set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null });
  }
}

export async function runUpdateWorkspaceAvatar(
  ctx: WorkspaceActionContext,
  client: MioBackendClient | null,
  workspaceId: string,
  avatar: string | null,
): Promise<void> {
  if (!client) return;
  const epoch = ctx.getEpoch();
  try {
    const nextAvatar = avatar ?? "";
    await client.updateWorkspaceAvatar(workspaceId, nextAvatar);
    if (epoch !== ctx.getEpoch()) return;
    ctx.set((s) => ({
      workspaces: s.workspaces.map((w) =>
        w.id === workspaceId ? { ...w, avatar: nextAvatar } : w,
      ),
    }));
  } catch (err) {
    if (epoch !== ctx.getEpoch()) return;
    ctx.set({
      bannerError: `更新工作区头像失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
  }
}

export async function runDeleteWorkspace(
  ctx: WorkspaceActionContext,
  client: MioBackendClient | null,
  workspaceId: string,
): Promise<void> {
  if (!client) return;
  const epoch = ctx.getEpoch();
  try {
    await client.deleteWorkspace(workspaceId);
    if (epoch !== ctx.getEpoch()) return;
    // 同步清理该工作区的记忆空间（对齐安卓 ChatDrawerViewModel）
    await client.deleteMemoryScope({ type: "WORKSPACE", id: workspaceId }).catch((err) => {
      if (epoch === ctx.getEpoch()) {
        console.warn(`[chatStore] deleteMemoryScope failed (${workspaceId}):`, err);
      }
    });
    if (epoch !== ctx.getEpoch()) return;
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
    if (!wasActive) return;
    const scoped = filterSessionsByWorkspace(ctx.get().sessions, remaining, nextWsId);
    await ctx.get().selectSession(client, scoped[0]?.id ?? null);
    if (epoch !== ctx.getEpoch()) return;
    void refreshWorkspaceConfig(ctx.set, client, nextWsId);
  } catch (err) {
    if (epoch !== ctx.getEpoch()) return;
    ctx.set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null });
  }
}
