import { useEffect, useState } from "react";
import type { ProjectSkillFileContent, ProjectSkillStatus } from "@/api/runtimeTypes";
import type { Workspace } from "@/api/types";
import {
  AppIcons,
  Badge,
  Button,
  CardGroup,
  DetailPanelHeader,
  ListRow,
  Select,
  showToast,
} from "@/designsystem";
import { formatBytes, useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";

interface ProjectSkillsChangedDetail {
  source?: string;
  nodeId?: string;
  workspaceId?: string;
  path?: string;
  sha256?: string;
  status?: ProjectSkillStatus | null;
}

export function resolveProjectWorkspaceId(
  workspaces: Workspace[],
  preferred: string,
  activeWorkspaceId: string | null,
): string {
  if (preferred && workspaces.some((w) => w.id === preferred)) return preferred;
  if (activeWorkspaceId && workspaces.some((w) => w.id === activeWorkspaceId)) {
    return activeWorkspaceId;
  }
  if (workspaces.some((w) => w.id === "default")) return "default";
  return workspaces[0]?.id ?? "";
}

interface ProjectSkillsListGroupProps {
  workspaces: Workspace[];
  selectedWorkspaceId: string;
  projectSkills: ProjectSkillStatus[];
  activeRelPath: string | null;
  activeWorkspaceId: string | null;
  onChangeWorkspace: (workspaceId: string) => void;
  onSelect: (skill: ProjectSkillStatus, workspaceId: string) => void;
}

/** 左侧技能目录中的「项目技能」分组（多工作区时内联工作区切换器）。 */
export function ProjectSkillsListGroup({
  workspaces,
  selectedWorkspaceId,
  projectSkills,
  activeRelPath,
  activeWorkspaceId,
  onChangeWorkspace,
  onSelect,
}: ProjectSkillsListGroupProps) {
  if (projectSkills.length === 0 && workspaces.length <= 1) return null;

  return (
    <div className="flex flex-col gap-0.5">
      <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
        项目技能（{projectSkills.length}）
      </div>
      {workspaces.length > 1 && (
        <div className="px-2 pb-1">
          <Select
            variant="field"
            aria-label="项目技能工作区"
            value={selectedWorkspaceId}
            onValueChange={onChangeWorkspace}
            options={workspaces.map((ws) => ({
              value: ws.id,
              label: ws.name || ws.id,
              description: ws.path || undefined,
            }))}
            className="w-full"
          />
        </div>
      )}
      {projectSkills.map((skill) => {
        const isActive =
          activeWorkspaceId === selectedWorkspaceId && activeRelPath === skill.relPath;
        return (
          <ListRow
            key={`${selectedWorkspaceId}:${skill.relPath}`}
            appearance="grouped"
            active={isActive}
            onClick={() => onSelect(skill, selectedWorkspaceId)}
            leading={
              <AppIcons.Permission
                className={`h-4 w-4 ${
                  skill.trusted
                    ? "text-[var(--mio-success)]"
                    : skill.tampered
                      ? "text-[var(--mio-danger)]"
                      : "text-[var(--mio-flow-wait)]"
                }`}
              />
            }
            title={<span className="font-mono">{skill.name}</span>}
            badge={
              skill.trusted ? (
                <Badge tone="success">已信任</Badge>
              ) : skill.tampered ? (
                <Badge tone="danger">已变更</Badge>
              ) : (
                <Badge tone="neutral">未信任</Badge>
              )
            }
            subtitle={skill.description || skill.relPath}
          />
        );
      })}
    </div>
  );
}

interface ProjectSkillDetailPanelProps {
  skill: ProjectSkillStatus;
  workspaceId: string;
  workspaceName?: string;
  onChanged: (notice: string, updated?: ProjectSkillStatus) => void;
  onError: (message: string) => void;
}

/**
 * 工作区项目技能只读审阅与零信任操作详情卡：
 * 展示整包 SHA-256、工具揭示清单、附属文件清单与只读 SKILL.md 正文预览，支持一键信任或撤销信任。
 */
export function ProjectSkillDetailPanel({
  skill,
  workspaceId,
  workspaceName,
  onChanged,
  onError,
}: ProjectSkillDetailPanelProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const scope = useClientScope(client);
  const [busy, setBusy] = useState(false);
  const [loadedFiles, setLoadedFiles] = useState<Record<string, ProjectSkillFileContent>>({});
  const [loadingFileKey, setLoadingFileKey] = useState<string | null>(null);
  const [fileErrorByKey, setFileErrorByKey] = useState<Record<string, string>>({});

  useEffect(() => {
    setBusy(false);
    setLoadedFiles({});
    setLoadingFileKey(null);
    setFileErrorByKey({});
    scope.invalidateChannel("project-trust");
    scope.invalidateChannel("project-file");
  }, [client, workspaceId, skill.relPath, scope]);

  async function handleInspectFile(file: string) {
    const key = `${skill.dirRelPath}:${file}`;
    const run = scope.beginChannel("project-file");
    if (!run) return;
    setLoadingFileKey(key);
    setFileErrorByKey((prev) => {
      const next = { ...prev };
      delete next[key];
      return next;
    });
    try {
      const res = await run.client.readWorkspaceProjectSkillFile(
        workspaceId,
        skill.dirRelPath,
        file,
      );
      if (!run.isCurrent()) return;
      setLoadedFiles((prev) => ({ ...prev, [key]: res }));
    } catch (e) {
      if (!run.isCurrent()) return;
      const msg = e instanceof Error ? e.message : String(e);
      setFileErrorByKey((prev) => ({ ...prev, [key]: msg }));
    } finally {
      if (run.isCurrent()) setLoadingFileKey(null);
    }
  }

  async function handleTrust() {
    if (busy || !skill.sha256) return;
    const run = scope.beginChannel("project-trust");
    if (!run) return;
    setBusy(true);
    try {
      const res = await run.client.trustWorkspaceProjectSkill(
        workspaceId,
        skill.relPath,
        skill.sha256,
      );
      if (!run.isCurrent()) return;
      if (!res.ok) {
        const msg = `信任项目技能「${skill.name}」失败`;
        showToast(msg, "error");
        onError(msg);
        return;
      }
      if (!res.status?.trusted) {
        const msg = `信任项目技能「${skill.name}」失败，该技能仍处于拦截状态`;
        showToast(msg, "error");
        onError(msg);
        window.dispatchEvent(
          new CustomEvent<ProjectSkillsChangedDetail>("mio:workspace-project-skills-changed", {
            detail: { nodeId: activeNodeId, workspaceId, path: skill.relPath },
          }),
        );
        return;
      }
      const updated: ProjectSkillStatus = res.status;
      const msg = `已信任项目技能：${skill.name}`;
      showToast(msg, "success");
      onChanged(msg, updated);
      window.dispatchEvent(
        new CustomEvent<ProjectSkillsChangedDetail>("mio:workspace-project-skills-changed", {
          detail: {
            source: "skills-section",
            nodeId: activeNodeId,
            workspaceId,
            path: skill.relPath,
            sha256: res.sha256 || skill.sha256,
            status: updated,
          },
        }),
      );
    } catch (e) {
      if (!run.isCurrent()) return;
      const msg = e instanceof Error ? e.message : String(e);
      showToast(msg, "error");
      onError(msg);
      window.dispatchEvent(
        new CustomEvent<ProjectSkillsChangedDetail>("mio:workspace-project-skills-changed", {
          detail: { nodeId: activeNodeId, workspaceId, path: skill.relPath },
        }),
      );
    } finally {
      if (run.isCurrent()) setBusy(false);
    }
  }

  async function handleRevoke() {
    if (busy) return;
    const run = scope.beginChannel("project-trust");
    if (!run) return;
    setBusy(true);
    try {
      const ok = await run.client.revokeWorkspaceProjectSkill(workspaceId, skill.relPath);
      if (!run.isCurrent()) return;
      if (!ok) {
        const msg = `撤销项目技能「${skill.name}」信任失败`;
        showToast(msg, "error");
        onError(msg);
        return;
      }
      const revokedStatus: ProjectSkillStatus = {
        ...skill,
        trusted: false,
        tampered: false,
        trustedSha256: null,
      };
      const msg = `已撤销项目技能信任：${skill.name}`;
      showToast(msg, "success");
      onChanged(msg, revokedStatus);
      window.dispatchEvent(
        new CustomEvent<ProjectSkillsChangedDetail>("mio:workspace-project-skills-changed", {
          detail: {
            source: "skills-section",
            nodeId: activeNodeId,
            workspaceId,
            path: skill.relPath,
            status: revokedStatus,
          },
        }),
      );
    } catch (e) {
      if (!run.isCurrent()) return;
      const msg = e instanceof Error ? e.message : String(e);
      showToast(msg, "error");
      onError(msg);
    } finally {
      if (run.isCurrent()) setBusy(false);
    }
  }

  const statusBadge = skill.trusted ? (
    <Badge tone="success" size="sm">
      已信任
    </Badge>
  ) : skill.tampered ? (
    <Badge tone="danger" size="sm">
      已变更
    </Badge>
  ) : (
    <Badge tone="neutral" size="sm">
      未信任
    </Badge>
  );

  return (
    <CardGroup bodyClassName="flex flex-col gap-3.5">
      <DetailPanelHeader
        leading={
          <AppIcons.Permission
            className={`h-5 w-5 ${
              skill.trusted
                ? "text-[var(--mio-success)]"
                : skill.tampered
                  ? "text-[var(--mio-danger)]"
                  : "text-[var(--mio-flow-wait)]"
            }`}
          />
        }
        title={<span className="font-mono">{skill.name}</span>}
        subtitle={<span className="font-mono">{skill.relPath}</span>}
        actions={
          <div className="flex shrink-0 items-center gap-2">
            {statusBadge}
            {skill.trusted ? (
              <Button size="sm" variant="danger" disabled={busy} onClick={() => void handleRevoke()}>
                {busy ? "撤销中…" : "撤销信任"}
              </Button>
            ) : (
              <Button size="sm" variant="primary" disabled={busy || !skill.sha256} onClick={() => void handleTrust()}>
                {busy ? "信任中…" : "信任此技能"}
              </Button>
            )}
          </div>
        }
      />

      {!skill.sha256 && (
        <div className="rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/40 bg-[var(--mio-danger-soft)]/80 px-3.5 py-2.5 text-mio-sm leading-relaxed text-[var(--mio-danger)]">
          无法校验整包指纹（可能包含符号链接或异常文件），已禁止信任，请先在本地排查。
        </div>
      )}

      {skill.description && (
        <div className="text-mio-base leading-relaxed text-[var(--mio-text)]">
          {skill.description}
        </div>
      )}

      {skill.tampered && (
        <div className="rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/40 bg-[var(--mio-danger-soft)]/80 px-3.5 py-2.5 text-mio-sm leading-relaxed text-[var(--mio-danger)]">
          检测到该技能整包内容（含附属文件）与上次信任指纹不一致，已自动重新拦截。请重新核对下方预览后再决定是否信任。
        </div>
      )}

      <div className="flex flex-col gap-1 rounded-mio-sm border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3 py-2 font-mono text-mio-xs text-[var(--mio-text-muted)]">
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
          <span>工作区：{workspaceName || workspaceId}</span>
          <span>体积：{formatBytes(skill.sizeBytes)}</span>
        </div>
        <div className="break-all">目录：{skill.dirRelPath}</div>
        <div className="break-all">整包 SHA-256：{skill.sha256 || "—"}</div>
        {skill.tampered && skill.trustedSha256 && (
          <div className="break-all text-[var(--mio-danger)]">
            上次信任指纹：{skill.trustedSha256}
          </div>
        )}
      </div>

      {skill.allowedTools.length > 0 && (
        <div className="flex flex-col gap-1.5">
          <span className="text-mio-sm font-medium text-[var(--mio-flow-wait)]">
            按需揭示工具清单（{skill.allowedTools.length}）
          </span>
          <div className="flex flex-wrap gap-1.5">
            {skill.allowedTools.map((tool) => (
              <Badge key={tool} tone="warning" mono>
                {tool}
              </Badge>
            ))}
          </div>
        </div>
      )}

      {skill.auxiliaryFiles.length > 0 && (
        <div className="flex flex-col gap-1.5">
          <span className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
            纳入校验的附属文件（{skill.auxiliaryFiles.length}，点击查看源码）
          </span>
          <div className="flex flex-wrap gap-1.5">
            {skill.auxiliaryFiles.map((file) => {
              const fileKey = `${skill.dirRelPath}:${file}`;
              const isLoading = loadingFileKey === fileKey;
              return (
                <Button
                  key={file}
                  size="sm"
                  variant="secondary"
                  disabled={isLoading}
                  onClick={() => void handleInspectFile(file)}
                >
                  <span className="font-mono">{isLoading ? `${file}…` : file}</span>
                </Button>
              );
            })}
          </div>
          {skill.auxiliaryFiles.map((file) => {
            const fileKey = `${skill.dirRelPath}:${file}`;
            const loaded = loadedFiles[fileKey];
            const err = fileErrorByKey[fileKey];
            if (!loaded && !err) return null;
            return (
              <div
                key={`${fileKey}:view`}
                className="flex flex-col gap-1 rounded-mio-sm border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-3"
              >
                <div className="flex items-center justify-between gap-2 font-mono text-mio-xs text-[var(--mio-text-muted)]">
                  <span className="truncate">{file}</span>
                  {loaded && <span>SHA-256: {loaded.sha256.slice(0, 12)}</span>}
                </div>
                {err ? (
                  <div className="text-mio-xs text-[var(--mio-danger)]">{err}</div>
                ) : (
                  <pre className="mio-scroll-reserved max-h-[32dvh] select-text overflow-y-auto overflow-x-auto whitespace-pre-wrap break-words font-mono text-mio-xs leading-relaxed text-[var(--mio-text)]">
                    {loaded.content || "（空文件）"}
                  </pre>
                )}
              </div>
            );
          })}
        </div>
      )}

      <div className="flex flex-col gap-1.5">
        <div className="flex items-center justify-between gap-2">
          <span className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
            SKILL.md 预览（只读）
          </span>
          {skill.contentTruncated && !loadedFiles[`${skill.dirRelPath}:SKILL.md`] && (
            <Button
              size="sm"
              variant="secondary"
              disabled={loadingFileKey === `${skill.dirRelPath}:SKILL.md`}
              onClick={() => void handleInspectFile("SKILL.md")}
            >
              {loadingFileKey === `${skill.dirRelPath}:SKILL.md`
                ? "加载中…"
                : "查看完整 SKILL.md"}
            </Button>
          )}
        </div>
        {fileErrorByKey[`${skill.dirRelPath}:SKILL.md`] && (
          <div className="text-mio-xs text-[var(--mio-danger)]">
            {fileErrorByKey[`${skill.dirRelPath}:SKILL.md`]}
          </div>
        )}
        <pre className="mio-scroll-reserved max-h-[48dvh] select-text overflow-y-auto overflow-x-auto whitespace-pre-wrap break-words rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/35 p-4 font-mono text-mio-sm leading-relaxed text-[var(--mio-text)]">
          {loadedFiles[`${skill.dirRelPath}:SKILL.md`]?.content ??
            (skill.contentPreview || "（空文件）")}
        </pre>
        {skill.contentTruncated && !loadedFiles[`${skill.dirRelPath}:SKILL.md`] && (
          <div className="text-mio-xs text-[var(--mio-flow-wait)]">
            内容已截断，仅展示前段预览，请点击上方按钮查看完整内容或结合工作区本地文件确认。
          </div>
        )}
      </div>
    </CardGroup>
  );
}
