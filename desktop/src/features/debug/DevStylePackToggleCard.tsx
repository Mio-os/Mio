import { useEffect, useRef, useState, useSyncExternalStore } from "react";
import {
  areDevStylePacksEnabled,
  CardGroup,
  setDevStylePacksEnabled,
  StatusBanner,
  subscribeDevStylePacks,
  SwitchRow,
} from "@/designsystem";

function DevStylePackToggleCardInner() {
  const enabled = useSyncExternalStore(
    subscribeDevStylePacks,
    areDevStylePacksEnabled,
    areDevStylePacksEnabled,
  );
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  async function handleToggle(next: boolean) {
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      await setDevStylePacksEnabled(next);
    } catch (err) {
      if (mountedRef.current) {
        setError(err instanceof Error ? err.message : String(err));
      }
    } finally {
      if (mountedRef.current) {
        setBusy(false);
      }
    }
  }

  return (
    <CardGroup title="UI 风格包开发试金石（仅 Dev 可见）">
      <div className="flex flex-col gap-mio-sm">
        <StatusBanner error={error} onDismiss={() => setError(null)} />
        <SwitchRow
          label="启用开发试金石风格包"
          description="动态挂载内置极端风格验证包至外观设置页，用于验证开放式风格契约、能力边界与 OS 自治设置；生产构建自动 0 字节裁剪。"
          checked={enabled}
          disabled={busy}
          onChange={(next) => void handleToggle(next)}
        />
      </div>
    </CardGroup>
  );
}

/**
 * 显式可用性判定门（仅测试导入用于覆盖 Release `available = false` 不可见分支；生产构建未被业务引用会被 Rollup 完全裁剪）。
 */
export function DevStylePackToggleCardGate({ available }: { available: boolean }) {
  if (!available) return null;
  return <DevStylePackToggleCardInner />;
}

/**
 * 开发态 UI 风格包试金石调试开关卡（归属 `features/debug`）：
 * - 仅从 `@/designsystem` 总出口导入，严格遵守零子路径穿透与零硬编码色值门禁；
 * - 编译期直接以 `__MIO_DEV_STYLE_PACKS__` 短路，使 `vite build` 死代码消除彻底剔除内层组件与全部文案。
 */
export function DevStylePackToggleCard() {
  if (!__MIO_DEV_STYLE_PACKS__) return null;
  return <DevStylePackToggleCardInner />;
}
