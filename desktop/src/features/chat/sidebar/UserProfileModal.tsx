import { useEffect, useState } from "react";
import {
  AppIcons,
  Button,
  ButtonLabel,
  EntityIcon,
  ModalDialog,
  showToast,
} from "@/designsystem";
import { useClientScope } from "@/shared";
import { readNodeUserProfileRaw, writeNodeUserProfileRaw } from "@/store/nodeScopeReset";
import { useNodeStore } from "@/store/nodeStore";

export interface LocalUserProfile {
  name: string;
  persona: string;
  hasAvatar?: boolean;
  avatarVersion?: string;
}

export function readCachedUserProfile(nodeId?: string): LocalUserProfile {
  try {
    const scopeId = nodeId ?? useNodeStore.getState().activeNodeId;
    const raw = readNodeUserProfileRaw(scopeId);
    if (!raw) return { name: "Mio 用户", persona: "" };
    const parsed = JSON.parse(raw) as Partial<LocalUserProfile>;
    return {
      name: parsed.name?.trim() || "Mio 用户",
      persona: parsed.persona ?? "",
      hasAvatar: Boolean(parsed.hasAvatar),
      avatarVersion: parsed.avatarVersion ?? "",
    };
  } catch {
    return { name: "Mio 用户", persona: "" };
  }
}

export function writeCachedUserProfile(profile: LocalUserProfile, nodeId?: string) {
  const scopeId = nodeId ?? useNodeStore.getState().activeNodeId;
  writeNodeUserProfileRaw(scopeId, JSON.stringify(profile));
  if (typeof window !== "undefined") {
    window.dispatchEvent(new CustomEvent<LocalUserProfile>("mio:user-profile-updated", { detail: profile }));
  }
}

interface UserProfileModalProps {
  open: boolean;
  onClose: () => void;
  profile: LocalUserProfile;
  avatarUrl?: string | null;
  onSaved: (profile: LocalUserProfile) => void;
}

/**
 * 侧边栏底部点击呼出的「用户资料」居中弹窗：配置用户名称、头像图片与个人介绍。
 */
export function UserProfileModal({
  open,
  onClose,
  profile,
  avatarUrl,
  onSaved,
}: UserProfileModalProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const scope = useClientScope(client);
  const [name, setName] = useState(profile.name);
  const [persona, setPersona] = useState(profile.persona);
  const [saving, setSaving] = useState(false);
  const [uploadingAvatar, setUploadingAvatar] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setName(profile.name);
    setPersona(profile.persona);
    setError(null);
  }, [open, profile.name, profile.persona]);

  async function handleUploadAvatar(file: File) {
    const run = scope.begin();
    if (!run) return;
    const targetNodeId = activeNodeId;
    setUploadingAvatar(true);
    setError(null);
    try {
      const synced = await run.client.uploadUserAvatar(file);
      const next: LocalUserProfile = {
        name: synced.name?.trim() || name.trim() || "Mio 用户",
        persona: synced.persona ?? persona.trim(),
        hasAvatar: Boolean(synced.hasAvatar),
        avatarVersion: synced.avatarVersion ?? String(Date.now()),
      };
      writeCachedUserProfile(next, targetNodeId);
      run.apply(() => {
        onSaved(next);
        showToast("用户头像已更新", "success");
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setUploadingAvatar(false));
    }
  }

  async function handleClearAvatar() {
    const run = scope.begin();
    if (!run) return;
    const targetNodeId = activeNodeId;
    setUploadingAvatar(true);
    setError(null);
    try {
      const synced = await run.client.updateUserProfile({ clearAvatar: true });
      const next: LocalUserProfile = {
        name: synced.name?.trim() || name.trim() || "Mio 用户",
        persona: synced.persona ?? persona.trim(),
        hasAvatar: false,
        avatarVersion: "",
      };
      writeCachedUserProfile(next, targetNodeId);
      run.apply(() => {
        onSaved(next);
        showToast("已恢复默认头像", "info");
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setUploadingAvatar(false));
    }
  }

  async function handleSave() {
    const targetNodeId = activeNodeId;
    const run = scope.begin();
    const next: LocalUserProfile = {
      name: name.trim() || "Mio 用户",
      persona: persona.trim(),
      hasAvatar: profile.hasAvatar,
      avatarVersion: profile.avatarVersion,
    };
    setSaving(true);
    setError(null);
    try {
      if (run) {
        const synced = await run.client.updateUserProfile({
          name: next.name,
          persona: next.persona,
        });
        const finalProfile: LocalUserProfile = {
          name: synced.name?.trim() || next.name,
          persona: synced.persona ?? next.persona,
          hasAvatar: Boolean(synced.hasAvatar),
          avatarVersion: synced.avatarVersion ?? next.avatarVersion,
        };
        writeCachedUserProfile(finalProfile, targetNodeId);
        run.apply(() => {
          onSaved(finalProfile);
          onClose();
        });
      } else {
        writeCachedUserProfile(next, targetNodeId);
        onSaved(next);
        onClose();
      }
    } catch (e) {
      if (!run || run.isCurrent()) {
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (!run || run.isCurrent()) {
        setSaving(false);
      }
    }
  }

  return (
    <ModalDialog open={open} onClose={onClose} maxWidthClass="max-w-[420px]">
      <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
        <span className="text-[15px] font-semibold text-[var(--mio-text)]">用户资料</span>
        <button
          type="button"
          onClick={onClose}
          aria-label="关闭"
          className="mio-tactile inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
        >
          <AppIcons.Close className="h-[18px] w-[18px]" />
        </button>
      </div>

      <div className="flex flex-col gap-4 p-5">
        <div className="flex items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-3.5">
            <EntityIcon
              name={name || "M"}
              image={avatarUrl || undefined}
              size={48}
              shape="circle"
              accent
            />
            <div className="min-w-0">
              <div className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
                {name.trim() || "Mio 用户"}
              </div>
              <div className="text-[12px] text-[var(--mio-text-muted)]">
                {client ? "保存后将同步到当前节点" : "本地保存（连接节点后可同步）"}
              </div>
            </div>
          </div>

          {client && (
            <div className="flex shrink-0 items-center gap-1.5">
              <ButtonLabel variant="secondary">
                <span>{uploadingAvatar ? "上传中…" : "换头像"}</span>
                <input
                  type="file"
                  accept="image/*"
                  disabled={uploadingAvatar}
                  className="hidden"
                  onChange={(e) => {
                    const f = e.target.files?.[0];
                    if (f) void handleUploadAvatar(f);
                    e.target.value = "";
                  }}
                />
              </ButtonLabel>
              {profile.hasAvatar && (
                <Button
                  disabled={uploadingAvatar}
                  onClick={() => void handleClearAvatar()}
                  variant="secondary"
                >
                  清除
                </Button>
              )}
            </div>
          )}
        </div>

        {error && (
          <div className="rounded-[10px] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
            {error}
          </div>
        )}

        <label className="flex flex-col gap-1.5 text-[12px] text-[var(--mio-text-muted)]">
          <span>用户名称</span>
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="Mio 用户"
            className="w-full rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/55 px-3 py-2 text-[13px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
          />
        </label>

        <label className="flex flex-col gap-1.5 text-[12px] text-[var(--mio-text-muted)]">
          <span>个人介绍</span>
          <textarea
            rows={4}
            value={persona}
            onChange={(e) => setPersona(e.target.value)}
            placeholder="填写个人简介、常用习惯或背景信息（供对话与记忆引用）"
            className="w-full resize-y rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/55 px-3 py-2 text-[13px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
          />
        </label>

        <div className="flex items-center justify-end gap-2 pt-1">
          <button
            type="button"
            onClick={onClose}
            className="mio-tactile cursor-pointer rounded-[10px] px-3.5 py-1.5 text-[12.5px] text-[var(--mio-text-muted)]"
          >
            取消
          </button>
          <button
            type="button"
            disabled={saving}
            onClick={() => void handleSave()}
            className="mio-tactile cursor-pointer rounded-[10px] bg-[var(--mio-accent)] px-4 py-1.5 text-[12.5px] font-medium text-[var(--mio-accent-fg)] disabled:opacity-45"
          >
            {saving ? "保存中…" : "保存"}
          </button>
        </div>
      </div>
    </ModalDialog>
  );
}
