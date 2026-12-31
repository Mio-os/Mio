import {
  AppIcons,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EntityIcon,
  IconButton,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
  type SegmentedOption,
} from "@/designsystem";
import { DisconnectedCard } from "@/shared";
import { ModelEditorPanel } from "./ModelEditorPanel";
import { PROVIDER_TYPE_LABELS, ProviderConfigForm } from "./ProviderConfigForm";
import { ProviderModelsTab } from "./ProviderModelsTab";
import { useProvidersSection, type ProviderDetailTab } from "./useProvidersSection";

const DETAIL_TABS: readonly SegmentedOption<ProviderDetailTab>[] = [
  { value: "config", label: "提供商配置" },
  { value: "models", label: "模型列表" },
];

interface ProvidersSectionProps {
  createSignal: number;
  onHideCreateButtonChange?: (hidden: boolean) => void;
}

/**
 * 提供商分栏 1：通用模型提供商。
 * 左侧仅纯净展示提供商（统一走 `EntityIcon` 品牌/首字派发）；启停开关、配置、删除与模型列表全部收口在右侧详情区。
 */
export function ProvidersSection({
  createSignal,
  onHideCreateButtonChange,
}: ProvidersSectionProps) {
  const ctrl = useProvidersSection(createSignal, onHideCreateButtonChange);

  if (!ctrl.client) return <DisconnectedCard />;

  const { draft, providers, models, editingModel, detailTab, busy } = ctrl;

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner
        error={ctrl.error}
        notice={ctrl.notice}
        noticeTone={ctrl.noticeTone}
        onDismiss={ctrl.clearBanner}
      />

      <MasterDetailLayout
        leftWidth={236}
        listTitle={`提供商（${providers.length}）`}
        emptyIcon="Model"
        listEmpty={providers.length === 0}
        listContent={providers.map((p) => {
          const active = draft?.id === p.id;
          const count = models.filter((m) => m.providerId === p.id).length;
          return (
            <ListRow
              key={p.id}
              appearance="grouped"
              active={active}
              dimmed={!p.enabled}
              onClick={() => ctrl.selectProvider(p)}
              leading={<EntityIcon name={p.name || p.id} brandType="provider" size={32} />}
              title={p.name || p.id}
              badge={
                !p.enabled ? (
                  <span className="rounded-mio-pill bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-mio-2xs text-[var(--mio-text-muted)]">
                    停用
                  </span>
                ) : undefined
              }
              subtitle={`${PROVIDER_TYPE_LABELS[p.type] ?? p.type} · ${count} 个模型`}
            />
          );
        })}
        detailContent={
          !draft ? null : editingModel ? (
            <ModelEditorPanel
              provider={draft}
              model={editingModel}
              busy={busy}
              onBack={() => ctrl.setEditingModel(null)}
              onSave={ctrl.handleSaveModel}
            />
          ) : (
            <CardGroup bodyClassName="flex min-w-0 flex-col gap-4">
              <DetailPanelHeader
                leading={
                  <EntityIcon
                    name={draft.name.trim() || draft.type}
                    brandType="provider"
                    size={38}
                  />
                }
                title={draft.name.trim() || "新建提供商"}
                subtitle={<span className="font-mono">{draft.baseUrl || "默认地址"}</span>}
                actions={
                  <div className="flex items-center gap-2">
                    {ctrl.isSavedProvider && providers.length > 1 && (
                      <div className="flex items-center gap-0.5">
                        <IconButton
                          label="排序上移"
                          size="sm"
                          disabled={providers[0]?.id === draft.id}
                          onClick={() => void ctrl.handleMoveProvider(-1)}
                        >
                          <AppIcons.Promote className="h-3.5 w-3.5" />
                        </IconButton>
                        <IconButton
                          label="排序下移"
                          size="sm"
                          disabled={providers[providers.length - 1]?.id === draft.id}
                          onClick={() => void ctrl.handleMoveProvider(1)}
                        >
                          <AppIcons.Demote className="h-3.5 w-3.5" />
                        </IconButton>
                      </div>
                    )}
                    <SegmentedPill
                      value={detailTab}
                      options={DETAIL_TABS}
                      onChange={(t) => {
                        ctrl.setDetailTab(t);
                        ctrl.setEditingModel(null);
                      }}
                      size="sm"
                    />
                  </div>
                }
              />

              {detailTab === "config" ? (
                <ProviderConfigForm
                  draft={draft}
                  isSavedProvider={ctrl.isSavedProvider}
                  busy={busy}
                  onChangeDraft={ctrl.setDraft}
                  onToggleEnabled={(v) => void ctrl.handleToggleEnabled(v)}
                  onRequestDelete={() => ctrl.setConfirmDeleteOpen(true)}
                  onCancel={ctrl.handleCancelDraft}
                  onTest={() => void ctrl.handleTest()}
                  onSave={() => void ctrl.handleSaveProvider()}
                />
              ) : (
                <ProviderModelsTab
                  models={ctrl.draftModels}
                  remoteModels={ctrl.remoteModels}
                  pickerOpen={ctrl.pickerOpen}
                  busy={busy}
                  onClosePicker={() => ctrl.setPickerOpen(false)}
                  onFetchRemote={() => void ctrl.handleFetchRemote()}
                  onToggleRemote={(rm) => void ctrl.handleToggleRemoteModel(rm)}
                  onAddModel={ctrl.handleAddModel}
                  onEditModel={ctrl.setEditingModel}
                  onDeleteModel={(id) => void ctrl.handleDeleteModel(id)}
                />
              )}
            </CardGroup>
          )
        }
      />

      <ConfirmDialog
        open={ctrl.confirmDeleteOpen && Boolean(draft)}
        title="删除提供商"
        description={
          draft
            ? `确定删除「${draft.name.trim() || draft.id}」？该提供商下的已添加模型将一并移除。`
            : undefined
        }
        confirmLabel="确认删除"
        danger
        busy={busy}
        onConfirm={() => {
          if (!draft) return;
          ctrl.setConfirmDeleteOpen(false);
          void ctrl.handleDeleteProvider(draft.id);
        }}
        onClose={() => ctrl.setConfirmDeleteOpen(false)}
      />
    </div>
  );
}
