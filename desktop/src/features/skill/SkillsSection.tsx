import { useEffect, useRef, useState } from "react";
import type { BundledSkill, SkillSummary } from "@/api/configTypes";
import type { UnifiedSkillItem } from "@/api/runtimeTypes";
import {
  AppIcons,
  Badge,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  FieldLabel,
  ListRow,
  MasterDetailLayout,
  StatusBanner,
  TextInput,
} from "@/designsystem";
import { DisconnectedCard, useClientScope, validateSkillName } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { SkillFilesPanel } from "./SkillFilesPanel";

type ActiveSkillSelection =
  | { kind: "custom"; skill: SkillSummary }
  | {
      kind: "bundled";
      skill: BundledSkill;
      content: string;
      status: "loading" | "ready" | "error";
      loadError?: string;
    }
  | { kind: "catalog"; item: UnifiedSkillItem }
  | { kind: "create" }
  | null;

const SOURCE_LABELS: Record<string, { label: string; tone: "accent" | "success" | "neutral" }> = {
  plugin: { label: "插件附带技能", tone: "accent" },
  mcp: { label: "MCP 远端技能", tone: "success" },
};

interface SkillsSectionProps {
  createSignal: number;
}

/**
 * 功能配置 · 技能（独立模块 `features/skill`，主从双栏原位新建/查看内置/多文件编辑，零弹窗）。
 */
export function SkillsSection({ createSignal }: SkillsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("skills", "plugins", "mcp_runtime");
  const [skills, setSkills] = useState<SkillSummary[]>([]);
  const [bundled, setBundled] = useState<BundledSkill[]>([]);
  const [unifiedCatalog, setUnifiedCatalog] = useState<UnifiedSkillItem[]>([]);
  const [selection, setSelection] = useState<ActiveSkillSelection>(null);
  const selectionRef = useRef<ActiveSkillSelection>(null);
  selectionRef.current = selection;
  const pendingPreferCustomRef = useRef<string | null>(null);
  function updateSelection(next: ActiveSkillSelection) {
    selectionRef.current = next;
    setSelection(next);
  }
  const [loadingBundled, setLoadingBundled] = useState(false);
  const [newName, setNewName] = useState("");
  const [nameError, setNameError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<SkillSummary | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const scope = useClientScope(client);

  async function selectBundled(b: BundledSkill, preserveError = false) {
    const run = scope.beginChannel("select");
    if (!run) return;
    pendingPreferCustomRef.current = null;
    if (!preserveError) setError(null);
    setLoadingBundled(true);
    updateSelection({ kind: "bundled", skill: b, content: "", status: "loading" });
    try {
      const content = await run.client.readBundledSkill(b.id);
      run.apply(() => {
        updateSelection({ kind: "bundled", skill: b, content, status: "ready" });
        setLoadingBundled(false);
      });
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      run.apply(() => {
        setLoadingBundled(false);
        updateSelection({ kind: "bundled", skill: b, content: "", status: "error", loadError: msg });
        setError(msg);
      });
    }
  }

  async function reload() {
    const run = scope.beginChannel("load");
    if (!run) return;
    let catalogError: string | null = null;
    let res: Awaited<ReturnType<typeof run.client.listSkills>>;
    let bList: BundledSkill[];
    let catalog: UnifiedSkillItem[];
    try {
      [res, bList, catalog] = await Promise.all([
        run.client.listSkills(),
        run.client.listBundledSkills(),
        run.client.listUnifiedSkillsCatalog().catch((e) => {
          catalogError = `统一技能目录加载失败：${e instanceof Error ? e.message : String(e)}`;
          return [] as UnifiedSkillItem[];
        }),
      ]);
    } catch (e) {
      if (!run.isCurrent()) return;
      pendingPreferCustomRef.current = null;
      throw e;
    }
    if (!run.isCurrent()) return;
    setSkills(res.summaries);
    setBundled(bList);
    setUnifiedCatalog(catalog);
    if (res.errorMessage) {
      setError(res.errorMessage);
    } else if (catalogError) {
      setError(catalogError);
    } else {
      setError(null);
    }
    const extraCatalog = catalog.filter(
      (item) => item.source === "plugin" || item.source === "mcp",
    );
    const targetCustom = pendingPreferCustomRef.current;
    if (targetCustom) {
      pendingPreferCustomRef.current = null;
      scope.invalidateChannel("select");
      setLoadingBundled(false);
      const hit = res.summaries.find((s) => s.name === targetCustom);
      if (hit) {
        updateSelection({ kind: "custom", skill: hit });
        return;
      }
    } else {
      const cur = selectionRef.current;
      if (cur?.kind === "create") return;
      if (cur?.kind === "custom") {
        const hit = res.summaries.find((s) => s.name === cur.skill.name);
        if (hit) {
          updateSelection({ kind: "custom", skill: hit });
          return;
        }
      } else if (cur?.kind === "bundled") {
        if (bList.some((b) => b.id === cur.skill.id)) return;
      } else if (cur?.kind === "catalog") {
        const hit = extraCatalog.find((item) => item.uri === cur.item.uri);
        if (hit) {
          updateSelection({ kind: "catalog", item: hit });
          return;
        }
      }
    }
    scope.invalidateChannel("select");
    setLoadingBundled(false);
    if (res.summaries.length > 0) {
      updateSelection({ kind: "custom", skill: res.summaries[0] });
    } else if (bList.length > 0) {
      await selectBundled(bList[0], Boolean(res.errorMessage || catalogError));
    } else if (extraCatalog.length > 0) {
      updateSelection({ kind: "catalog", item: extraCatalog[0] });
    } else {
      updateSelection(null);
    }
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("select");
    pendingPreferCustomRef.current = null;
    setLoadingBundled(false);
    setSkills([]);
    setBundled([]);
    setUnifiedCatalog([]);
    updateSelection(null);
    setNewName("");
    setNameError(null);
    setCreating(false);
    setDeleteTarget(null);
    setNotice(null);
    setError(null);
    const run = scope.begin();
    if (!run) return;
    reload().catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [client]);

  useEffect(() => {
    if (scopeRev === 0) return;
    const run = scope.begin();
    if (!run) return;
    reload().catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      scope.invalidateChannel("select");
      pendingPreferCustomRef.current = null;
      setLoadingBundled(false);
      setNewName("");
      setNameError(null);
      updateSelection({ kind: "create" });
      setNotice(null);
      setError(null);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, scope]);

  if (!client) return <DisconnectedCard />;

  const pluginSkills = unifiedCatalog.filter((x) => x.source === "plugin");
  const mcpSkills = unifiedCatalog.filter((x) => x.source === "mcp");
  const totalSkillCount =
    skills.length +
    bundled.length +
    pluginSkills.length +
    mcpSkills.length;

  async function handleCreate() {
    if (creating) return;
    const run = scope.begin();
    if (!run) return;
    const validationErr = validateSkillName(newName);
    if (validationErr) {
      setNameError(validationErr);
      setError(validationErr);
      setNotice(null);
      return;
    }
    const name = newName.trim();
    setCreating(true);
    setNameError(null);
    setError(null);
    setNotice(null);
    try {
      const ok = await run.client.createSkill(name);
      if (!run.isCurrent()) return;
      if (!ok) {
        const msg = "创建失败：技能名称可能已存在或格式无效";
        setNameError(msg);
        setError(msg);
        return;
      }
      setNewName("");
      setNameError(null);
      pendingPreferCustomRef.current = name;
      await reload();
      run.apply(() => setNotice(`已新建技能：${name}`));
    } catch (e) {
      run.apply(() => {
        const msg = e instanceof Error ? e.message : String(e);
        setNameError(msg);
        setError(msg);
      });
    } finally {
      run.apply(() => setCreating(false));
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      <MasterDetailLayout
        listTitle={`统一技能目录（${totalSkillCount}）`}
        emptyIcon="Skill"
        listEmpty={totalSkillCount === 0}
        detailPending={loadingBundled}
        listContent={
          <div className="flex flex-col gap-2">
            {skills.length > 0 && (
              <div className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
                  自定义技能（{skills.length}）
                </div>
                {skills.map((s) => (
                  <ListRow
                    key={s.name}
                    appearance="grouped"
                    active={selection?.kind === "custom" && selection.skill.name === s.name}
                    onClick={() => {
                      scope.invalidateChannel("select");
                      pendingPreferCustomRef.current = null;
                      setLoadingBundled(false);
                      setError(null);
                      setNotice(null);
                      updateSelection({ kind: "custom", skill: s });
                    }}
                    leading={<AppIcons.Skill className="h-4 w-4 text-[var(--mio-accent)]" />}
                    title={<span className="font-mono">{s.name}</span>}
                    subtitle={s.description || undefined}
                  />
                ))}
              </div>
            )}
            {pluginSkills.length > 0 && (
              <div className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
                  插件附带技能（{pluginSkills.length}）
                </div>
                {pluginSkills.map((item) => (
                  <ListRow
                    key={item.uri}
                    appearance="grouped"
                    active={selection?.kind === "catalog" && selection.item.uri === item.uri}
                    onClick={() => {
                      scope.invalidateChannel("select");
                      pendingPreferCustomRef.current = null;
                      setLoadingBundled(false);
                      setError(null);
                      setNotice(null);
                      updateSelection({ kind: "catalog", item });
                    }}
                    leading={<AppIcons.Layers className="h-4 w-4 text-[var(--mio-accent)]" />}
                    title={<span className="font-mono">{item.name}</span>}
                    badge={item.groupOrServer ? <Badge tone="accent">{item.groupOrServer}</Badge> : undefined}
                    subtitle={item.description || undefined}
                  />
                ))}
              </div>
            )}
            {mcpSkills.length > 0 && (
              <div className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
                  MCP 远端技能（{mcpSkills.length}）
                </div>
                {mcpSkills.map((item) => (
                  <ListRow
                    key={item.uri}
                    appearance="grouped"
                    active={selection?.kind === "catalog" && selection.item.uri === item.uri}
                    onClick={() => {
                      scope.invalidateChannel("select");
                      pendingPreferCustomRef.current = null;
                      setLoadingBundled(false);
                      setError(null);
                      setNotice(null);
                      updateSelection({ kind: "catalog", item });
                    }}
                    leading={<AppIcons.Plugin className="h-4 w-4 text-[var(--mio-success)]" />}
                    title={<span className="font-mono">{item.name}</span>}
                    badge={item.groupOrServer ? <Badge tone="success">{item.groupOrServer}</Badge> : undefined}
                    subtitle={item.description || undefined}
                  />
                ))}
              </div>
            )}
            {bundled.length > 0 && (
              <div className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
                  内置技能（{bundled.length}）
                </div>
                {bundled.map((b) => (
                  <ListRow
                    key={b.id}
                    appearance="grouped"
                    active={selection?.kind === "bundled" && selection.skill.id === b.id}
                    onClick={() => void selectBundled(b)}
                    leading={<AppIcons.Skill className="h-4 w-4 text-[var(--mio-text-muted)]" />}
                    title={b.name}
                    subtitle={b.description || undefined}
                  />
                ))}
              </div>
            )}
          </div>
        }
        detailContent={
          selection?.kind === "create" ? (
            <CardGroup bodyClassName="flex flex-col gap-4">
              <DetailPanelHeader
                leading={<AppIcons.Skill className="h-5 w-5 text-[var(--mio-accent)]" />}
                title="新建自定义技能"
                subtitle="创建后自动生成 SKILL.md 并可在右侧管理附属脚本与文档"
              />
              <FieldLabel label="技能名称（kebab-case）" error={nameError}>
                <TextInput
                  autoFocus
                  value={newName}
                  invalid={Boolean(nameError)}
                  onChange={(e) => {
                    setNewName(e.target.value);
                    if (nameError) setNameError(null);
                  }}
                  onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
                  placeholder="如：sql-audit"
                  mono
                />
              </FieldLabel>
              <div className="flex justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                <Button
                  onClick={() => {
                    const run = scope.begin();
                    if (!run) return;
                    pendingPreferCustomRef.current = null;
                    updateSelection(null);
                    setNameError(null);
                    setError(null);
                    setNotice(null);
                    void reload().catch((e) => {
                      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
                    });
                  }}
                  variant="secondary"
                >
                  取消
                </Button>
                <Button
                  disabled={creating || !newName.trim()}
                  onClick={() => void handleCreate()}
                  variant="primary"
                >
                  {creating ? "创建中…" : "创建技能"}
                </Button>
              </div>
            </CardGroup>
          ) : selection?.kind === "custom" ? (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Skill className="h-5 w-5 text-[var(--mio-accent)]" />}
                title={<span className="font-mono">{selection.skill.name}</span>}
                subtitle={selection.skill.description || "自定义技能目录"}
                actions={
                  <Button
                    onClick={() => setDeleteTarget(selection.skill)}
                    variant="danger"
                  >
                    删除技能
                  </Button>
                }
              />
              <SkillFilesPanel
                skillName={selection.skill.name}
                onSaved={(msg) => {
                  setError(null);
                  setNotice(msg);
                }}
              />
            </CardGroup>
          ) : selection?.kind === "bundled" ? (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Skill className="h-5 w-5 text-[var(--mio-text-muted)]" />}
                title={`内置技能 · ${selection.skill.name}`}
                subtitle={selection.skill.description || "系统只读内置技能"}
              />
              {selection.status === "loading" ? (
                <div className="flex min-h-[160px] items-center justify-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
                  <AppIcons.Loading className="h-4 w-4 animate-spin text-[var(--mio-accent)]" />
                  <span>加载内置技能内容中…</span>
                </div>
              ) : selection.status === "error" ? (
                <div className="flex flex-wrap items-center justify-between gap-2 rounded-mio-md border border-[var(--mio-danger)]/30 bg-[var(--mio-danger-soft)]/70 px-3.5 py-3 text-mio-sm text-[var(--mio-danger)]">
                  <span className="min-w-0 flex-1 break-words">
                    {selection.loadError || "加载内置技能失败"}
                  </span>
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={() => void selectBundled(selection.skill)}
                  >
                    重试
                  </Button>
                </div>
              ) : (
                <pre className="mio-scroll-reserved max-h-[56dvh] select-text whitespace-pre-wrap rounded-mio-md border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/35 p-4 font-mono text-mio-sm leading-relaxed text-[var(--mio-text)]">
                  {selection.content || "暂无"}
                </pre>
              )}
            </CardGroup>
          ) : selection?.kind === "catalog" ? (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Skill className="h-5 w-5 text-[var(--mio-accent)]" />}
                title={<span className="font-mono">{selection.item.name}</span>}
                subtitle={<span className="font-mono">{selection.item.uri}</span>}
                actions={
                  <Badge
                    tone={SOURCE_LABELS[selection.item.source]?.tone ?? "neutral"}
                    size="sm"
                  >
                    {SOURCE_LABELS[selection.item.source]?.label ?? selection.item.source}
                  </Badge>
                }
              />
              {selection.item.description && (
                <div className="text-mio-base leading-relaxed text-[var(--mio-text)]">
                  {selection.item.description}
                </div>
              )}
              {selection.item.groupOrServer && (
                <div className="flex items-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
                  <span>归属来源：</span>
                  <Badge tone="neutral" mono>
                    {selection.item.groupOrServer}
                  </Badge>
                </div>
              )}
              {(selection.item.toolNames?.length ?? 0) > 0 && (
                <div className="flex flex-col gap-1.5">
                  <span className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
                    按需揭示工具清单（{selection.item.toolNames!.length}）
                  </span>
                  <div className="flex flex-wrap gap-1.5">
                    {selection.item.toolNames!.map((tool) => (
                      <Badge key={tool} tone="outline" mono>
                        {tool}
                      </Badge>
                    ))}
                  </div>
                </div>
              )}
              <div className="rounded-mio-sm border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5 py-2.5 text-mio-sm text-[var(--mio-text-muted)]">
                模型在对话中可通过 <span className="font-mono text-[var(--mio-text)]">skill</span>{" "}
                工具按 URI <span className="font-mono text-[var(--mio-text)]">{selection.item.uri}</span>{" "}
                渐进式加载完整正文并自动揭示关联工具，避免平时占用上下文 Token。
              </div>
            </CardGroup>
          ) : null
        }
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除自定义技能？"
        description={
          deleteTarget
            ? `确定删除技能「${deleteTarget.name}」及其全部脚本与说明文件？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!deleteTarget) return;
          const run = scope.begin();
          if (!run) return;
          const name = deleteTarget.name;
          setError(null);
          setNotice(null);
          try {
            const ok = await run.client.deleteSkill(name);
            if (!run.isCurrent()) return;
            if (!ok) throw new Error(`删除技能「${name}」失败`);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeleteTarget(null);
          pendingPreferCustomRef.current = null;
          if (selectionRef.current?.kind === "custom" && selectionRef.current.skill.name === name) {
            updateSelection(null);
          }
          setNotice(`已删除技能：${name}`);
          void reload().catch((err) => {
            run.apply(() => setError(err instanceof Error ? err.message : String(err)));
          });
        }}
      />
    </div>
  );
}
