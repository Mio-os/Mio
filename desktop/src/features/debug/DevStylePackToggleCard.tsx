import { useState, useSyncExternalStore } from "react";
import {
  areDevStylePacksEnabled,
  CardGroup,
  isDevStylePacksAvailable,
  setDevStylePacksEnabled,
  StatusBanner,
  subscribeDevStylePacks,
  SwitchRow,
} from "@/designsystem";

/**
 * 开发态 UI 风格包试金石调试开关卡（归属 `features/debug`）：
 * - 仅从 `@/designsystem` 总出口导入，严格遵守零子路径穿透与零硬编码色值门禁；
 * - 生产构建中 `isDevStylePacksAvailable()` 恒为 `false`，直接返回 `null` 零渲染。
 */
export function DevStylePackToggleCard() {
  const enabled = useSyncExternalStore(
    subscribeDevStylePacks,
    areDevStylePacksEnabled,
    areDevStylePacksEnabled,
  );
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!isDevStylePacksAvailable()) return null;

  async function handleToggle(next: boolean) {
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      await setDevStylePacksEnabled(next);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <CardGroup title="UI 风格包开发试金石（仅 Dev 可见）">
      <div className="flex flex-col gap-mio-sm">
        <StatusBanner error={error} onDismiss={() => setError(null)} />
        <SwitchRow
          label="启用开发试金石风格包"
          description="动态挂载内置极端风格验证包至外观设置页，用于验证开放式风格契约与非破坏性暂挂；生产构建自动 0 字节裁剪。"
          checked={enabled}
          disabled={busy}
          onChange={(next) => void handleToggle(next)}
        />
      </div>
    </CardGroup>
  );
}
