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
import { DisconnectedCard, validateSkillName } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { SkillFilesPanel } from "./SkillFilesPanel";

type ActiveSkillSelection =
  | { kind: "custom"; skill: SkillSummary }
  | { kind: "bundled"; skill: BundledSkill; content: string }
  | { kind: "catalog"; item: UnifiedSkillItem }
  | { kind: "create" }
  | null;

const SOURCE_LABELS: Record<string, { label: string; tone: "accent" | "success" | "neutral" }> = {
  plugin: { label: "插件附带技能", tone: "accent" },
  mcp: { label: "MCP 远端技能", tone: "success" },
  builtin: { label: "内置工具组技能", tone: "neutral" },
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
  const [newName, setNewName] = useState("");
  const [nameError, setNameError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<SkillSummary | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const clientRef = useRef(client);
  clientRef.current = client;
  const loadSeqRef = useRef(0);

  async function selectBundled(b: BundledSkill) {
    if (!client) return;
    const reqClient = client;
    try {
      const content = await reqClient.readBundledSkill(b.id);
      if (clientRef.current !== reqClient) return;
      setSelection({ kind: "bundled", skill: b, content });
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function reload(preferCustomName?: string | null) {
    if (!client) return;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    const [res, bList, catalog] = await Promise.all([
      reqClient.listSkills(),
      reqClient.listBundledSkills(),
      reqClient.listUnifiedSkillsCatalog().catch(() => [] as UnifiedSkillItem[]),
    ]);
    if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
    setSkills(res.summaries);
    setBundled(bList);
    setUnifiedCatalog(catalog);
    if (res.errorMessage) setError(res.errorMessage);
    if (preferCustomName) {
      const hit = res.summaries.find((s) => s.name === preferCustomName);
      if (hit) {
        setSelection({ kind: "custom", skill: hit });
        return;
      }
    }
    const extraCatalog = catalog.filter((item) => item.source !== "local");
    if (res.summaries.length > 0) {
      setSelection({ kind: "custom", skill: res.summaries[0] });
    } else if (bList.length > 0) {
      await selectBundled(bList[0]);
    } else if (extraCatalog.length > 0) {
      setSelection({ kind: "catalog", item: extraCatalog[0] });
    } else {
      setSelection(null);
    }
  }

  useEffect(() => {
    loadSeqRef.current += 1;
    setSkills([]);
    setBundled([]);
    setUnifiedCatalog([]);
    setSelection(null);
    setNewName("");
    setNameError(null);
    setCreating(false);
    setDeleteTarget(null);
    setNotice(null);
    setError(null);
    if (!client) return;
    const reqClient = client;
    reload(null).catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    const reqClient = client;
    reload().catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNewName("");
      setNameError(null);
      setSelection({ kind: "create" });
      setNotice(null);
      setError(null);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  const pluginSkills = unifiedCatalog.filter((x) => x.source === "plugin");
  const mcpSkills = unifiedCatalog.filter((x) => x.source === "mcp");
  const builtinGroupSkills = unifiedCatalog.filter((x) => x.source === "builtin");
  const totalSkillCount =
    skills.length +
    bundled.length +
    pluginSkills.length +
    mcpSkills.length +
    builtinGroupSkills.length;

  async function handleCreate() {
    if (!client || creating) return;
    const validationErr = validateSkillName(newName);
    if (validationErr) {
      setNameError(validationErr);
      setError(validationErr);
      setNotice(null);
      return;
    }
    const reqClient = client;
    const name = newName.trim();
    setCreating(true);
    setNameError(null);
    setError(null);
    setNotice(null);
    try {
      const ok = await reqClient.createSkill(name);
      if (clientRef.current !== reqClient) return;
      if (!ok) {
        const msg = "创建失败：技能名称可能已存在或格式无效";
        setNameError(msg);
        setError(msg);
        return;
      }
      setNewName("");
      setNameError(null);
      await reload(name);
      if (clientRef.current === reqClient) setNotice(`已新建技能：${name}`);
    } catch (e) {
      if (clientRef.current === reqClient) {
        const msg = e instanceof Error ? e.message : String(e);
        setNameError(msg);
        setError(msg);
      }
    } finally {
      if (clientRef.current === reqClient) setCreating(false);
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        listTitle={`统一技能目录（${totalSkillCount}）`}
        emptyIcon="Skill"
        listEmpty={totalSkillCount === 0}
        listContent={
          <div className="flex flex-col gap-2">
            {skills.length > 0 && (
              <div className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-[11px] font-medium text-[var(--mio-text-muted)]">
                  自定义技能（{skills.length}）
                </div>
                {skills.map((s) => (
                  <ListRow
                    key={s.name}
                    appearance="grouped"
                    active={selection?.kind === "custom" && selection.skill.name === s.name}
                    onClick={() => setSelection({ kind: "custom", skill: s })}
                    leading={<AppIcons.Skill className="h-4 w-4 text-[var(--mio-accent)]" />}
                    title={<span className="font-mono">{s.name}</span>}
                    subtitle={s.description || undefined}
                  />
                ))}
              </div>
            )}
            {pluginSkills.length > 0 && (
              <div className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-[11px] font-medium text-[var(--mio-text-muted)]">
                  插件附带技能（{pluginSkills.length}）
                </div>
                {pluginSkills.map((item) => (
                  <ListRow
                    key={item.uri}
                    appearance="grouped"
                    active={selection?.kind === "catalog" && selection.item.uri === item.uri}
                    onClick={() => setSelection({ kind: "catalog", item })}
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
                <div className="px-2.5 pb-0.5 pt-1 text-[11px] font-medium text-[var(--mio-text-muted)]">
                  MCP 远端技能（{mcpSkills.length}）
                </div>
                {mcpSkills.map((item) => (
                  <ListRow
                    key={item.uri}
                    appearance="grouped"
                    active={selection?.kind === "catalog" && selection.item.uri === item.uri}
                    onClick={() => setSelection({ kind: "catalog", item })}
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
                <div className="px-2.5 pb-0.5 pt-1 text-[11px] font-medium text-[var(--mio-text-muted)]">
                  内置说明书（{bundled.length}）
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
            {builtinGroupSkills.length > 0 && (
              <div className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-[11px] font-medium text-[var(--mio-text-muted)]">
                  内置工具组技能（{builtinGroupSkills.length}）
                </div>
                {builtinGroupSkills.map((item) => (
                  <ListRow
                    key={item.uri}
                    appearance="grouped"
                    active={selection?.kind === "catalog" && selection.item.uri === item.uri}
                    onClick={() => setSelection({ kind: "catalog", item })}
                    leading={<AppIcons.Tool className="h-4 w-4 text-[var(--mio-text-muted)]" />}
                    title={<span className="font-mono">{item.name}</span>}
                    subtitle={item.description || undefined}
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
                    setNameError(null);
                    setError(null);
                    setNotice(null);
                    void reload(null).catch((e) =>
                      setError(e instanceof Error ? e.message : String(e)),
                    );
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
              <pre className="mio-scroll-reserved max-h-[460px] select-text whitespace-pre-wrap rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/35 p-4 font-mono text-[12px] leading-relaxed text-[var(--mio-text)]">
                {selection.content || "（空内容）"}
              </pre>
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
                <div className="text-[13px] leading-relaxed text-[var(--mio-text)]">
                  {selection.item.description}
                </div>
              )}
              {selection.item.groupOrServer && (
                <div className="flex items-center gap-2 text-[12px] text-[var(--mio-text-muted)]">
                  <span>归属来源：</span>
                  <Badge tone="neutral" mono>
                    {selection.item.groupOrServer}
                  </Badge>
                </div>
              )}
              {(selection.item.toolNames?.length ?? 0) > 0 && (
                <div className="flex flex-col gap-1.5">
                  <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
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
              <div className="rounded-[10px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5 py-2.5 text-[12px] text-[var(--mio-text-muted)]">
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
          if (!client || !deleteTarget) return;
          const reqClient = client;
          const name = deleteTarget.name;
          setError(null);
          setNotice(null);
          try {
            await reqClient.deleteSkill(name);
          } catch (e) {
            if (clientRef.current !== reqClient) return;
            throw e;
          }
          if (clientRef.current !== reqClient) return;
          setDeleteTarget(null);
          if (selection?.kind === "custom" && selection.skill.name === name) {
            setSelection(null);
          }
          setNotice(`已删除技能：${name}`);
          await reload(null).catch((err) => {
            if (clientRef.current === reqClient) {
              setError(err instanceof Error ? err.message : String(err));
            }
          });
        }}
      />
    </div>
  );
}
