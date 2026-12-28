import type { RegexGroupWithCount } from "@/api/configTypes";
import { AppIcons, Button, CardGroup, ChoiceChip, IconButton, TextInput } from "@/designsystem";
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
        <ChoiceChip
          selected={selectedGroupId === "__ALL__"}
          onClick={() => onSelectGroup("__ALL__")}
        >
          全部 ({totalCount})
        </ChoiceChip>
        <ChoiceChip
          selected={selectedGroupId === UNGROUPED_REGEX_GROUP_ID}
          onClick={() => onSelectGroup(UNGROUPED_REGEX_GROUP_ID)}
        >
          未分组 ({ungroupedCount})
        </ChoiceChip>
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
                if (e.key === "Escape") {
                  e.preventDefault();
                  onCancelRename();
                }
              }}
              className="w-[160px] py-1 text-mio-sm"
            />
          ) : (
            <div
              key={g.id}
              data-selected={selectedGroupId === g.id ? "true" : "false"}
              className={`inline-flex items-center gap-1 rounded-mio-pill border-mio-hairline py-1 pl-3 pr-1.5 text-mio-sm ${
                selectedGroupId === g.id
                  ? "border-[var(--mio-accent)]/65 font-semibold text-[var(--mio-accent)]"
                  : "border-[var(--mio-hairline)] text-[var(--mio-text-muted)]"
              }`}
            >
              <Button
                variant="ghost"
                size="xs"
                pressFeedback="none"
                onClick={() => onSelectGroup(g.id)}
                className={`h-auto border-0 p-0 text-mio-sm text-current hover:text-current ${
                  selectedGroupId === g.id ? "font-semibold" : "font-normal"
                }`}
              >
                {g.name} ({g.scriptCount})
              </Button>
              <IconButton
                label="重命名分组"
                size="sm"
                shape="circle"
                disabled={renamingBusy}
                onClick={() => onStartRename(g)}
                className="h-7 w-7"
              >
                <AppIcons.Edit className="h-3.5 w-3.5" />
              </IconButton>
              <IconButton
                label="删除分组"
                size="sm"
                shape="circle"
                danger
                onClick={() => onRequestDeleteGroup(g)}
                className="h-7 w-7"
              >
                <AppIcons.Close className="h-3.5 w-3.5" />
              </IconButton>
            </div>
          ),
        )}
      </div>
    </CardGroup>
  );
}
