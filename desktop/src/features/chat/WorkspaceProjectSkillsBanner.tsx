import { memo, useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { ProjectSkillFileContent, ProjectSkillStatus } from "@/api/runtimeTypes";
import {
  AppIcons,
  Badge,
  Button,
  IconButton,
  ModalDialog,
  showToast,
  Surface,
  Z_CLASS,
} from "@/designsystem";
import { formatBytes, useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

interface ProjectSkillsChangedDetail {
  nodeId?: string;
  workspaceId?: string;
  path?: string;
  sha256?: string;
  status?: ProjectSkillStatus | null;
  skills?: ProjectSkillStatus[];
}

interface WorkspaceProjectSkillsBannerProps {
  workspaceId: string | null;
  inline?: boolean;
  topOffsetClass?: string;
}

/**
 * 工作区项目技能（`.mio/skills/`、`.agents/skills/` 等）零信任门审核条与审核弹窗：
 * - 无项目技能或全部已按整包 SHA-256 信任时完全隐身，零高度、零视觉干扰；
 * - 发现未信任或内容已变更的项目技能时展示提醒，引导用户逐项核对工具权限、附属文件与 SKILL.md 预览后再放行。
 */
export const WorkspaceProjectSkillsBanner = memo(function WorkspaceProjectSkillsBanner({
  workspaceId,
  inline = false,
  topOffsetClass = "top-[calc(var(--mio-top-bar-inset)+var(--mio-space-compact))]",
}: WorkspaceProjectSkillsBannerProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const scope = useClientScope(client);
  const scopeRev = useScopeRevision("workspace", "skills");
  const [skills, setSkills] = useState<ProjectSkillStatus[]>([]);
  const skillsRef = useRef<ProjectSkillStatus[]>([]);
  const [reviewOpen, setReviewOpen] = useState(false);
  const [busyPath, setBusyPath] = useState<string | null>(null);
  const [dismissedKey, setDismissedKey] = useState<string | null>(null);
  const [loadedFiles, setLoadedFiles] = useState<Record<string, ProjectSkillFileContent>>({});
  const [loadingFileKey, setLoadingFileKey] = useState<string | null>(null);
  const [fileErrorByKey, setFileErrorByKey] = useState<Record<string, string>>({});

  const commitSkills = useCallback((next: ProjectSkillStatus[]) => {
    skillsRef.current = next;
    setSkills(next);
  }, []);

  useEffect(() => {
    commitSkills([]);
    setReviewOpen(false);
    setDismissedKey(null);
    setBusyPath(null);
    setLoadedFiles({});
    setLoadingFileKey(null);
    setFileErrorByKey({});
    scope.invalidateChannel("project-skills");
    scope.invalidateChannel("trust");
    scope.invalidateChannel("skill-file");
  }, [client, workspaceId, scope, commitSkills]);

  const loadSkills = useCallback(async () => {
    if (!workspaceId) {
      scope.invalidateChannel("project-skills");
      commitSkills([]);
      return;
    }
    const run = scope.beginChannel("project-skills");
    if (!run) {
      commitSkills([]);
      return;
    }
    try {
      const next = await run.client.getWorkspaceProjectSkills(workspaceId);
      run.apply(() => commitSkills(Array.isArray(next) ? next : []));
    } catch {
      run.apply(() => commitSkills([]));
    }
  }, [scope, workspaceId, commitSkills]);

  useEffect(() => {
    void loadSkills();
  }, [client, loadSkills, scopeRev]);

  useEffect(() => {
    const onChanged = (ev: Event) => {
      const detail = (ev as CustomEvent<ProjectSkillsChangedDetail>).detail;
      if (detail?.nodeId && detail.nodeId !== activeNodeId) return;
      if (detail?.workspaceId && detail.workspaceId !== workspaceId) return;
      setDismissedKey(null);
      if (Array.isArray(detail?.skills)) {
        scope.invalidateChannel("project-skills");
        commitSkills(detail.skills);
      } else if (detail?.status) {
        const updated = detail.status;
        if (skillsRef.current.some((item) => item.relPath === updated.relPath)) {
          scope.invalidateChannel("project-skills");
          const next = skillsRef.current.map((item) =>
            item.relPath === updated.relPath ? updated : item,
          );
          commitSkills(next);
        } else {
          void loadSkills();
        }
      } else {
        void loadSkills();
      }
    };
    window.addEventListener("mio:workspace-project-skills-changed", onChanged);
    return () => window.removeEventListener("mio:workspace-project-skills-changed", onChanged);
  }, [activeNodeId, commitSkills, loadSkills, scope, workspaceId]);

  const untrusted = useMemo(() => skills.filter((s) => !s.trusted), [skills]);
  const tamperedCount = useMemo(
    () => untrusted.filter((s) => s.tampered).length,
    [untrusted],
  );
  const fingerprintKey = useMemo(
    () =>
      untrusted
        .map((s) => `${s.dirRelPath}:${s.sha256}:${s.tampered ? "1" : "0"}`)
        .sort()
        .join("|"),
    [untrusted],
  );

  useEffect(() => {
    if (reviewOpen && untrusted.length === 0) {
      setReviewOpen(false);
    }
  }, [reviewOpen, untrusted.length]);

  if (untrusted.length === 0) return null;
  if (dismissedKey === fingerprintKey && !reviewOpen) return null;

  async function handleInspectFile(skill: ProjectSkillStatus, file: string) {
    if (!workspaceId) return;
    const key = `${skill.dirRelPath}:${file}`;
    const run = scope.beginChannel("skill-file");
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

  async function handleTrust(skill: ProjectSkillStatus) {
    if (!workspaceId || busyPath !== null || !skill.sha256) return;
    const run = scope.beginChannel("trust");
    if (!run) return;
    setBusyPath(skill.relPath);
    try {
      const res = await run.client.trustWorkspaceProjectSkill(
        workspaceId,
        skill.relPath,
        skill.sha256,
      );
      if (!run.isCurrent()) return;
      if (!res.ok) {
        showToast(`信任项目技能「${skill.name}」失败`, "error");
        return;
      }
      if (!res.status?.trusted) {
        showToast(`信任项目技能「${skill.name}」失败，该技能仍处于拦截状态`, "error");
        void loadSkills();
        return;
      }
      const updated: ProjectSkillStatus = res.status;
      scope.invalidateChannel("project-skills");
      commitSkills(
        skillsRef.current.map((item) => (item.relPath === skill.relPath ? updated : item)),
      );
      window.dispatchEvent(
        new CustomEvent<ProjectSkillsChangedDetail>("mio:workspace-project-skills-changed", {
          detail: {
            nodeId: activeNodeId,
            workspaceId,
            path: skill.relPath,
            sha256: res.sha256 || skill.sha256,
            status: updated,
          },
        }),
      );
      showToast(`已信任项目技能「${skill.name}」`, "success");
    } catch (e) {
      if (!run.isCurrent()) return;
      showToast(e instanceof Error ? e.message : String(e), "error");
      void loadSkills();
    } finally {
      if (run.isCurrent()) setBusyPath(null);
    }
  }

  const positionCls = inline
    ? "pointer-events-auto flex w-full"
    : `pointer-events-auto absolute left-1/2 ${Z_CLASS.floating} flex w-[calc(100%-32px)] max-w-[var(--mio-chat-column)] -translate-x-1/2 ${topOffsetClass}`;

  return (
    <>
      <Surface
        slot="dialogSurface"
        opaque
        className={`${positionCls} items-center justify-between gap-2.5 rounded-mio-lg px-3.5 py-2 text-mio-sm ${
          tamperedCount > 0
            ? "border-[var(--mio-danger)]/45 text-[var(--mio-danger)]"
            : "border-[var(--mio-flow-wait)]/45 text-[var(--mio-text)]"
        }`}
      >
        <div className="flex min-w-0 items-center gap-2">
          <AppIcons.Skill
            className={`h-4 w-4 shrink-0 ${
              tamperedCount > 0 ? "text-[var(--mio-danger)]" : "text-[var(--mio-flow-wait)]"
            }`}
          />
          <span className="truncate font-medium">
            {tamperedCount > 0
              ? `检测到 ${untrusted.length} 项未信任的项目技能（其中 ${tamperedCount} 项内容已变更），默认已拦截`
              : `检测到 ${untrusted.length} 项未信任的项目技能，默认已拦截`}
          </span>
        </div>

        <div className="flex shrink-0 items-center gap-1.5">
          <Button
            size="sm"
            variant={tamperedCount > 0 ? "danger" : "primary"}
            onClick={() => setReviewOpen(true)}
          >
            查看并审核
          </Button>
          <IconButton
            label="暂不提示"
            size="sm"
            onClick={() => setDismissedKey(fingerprintKey)}
          >
            <AppIcons.Close className="h-3.5 w-3.5" />
          </IconButton>
        </div>
      </Surface>

      <ModalDialog
        open={reviewOpen}
        onClose={() => busyPath === null && setReviewOpen(false)}
        maxWidthClass="max-w-[var(--mio-dialog-w-lg)]"
      >
        <div className="flex h-[52px] shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/70 px-5">
          <div className="flex items-center gap-2">
            <AppIcons.Permission className="h-4 w-4 text-[var(--mio-accent)]" />
            <span className="text-mio-md font-semibold">
              审核项目技能（{untrusted.length}）
            </span>
          </div>
          <IconButton
            label="关闭"
            size="sm"
            onClick={() => busyPath === null && setReviewOpen(false)}
          >
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>

        <div className="mio-scroll-hidden flex min-h-0 flex-1 flex-col gap-3.5 overflow-y-auto p-5 text-mio-sm">
          <div
            className={`rounded-mio-md border-mio-hairline px-3.5 py-2.5 leading-relaxed ${
              tamperedCount > 0
                ? "border-[var(--mio-danger)]/40 bg-[var(--mio-danger-soft)]/80 text-[var(--mio-danger)]"
                : "border-[var(--mio-flow-wait)]/40 bg-[var(--mio-flow-wait)]/10 text-[var(--mio-text)]"
            }`}
          >
            {tamperedCount > 0
              ? "警告：部分项目技能的整包 SHA-256 指纹与上次信任记录不一致。请核对 SKILL.md 正文、附属文件及揭示工具权限，确认安全后再放行。"
              : "零信任默认拦截：项目目录中包含未信任技能。信任后将锁定当前整包指纹（含附属文件），模型可在对话中按需加载其指令与声明工具。"}
          </div>

          {untrusted.map((skill) => {
            const isBusy = busyPath === skill.relPath;
            const hashMissing = !skill.sha256;
            return (
              <div
                key={skill.relPath}
                className="flex flex-col gap-2.5 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3.5"
              >
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div className="flex min-w-0 flex-1 flex-col gap-1">
                    <div className="flex flex-wrap items-center gap-1.5">
                      <span className="font-mono text-mio-base font-semibold text-[var(--mio-text)]">
                        {skill.name}
                      </span>
                      <Badge tone={skill.tampered ? "danger" : "warning"}>
                        {skill.tampered ? "内容已变更" : "未信任"}
                      </Badge>
                      <Badge tone="outline" mono>
                        {formatBytes(skill.sizeBytes)}
                      </Badge>
                    </div>
                    <div className="break-all font-mono text-mio-xs text-[var(--mio-text-muted)]">
                      {skill.relPath}
                    </div>
                    {skill.dirRelPath && (
                      <div className="break-all font-mono text-mio-2xs text-[var(--mio-text-muted)]">
                        技能目录：{skill.dirRelPath}
                      </div>
                    )}
                  </div>
                  <Button
                    size="sm"
                    variant={skill.tampered ? "danger" : "primary"}
                    disabled={busyPath !== null || hashMissing}
                    onClick={() => void handleTrust(skill)}
                  >
                    {isBusy ? "信任中…" : "信任此技能"}
                  </Button>
                </div>

                {hashMissing && (
                  <div className="text-mio-2xs text-[var(--mio-danger)]">
                    无法校验整包指纹（可能包含符号链接或异常文件），已禁止信任，请先在本地排查。
                  </div>
                )}

                {skill.description && (
                  <div className="text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
                    {skill.description}
                  </div>
                )}

                <div className="flex flex-col gap-1 rounded-mio-sm border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3 py-2 font-mono text-mio-xs text-[var(--mio-text-muted)]">
                  <div className="break-all">整包 SHA-256：{skill.sha256 || "—"}</div>
                  {skill.tampered && skill.trustedSha256 && (
                    <div className="break-all text-[var(--mio-danger)]">
                      上次信任指纹：{skill.trustedSha256}
                    </div>
                  )}
                </div>

                {skill.allowedTools.length > 0 && (
                  <div className="flex flex-col gap-1">
                    <span className="text-mio-xs font-medium text-[var(--mio-flow-wait)]">
                      将揭示工具权限（{skill.allowedTools.length}）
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
                    <span className="text-mio-xs font-medium text-[var(--mio-text-muted)]">
                      纳入哈希校验的附属文件（{skill.auxiliaryFiles.length}，点击查看源码）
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
                            onClick={() => void handleInspectFile(skill, file)}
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
                          className="flex flex-col gap-1 rounded-mio-sm border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-2.5"
                        >
                          <div className="flex items-center justify-between gap-2 font-mono text-mio-2xs text-[var(--mio-text-muted)]">
                            <span className="truncate">{file}</span>
                            {loaded && <span>SHA-256: {loaded.sha256.slice(0, 12)}</span>}
                          </div>
                          {err ? (
                            <div className="text-mio-2xs text-[var(--mio-danger)]">{err}</div>
                          ) : (
                            <pre className="mio-scroll-hidden max-h-[24dvh] overflow-y-auto overflow-x-auto whitespace-pre-wrap break-words font-mono text-mio-xs leading-relaxed text-[var(--mio-text)]">
                              {loaded.content || "（空文件）"}
                            </pre>
                          )}
                        </div>
                      );
                    })}
                  </div>
                )}

                <div className="flex flex-col gap-1">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-mio-xs font-medium text-[var(--mio-text-muted)]">
                      SKILL.md 预览（只读）
                    </span>
                    {skill.contentTruncated && !loadedFiles[`${skill.dirRelPath}:SKILL.md`] && (
                      <Button
                        size="sm"
                        variant="secondary"
                        disabled={loadingFileKey === `${skill.dirRelPath}:SKILL.md`}
                        onClick={() => void handleInspectFile(skill, "SKILL.md")}
                      >
                        {loadingFileKey === `${skill.dirRelPath}:SKILL.md`
                          ? "加载中…"
                          : "查看完整 SKILL.md"}
                      </Button>
                    )}
                  </div>
                  {fileErrorByKey[`${skill.dirRelPath}:SKILL.md`] && (
                    <span className="text-mio-2xs text-[var(--mio-danger)]">
                      {fileErrorByKey[`${skill.dirRelPath}:SKILL.md`]}
                    </span>
                  )}
                  <pre className="mio-scroll-hidden max-h-[32dvh] overflow-y-auto overflow-x-auto whitespace-pre-wrap break-words rounded-mio-sm border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3 py-2 font-mono text-mio-xs leading-relaxed text-[var(--mio-text)]">
                    {loadedFiles[`${skill.dirRelPath}:SKILL.md`]?.content ??
                      (skill.contentPreview || "（空文件）")}
                  </pre>
                  {skill.contentTruncated && !loadedFiles[`${skill.dirRelPath}:SKILL.md`] && (
                    <span className="text-mio-2xs text-[var(--mio-flow-wait)]">
                      内容已截断，仅展示前段预览，请点击上方按钮查看完整内容或结合本地文件确认。
                    </span>
                  )}
                </div>
              </div>
            );
          })}
        </div>

        <div className="flex shrink-0 items-center justify-end gap-2 border-t-mio-hairline border-[var(--mio-border)]/70 px-5 py-3.5">
          <Button disabled={busyPath !== null} variant="secondary" onClick={() => setReviewOpen(false)}>
            保持拦截
          </Button>
        </div>
      </ModalDialog>
    </>
  );
});
