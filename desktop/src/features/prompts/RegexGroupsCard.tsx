import type { RegexGroupWithCount } from "@/api/configTypes";
import { AppIcons, Button, CardGroup, IconButton, TextInput } from "@/designsystem";
import { UNGROUPED_REGEX_GROUP_ID } from "@/shared";

interface RegexGroupsCardProps {
  regexGroups: RegexGroupWithCount[];
  totalCount: number;
  ungroupedCount: number;
  selectedGroupId: string;
  newGroupName: string;
  creatingGroup: boolean;
  renamingGroup: { id: string; name: string } | null;
  renamingBusy: boolean;
  onChangeNewGroupName: (v: string) => void;
  onCreateGroup: () => void;
  onSelectGroup: (id: string) => void;
  onStartRename: (group: RegexGroupWithCount) => void;
  onChangeRenamingName: (name: string) => void;
  onCommitRename: (group: RegexGroupWithCount, nextName: string) => void;
  onCancelRename: () => void;
  onRequestDeleteGroup: (group: RegexGroupWithCount) => void;
}

/** 显示正则分组筛选、新建、原位重命名与删除卡片。 */
export function RegexGroupsCard({
  regexGroups,
  totalCount,
  ungroupedCount,
  selectedGroupId,
  newGroupName,
  creatingGroup,
  renamingGroup,
  renamingBusy,
  onChangeNewGroupName,
  onCreateGroup,
  onSelectGroup,
  onStartRename,
  onChangeRenamingName,
  onCommitRename,
  onCancelRename,
  onRequestDeleteGroup,
}: RegexGroupsCardProps) {
  return (
    <CardGroup title={`正则分组（${regexGroups.length}）`} bodyClassName="flex flex-col gap-2.5">
      <div className="flex items-center gap-2">
        <TextInput
          value={newGroupName}
          disabled={creatingGroup}
          onChange={(e) => onChangeNewGroupName(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter" && newGroupName.trim() && !creatingGroup) {
              onCreateGroup();
            }
          }}
          placeholder="新建分组名称…"
          className="flex-1"
        />
        <Button
          disabled={creatingGroup || !newGroupName.trim()}
          onClick={onCreateGroup}
          variant="secondary"
        >
          {creatingGroup ? "创建中…" : "+ 分组"}
        </Button>
      </div>

      <div className="flex flex-wrap gap-1.5">
        <button
          type="button"
          onClick={() => onSelectGroup("__ALL__")}
          className={`mio-tactile cursor-pointer rounded-full border px-3 py-1 text-[12px] ${
            selectedGroupId === "__ALL__"
              ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
              : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/50 text-[var(--mio-text-muted)]"
          }`}
        >
          全部 ({totalCount})
        </button>
        <button
          type="button"
          onClick={() => onSelectGroup(UNGROUPED_REGEX_GROUP_ID)}
          className={`mio-tactile cursor-pointer rounded-full border px-3 py-1 text-[12px] ${
            selectedGroupId === UNGROUPED_REGEX_GROUP_ID
              ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
              : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/50 text-[var(--mio-text-muted)]"
          }`}
        >
          未分组 ({ungroupedCount})
        </button>
        {regexGroups.map((g) =>
          renamingGroup?.id === g.id ? (
            <TextInput
              key={g.id}
              autoFocus
              disabled={renamingBusy}
              value={renamingGroup.name}
              onChange={(e) => onChangeRenamingName(e.target.value)}
              onBlur={() => {
                const nextName = renamingGroup.name.trim();
                onCancelRename();
                if (nextName && nextName !== g.name) {
                  onCommitRename(g, nextName);
                }
              }}
              onKeyDown={(e) => {
                if (e.key === "Enter") (e.target as HTMLInputElement).blur();
                if (e.key === "Escape") onCancelRename();
              }}
              className="w-[160px] py-1 text-[12px]"
            />
          ) : (
            <div
              key={g.id}
              className={`inline-flex items-center gap-1 rounded-full border py-1 pl-3 pr-1.5 text-[12px] ${
                selectedGroupId === g.id
                  ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                  : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/60 text-[var(--mio-text)]"
              }`}
            >
              <button
                type="button"
                onClick={() => onSelectGroup(g.id)}
                className="cursor-pointer"
              >
                {g.name} ({g.scriptCount})
              </button>
              <IconButton
                label="重命名分组"
                size="sm"
                disabled={renamingBusy}
                onClick={() => onStartRename(g)}
                className="!h-5 !w-5 rounded-full"
              >
                <AppIcons.Edit className="h-3 w-3" />
              </IconButton>
              <IconButton
                label="删除分组"
                size="sm"
                danger
                onClick={() => onRequestDeleteGroup(g)}
                className="!h-5 !w-5 rounded-full"
              >
                <AppIcons.Close className="h-3 w-3" />
              </IconButton>
            </div>
          ),
        )}
      </div>
    </CardGroup>
  );
}
