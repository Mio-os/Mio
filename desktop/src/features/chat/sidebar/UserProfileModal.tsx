import { useEffect, useState } from "react";
import {
  AppIcons,
  Button,
  ButtonLabel,
  EntityIcon,
  FieldLabel,
  IconButton,
  ModalDialog,
  showToast,
  StatusBanner,
  TextArea,
  TextInput,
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
  const activeNodeId = useNodeStore.getState().activeNodeId;
  const scopeId = nodeId ?? activeNodeId;
  writeNodeUserProfileRaw(scopeId, JSON.stringify(profile));
  if (typeof window !== "undefined" && scopeId === activeNodeId) {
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
    setSaving(false);
    setUploadingAvatar(false);
    setError(null);
  }, [open, activeNodeId, profile.name, profile.persona]);

  async function handleUploadAvatar(file: File) {
    if (uploadingAvatar) return;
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
    if (uploadingAvatar) return;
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
    if (saving) return;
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
    <ModalDialog open={open} onClose={onClose} maxWidthClass="max-w-[var(--mio-dialog-w-md)]">
      <div className="flex h-[52px] shrink-0 items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
        <span className="text-mio-md font-semibold text-[var(--mio-text)]">用户资料</span>
        <IconButton label="关闭" size="sm" onClick={onClose}>
          <AppIcons.Close className="h-mio-icon-md w-mio-icon-md" />
        </IconButton>
      </div>

      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-5">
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
              <div className="truncate text-mio-md font-semibold text-[var(--mio-text)]">
                {name.trim() || "Mio 用户"}
              </div>
              <div className="text-mio-sm text-[var(--mio-text-muted)]">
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

        <StatusBanner error={error} onDismiss={() => setError(null)} />

        <FieldLabel label="用户名称">
          <TextInput
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="Mio 用户"
          />
        </FieldLabel>

        <FieldLabel label="个人介绍">
          <TextArea
            rows={4}
            value={persona}
            onChange={(e) => setPersona(e.target.value)}
            placeholder="填写个人简介、常用习惯或背景信息（供对话与记忆引用）"
          />
        </FieldLabel>

        <div className="flex items-center justify-end gap-2 pt-1">
          <Button variant="ghost" onClick={onClose}>
            取消
          </Button>
          <Button variant="primary" disabled={saving} onClick={() => void handleSave()}>
            {saving ? "保存中…" : "保存"}
          </Button>
        </div>
      </div>
    </ModalDialog>
  );
}
