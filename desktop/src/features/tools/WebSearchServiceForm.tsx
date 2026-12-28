import type { WebSearchEngine, WebSearchServiceConfig } from "@/api/configTypes";
import type { WebSearchQueryResult } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  DetailPanelHeader,
  FieldLabel,
  SegmentedPill,
  Select,
  TactileSwitch,
  TextInput,
} from "@/designsystem";
import {
  DEFAULT_SEARCH_DETAIL_TABS,
  defaultConnection,
  ENGINE_OPTIONS,
  type SearchDetailTab,
} from "./webSearchModel";
import { WebSearchTestTab } from "./WebSearchTestTab";

export interface WebSearchDraft {
  service: WebSearchServiceConfig;
  creating: boolean;
}

interface WebSearchServiceFormProps {
  draft: WebSearchDraft;
  detailTab: SearchDetailTab;
  error: string | null;
  saving: boolean;
  toggling: boolean;
  testQuery: string;
  testBusy: boolean;
  testResult: WebSearchQueryResult | null;
  onChangeDetailTab: (tab: SearchDetailTab) => void;
  onChangeDraft: (next: WebSearchDraft) => void;
  onEngineSwitched: () => void;
  onToggleEnabled: (enabled: boolean) => void;
  onSave: () => void;
  onRequestDelete: (svc: WebSearchServiceConfig) => void;
  onChangeTestQuery: (query: string) => void;
  onRunTest: () => void;
}

/** 单条联网搜索服务的原位配置表单 + 检索测试双页签（供独立面板与本地工具内嵌模式复用）。 */
export function WebSearchServiceForm({
  draft,
  detailTab,
  error,
  saving,
  toggling,
  testQuery,
  testBusy,
  testResult,
  onChangeDetailTab,
  onChangeDraft,
  onEngineSwitched,
  onToggleEnabled,
  onSave,
  onRequestDelete,
  onChangeTestQuery,
  onRunTest,
}: WebSearchServiceFormProps) {
  const conn = draft.service.connection;

  return (
    <>
      <DetailPanelHeader
        leading={<AppIcons.Browser className="h-5 w-5 text-[var(--mio-accent)]" />}
        title={draft.service.displayName.trim() || "新建联网搜索引擎"}
        subtitle={<span className="font-mono">{draft.service.toolName}</span>}
        actions={
          <SegmentedPill
            value={detailTab}
            options={DEFAULT_SEARCH_DETAIL_TABS}
            onChange={onChangeDetailTab}
            size="sm"
          />
        }
      />

      {detailTab === "config" ? (
        <>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <FieldLabel label="显示名称">
              <TextInput
                value={draft.service.displayName}
                onChange={(e) =>
                  onChangeDraft({
                    ...draft,
                    service: { ...draft.service, displayName: e.target.value },
                  })
                }
                placeholder="如：智谱搜索"
              />
            </FieldLabel>
            <FieldLabel label="工具名（供模型调用）">
              <TextInput
                value={draft.service.toolName}
                invalid={Boolean(error && error.includes("工具名"))}
                onChange={(e) =>
                  onChangeDraft({
                    ...draft,
                    service: { ...draft.service, toolName: e.target.value },
                  })
                }
                placeholder="web_search_zhipu"
                mono
              />
            </FieldLabel>
          </div>

          <FieldLabel label="搜索引擎类型">
            <Select
              value={conn?.engine || "ZHIPU"}
              onChange={(e) => {
                const nextEngine = e.target.value as WebSearchEngine;
                onChangeDraft({
                  ...draft,
                  service: {
                    ...draft.service,
                    connection: {
                      ...defaultConnection(nextEngine),
                      apiKey: conn?.apiKey ?? "",
                      instanceUrl: "",
                      zhipuEngine: conn?.zhipuEngine || "search_pro",
                    },
                  },
                });
                onEngineSwitched();
              }}
            >
              {ENGINE_OPTIONS.map((opt) => (
                <option key={opt.id} value={opt.id}>
                  {opt.label}
                </option>
              ))}
            </Select>
          </FieldLabel>

          {conn?.engine === "SEARXNG" && (
            <FieldLabel label="SearXNG 实例地址">
              <TextInput
                value={conn.instanceUrl ?? ""}
                invalid={Boolean(
                  error &&
                    (error.includes("SearXNG 实例地址") || error.includes("搜索引擎实例地址")),
                )}
                onChange={(e) =>
                  onChangeDraft({
                    ...draft,
                    service: {
                      ...draft.service,
                      connection: {
                        ...conn,
                        instanceUrl: e.target.value,
                      },
                    },
                  })
                }
                placeholder="https://searx.example.com"
                mono
              />
            </FieldLabel>
          )}

          {conn?.engine === "ZHIPU" && (
            <FieldLabel label="智谱搜索档位">
              <Select
                value={conn.zhipuEngine || "search_pro"}
                onChange={(e) =>
                  onChangeDraft({
                    ...draft,
                    service: {
                      ...draft.service,
                      connection: {
                        ...conn,
                        zhipuEngine: e.target.value,
                      },
                    },
                  })
                }
              >
                <option value="search_pro">search_pro（高阶）</option>
                <option value="search_std">search_std（标准）</option>
                <option value="search_pro_sogou">search_pro_sogou（搜狗）</option>
                <option value="search_pro_quark">search_pro_quark（夸克）</option>
              </Select>
            </FieldLabel>
          )}

          <FieldLabel label="API Key">
            <TextInput
              type="password"
              value={conn?.apiKey ?? ""}
              onChange={(e) =>
                onChangeDraft({
                  ...draft,
                  service: {
                    ...draft.service,
                    connection: {
                      ...(conn ?? defaultConnection("ZHIPU")),
                      apiKey: e.target.value,
                    },
                  },
                })
              }
              placeholder={
                conn?.engine === "SEARXNG" ? "可选（公开实例留空）" : "输入引擎 API Key"
              }
            />
          </FieldLabel>

          <FieldLabel label="默认工具描述（可选，覆盖请到「已注册工具」）">
            <TextInput
              value={draft.service.description}
              onChange={(e) =>
                onChangeDraft({
                  ...draft,
                  service: { ...draft.service, description: e.target.value },
                })
              }
              placeholder="说明该搜索服务的用途与适用范围"
            />
          </FieldLabel>

          <div className="flex items-center justify-between rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/30 px-3.5 py-2.5 text-[length:var(--mio-text-sm)]">
            <span className="text-[var(--mio-text)]">启用此搜索服务（配置完备后自动注入工具）</span>
            <TactileSwitch
              checked={draft.service.enabled}
              disabled={toggling}
              onChange={onToggleEnabled}
              label="启用此搜索服务"
            />
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-3">
            <div>
              {!draft.creating && (
                <Button onClick={() => onRequestDelete(draft.service)} variant="danger">
                  删除服务
                </Button>
              )}
            </div>
            <Button
              disabled={saving || !draft.service.displayName.trim()}
              onClick={onSave}
              variant="primary"
            >
              {saving ? "保存中…" : "保存服务"}
            </Button>
          </div>
        </>
      ) : (
        <WebSearchTestTab
          query={testQuery}
          busy={testBusy}
          result={testResult}
          onChangeQuery={onChangeTestQuery}
          onRunTest={onRunTest}
        />
      )}
    </>
  );
}
