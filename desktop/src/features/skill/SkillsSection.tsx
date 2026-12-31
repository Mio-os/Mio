import { useEffect, useRef, useState } from "react";
import type { BundledSkill, SkillSummary } from "@/api/configTypes";
import type { ProjectSkillStatus, UnifiedSkillItem } from "@/api/runtimeTypes";
import type { Workspace } from "@/api/types";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  FieldLabel,
  MasterDetailLayout,
  StatusBanner,
  TextInput,
} from "@/designsystem";
import { DisconnectedCard, useClientScope, validateSkillName } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import {
  ProjectSkillDetailPanel,
  ProjectSkillsListGroup,
  resolveProjectWorkspaceId,
} from "./ProjectSkillDetailPanel";
import { BundledSkillDetailCard, CatalogSkillDetailCard } from "./ReadonlySkillDetailCard";
import { SkillCatalogGroups } from "./SkillCatalogGroups";
import { SkillFilesPanel } from "./SkillFilesPanel";

type ActiveSkillSelection =
  | { kind: "custom"; skill: SkillSummary }
  | { kind: "project"; skill: ProjectSkillStatus; workspaceId: string }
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

interface SkillsSectionProps {
  createSignal: number;
}

/**
 * 功能配置 · 技能（独立模块 `features/skill`，主从双栏原位新建/查看内置/项目技能零信任审核/多文件编辑，零弹窗）。
 */
export function SkillsSection({ createSignal }: SkillsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const activeWorkspaceId = useChatStore((s) => s.activeWorkspaceId);
  const activeWorkspaceIdRef = useRef<string | null>(activeWorkspaceId);
  activeWorkspaceIdRef.current = activeWorkspaceId;
  const manualWorkspaceSelectionRef = useRef(false);
  const scopeRev = useScopeRevision("skills", "plugins", "mcp_runtime", "workspace");
  const [skills, setSkills] = useState<SkillSummary[]>([]);
  const [bundled, setBundled] = useState<BundledSkill[]>([]);
  const [unifiedCatalog, setUnifiedCatalog] = useState<UnifiedSkillItem[]>([]);
  const [workspaces, setWorkspaces] = useState<Workspace[]>([]);
  const [selectedWorkspaceId, setSelectedWorkspaceId] = useState("");
  const selectedWorkspaceIdRef = useRef("");
  selectedWorkspaceIdRef.current = selectedWorkspaceId;
  const [projectSkills, setProjectSkills] = useState<ProjectSkillStatus[]>([]);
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

  async function reload(overrideWorkspaceId?: string) {
    const run = scope.beginChannel("load");
    if (!run) return;
    let catalogError: string | null = null;
    let workspacesError: string | null = null;
    let projectSkillsError: string | null = null;
    let res: Awaited<ReturnType<typeof run.client.listSkills>>;
    let bList: BundledSkill[];
    let wsList: Workspace[];
    try {
      [res, bList, wsList] = await Promise.all([
        run.client.listSkills(),
        run.client.listBundledSkills(),
        run.client.listWorkspaces().catch((e) => {
          workspacesError = `工作区列表加载失败：${e instanceof Error ? e.message : String(e)}`;
          return [] as Workspace[];
        }),
      ]);
    } catch (e) {
      if (!run.isCurrent()) return;
      pendingPreferCustomRef.current = null;
      throw e;
    }
    if (!run.isCurrent()) return;
    const preferredWs = overrideWorkspaceId ?? selectedWorkspaceIdRef.current;
    const targetWsId = resolveProjectWorkspaceId(
      wsList,
      preferredWs,
      activeWorkspaceIdRef.current,
    );
    const [catalog, pSkills] = await Promise.all([
      (targetWsId
        ? run.client.listUnifiedSkillsCatalog(targetWsId)
        : run.client.listUnifiedSkillsCatalog()
      ).catch((e) => {
        catalogError = `统一技能目录加载失败：${e instanceof Error ? e.message : String(e)}`;
        return [] as UnifiedSkillItem[];
      }),
      targetWsId
        ? run.client.getWorkspaceProjectSkills(targetWsId).catch((e) => {
            projectSkillsError = `项目技能加载失败：${e instanceof Error ? e.message : String(e)}`;
            return [] as ProjectSkillStatus[];
          })
        : Promise.resolve([] as ProjectSkillStatus[]),
    ]);
    if (!run.isCurrent()) return;
    setSkills(res.summaries);
    setBundled(bList);
    setWorkspaces(wsList);
    selectedWorkspaceIdRef.current = targetWsId;
    setSelectedWorkspaceId(targetWsId);
    setProjectSkills(Array.isArray(pSkills) ? pSkills : []);
    setUnifiedCatalog(catalog);
    const combinedError = [
      res.errorMessage,
      catalogError,
      workspacesError,
      projectSkillsError,
    ]
      .filter((msg): msg is string => Boolean(msg))
      .join("；");
    setError(combinedError || null);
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
      } else if (cur?.kind === "project") {
        const hit =
          cur.workspaceId === targetWsId
            ? pSkills.find((p) => p.relPath === cur.skill.relPath)
            : undefined;
        if (hit) {
          updateSelection({ kind: "project", skill: hit, workspaceId: targetWsId });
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
    } else if (pSkills.length > 0) {
      updateSelection({ kind: "project", skill: pSkills[0], workspaceId: targetWsId });
    } else if (bList.length > 0) {
      await selectBundled(bList[0], Boolean(combinedError));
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
    setWorkspaces([]);
    manualWorkspaceSelectionRef.current = false;
    selectedWorkspaceIdRef.current = "";
    setSelectedWorkspaceId("");
    setProjectSkills([]);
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

  const prevActiveWorkspaceIdRef = useRef<string | null>(activeWorkspaceId);
  useEffect(() => {
    const prev = prevActiveWorkspaceIdRef.current;
    prevActiveWorkspaceIdRef.current = activeWorkspaceId;
    if (prev === activeWorkspaceId) return;
    if (!client || manualWorkspaceSelectionRef.current) return;
    if (!activeWorkspaceId || activeWorkspaceId === selectedWorkspaceIdRef.current) return;
    const run = scope.begin();
    if (!run) return;
    reload(activeWorkspaceId).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [activeWorkspaceId, client]);

  useEffect(() => {
    if (scopeRev === 0) return;
    const run = scope.begin();
    if (!run) return;
    reload().catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [scopeRev]);

  useEffect(() => {
    const onChanged = (ev: Event) => {
      const detail = (
        ev as CustomEvent<{
          source?: string;
          nodeId?: string;
          workspaceId?: string;
          status?: ProjectSkillStatus | null;
        }>
      ).detail;
      if (detail?.nodeId && detail.nodeId !== activeNodeId) return;
      if (
        detail?.workspaceId &&
        selectedWorkspaceIdRef.current &&
        detail.workspaceId !== selectedWorkspaceIdRef.current
      ) {
        return;
      }
      const run = scope.begin();
      if (!run) return;
      void reload().catch((e) => {
        run.apply(() => setError(e instanceof Error ? e.message : String(e)));
      });
    };
    window.addEventListener("mio:workspace-project-skills-changed", onChanged);
    return () => window.removeEventListener("mio:workspace-project-skills-changed", onChanged);
  }, [activeNodeId, scope]);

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
    projectSkills.length +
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
        listEmpty={totalSkillCount === 0 && workspaces.length <= 1}
        detailPending={loadingBundled}
        listContent={
          <SkillCatalogGroups
            customSkills={skills}
            pluginSkills={pluginSkills}
            mcpSkills={mcpSkills}
            bundledSkills={bundled}
            activeCustomName={selection?.kind === "custom" ? selection.skill.name : null}
            activeCatalogUri={selection?.kind === "catalog" ? selection.item.uri : null}
            activeBundledId={selection?.kind === "bundled" ? selection.skill.id : null}
            onSelectCustom={(skill) => {
              scope.invalidateChannel("select");
              pendingPreferCustomRef.current = null;
              setLoadingBundled(false);
              setError(null);
              setNotice(null);
              updateSelection({ kind: "custom", skill });
            }}
            onSelectCatalog={(item) => {
              scope.invalidateChannel("select");
              pendingPreferCustomRef.current = null;
              setLoadingBundled(false);
              setError(null);
              setNotice(null);
              updateSelection({ kind: "catalog", item });
            }}
            onSelectBundled={(skill) => void selectBundled(skill)}
            projectGroupSlot={
              <ProjectSkillsListGroup
                workspaces={workspaces}
                selectedWorkspaceId={selectedWorkspaceId}
                projectSkills={projectSkills}
                activeRelPath={selection?.kind === "project" ? selection.skill.relPath : null}
                activeWorkspaceId={selection?.kind === "project" ? selection.workspaceId : null}
                onChangeWorkspace={(nextWsId) => {
                  manualWorkspaceSelectionRef.current = true;
                  selectedWorkspaceIdRef.current = nextWsId;
                  setSelectedWorkspaceId(nextWsId);
                  setProjectSkills([]);
                  setNotice(null);
                  setError(null);
                  if (selectionRef.current?.kind === "project") {
                    updateSelection(null);
                  }
                  const run = scope.begin();
                  if (!run) return;
                  void reload(nextWsId).catch((e) => {
                    run.apply(() => setError(e instanceof Error ? e.message : String(e)));
                  });
                }}
                onSelect={(skill, wsId) => {
                  scope.invalidateChannel("select");
                  pendingPreferCustomRef.current = null;
                  setLoadingBundled(false);
                  setError(null);
                  setNotice(null);
                  updateSelection({ kind: "project", skill, workspaceId: wsId });
                }}
              />
            }
          />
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
              <div className="flex justify-end gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-3">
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
          ) : selection?.kind === "project" ? (
            <ProjectSkillDetailPanel
              skill={selection.skill}
              workspaceId={selection.workspaceId}
              workspaceName={workspaces.find((w) => w.id === selection.workspaceId)?.name}
              onChanged={(msg, updated) => {
                setError(null);
                setNotice(msg);
                if (updated) {
                  setProjectSkills((prev) =>
                    prev.map((item) => (item.relPath === updated.relPath ? updated : item)),
                  );
                  updateSelection({
                    kind: "project",
                    skill: updated,
                    workspaceId: selection.workspaceId,
                  });
                }
              }}
              onError={(msg) => {
                setNotice(null);
                setError(msg);
              }}
            />
          ) : selection?.kind === "bundled" ? (
            <BundledSkillDetailCard
              skill={selection.skill}
              content={selection.content}
              status={selection.status}
              loadError={selection.loadError}
              onRetry={() => void selectBundled(selection.skill)}
            />
          ) : selection?.kind === "catalog" ? (
            <CatalogSkillDetailCard item={selection.item} />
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
