import type { PluginPermissionTier, StagedPlugin } from "@/api/configTypes";
import { AppIcons, Badge, Button, CardGroup, Checkbox, DetailPanelHeader } from "@/designsystem";

export const TIER_META: Record<
  PluginPermissionTier,
  { label: string; badgeCls: string; bannerCls: string; desc: string }
> = {
  TIER1_ROUTINE: {
    label: "一级常规",
    badgeCls: "bg-[var(--mio-success)]/15 text-[var(--mio-success)]",
    bannerCls: "border-[var(--mio-success)]/25 bg-[var(--mio-success)]/10 text-[var(--mio-success)]",
    desc: "常规能力范围，未申请敏感权限。",
  },
  TIER2_PRIVACY: {
    label: "二级隐私提醒",
    badgeCls: "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]",
    bannerCls:
      "border-[var(--mio-accent)]/30 bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]",
    desc: "申请了外网或读取类隐私权限，请确认来源可信。",
  },
  TIER3_HIGH_RISK: {
    label: "三级高敏",
    badgeCls: "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]",
    bannerCls:
      "border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)]/80 text-[var(--mio-danger)]",
    desc: "申请了系统命令、写文件或设备控制等高敏感权限，须二次确认后方可安装。",
  },
};

export function tierMetaOf(tier: PluginPermissionTier | undefined) {
  return TIER_META[tier ?? "TIER1_ROUTINE"] ?? TIER_META.TIER1_ROUTINE;
}

interface PluginStagePreviewCardProps {
  staged: StagedPlugin;
  confirmHighRisk: boolean;
  installing: boolean;
  onChangeConfirmHighRisk: (next: boolean) => void;
  onCancel: () => void;
  onInstall: () => void;
}

/** 待安装插件包风险预检与高敏权限二次确认卡片。 */
export function PluginStagePreviewCard({
  staged,
  confirmHighRisk,
  installing,
  onChangeConfirmHighRisk,
  onCancel,
  onInstall,
}: PluginStagePreviewCardProps) {
  const stagedTier = tierMetaOf(staged.risk.tier);
  const needsSecondConfirm = Boolean(staged.risk.requiresSecondConfirm);

  return (
    <CardGroup bodyClassName="flex flex-col gap-3.5">
      <DetailPanelHeader
        leading={<AppIcons.Plugin className="h-5 w-5 text-[var(--mio-accent)]" />}
        title={`安装插件预检：${staged.manifest.name || staged.manifest.id}`}
        subtitle={`${staged.manifest.id} · v${staged.manifest.version}`}
        actions={
          <span className={`rounded-mio-pill px-2.5 py-0.5 text-mio-xs font-medium ${stagedTier.badgeCls}`}>
            {stagedTier.label}
          </span>
        }
      />

      <div className={`rounded-mio-md border-mio-hairline px-3.5 py-2.5 text-mio-sm leading-relaxed ${stagedTier.bannerCls}`}>
        <div className="font-medium">{stagedTier.desc}</div>
        {staged.risk.warnings.length > 0 && (
          <ul className="mt-1.5 list-disc pl-4">
            {staged.risk.warnings.map((w, i) => (
              <li key={i}>{w}</li>
            ))}
          </ul>
        )}
      </div>

      {(staged.manifest.permissions ?? []).length > 0 && (
        <div className="flex flex-wrap gap-1.5">
          {staged.manifest.permissions.map((perm) => (
            <Badge key={perm} tone="neutral" mono>
              {perm}
            </Badge>
          ))}
        </div>
      )}

      <div className="flex flex-wrap items-center gap-1.5">
        <Badge tone={staged.manifest.hasMioExtension ? "accent" : "success"} size="sm">
          {staged.manifest.hasMioExtension
            ? "Mio QuickJS 扩展"
            : "Agent Plugins 1.0 · 纯社区包"}
        </Badge>
        {(staged.skillNames?.length ?? 0) > 0 && (
          <Badge tone="neutral" size="sm">
            附带 {staged.skillNames!.length} 个技能
          </Badge>
        )}
        {(staged.manifest.mcpServers?.length ?? 0) > 0 && (
          <Badge tone="neutral" size="sm">
            声明 {staged.manifest.mcpServers!.length} 个 MCP 服务
          </Badge>
        )}
      </div>

      {needsSecondConfirm && (
        <label className="flex cursor-pointer items-center gap-2 text-mio-sm text-[var(--mio-danger)]">
          <Checkbox
            checked={confirmHighRisk}
            onChange={onChangeConfirmHighRisk}
            className="accent-[var(--mio-danger)]"
          />
          <span>我已了解上述三级高敏权限风险，确认安装此插件</span>
        </label>
      )}

      <div className="flex justify-end gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-3">
        <Button disabled={installing} onClick={onCancel} variant="secondary">
          取消安装
        </Button>
        <Button
          disabled={installing || (needsSecondConfirm && !confirmHighRisk)}
          onClick={onInstall}
          variant="primary"
        >
          {installing ? "安装中…" : "确认安装"}
        </Button>
      </div>
    </CardGroup>
  );
}
