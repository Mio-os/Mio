import { renderHook } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { useClientScope } from "@/shared";
import { captureEpoch } from "@/store/epochGuard";

describe("多节点异步守卫原语（useClientScope & captureEpoch）", () => {
  it("useClientScope 在切节点或同通道被新请求覆盖时自动拦截过期回调", () => {
    const clientA = { id: "A" };
    const clientB = { id: "B" };

    const { result, rerender } = renderHook(({ client }) => useClientScope(client), {
      initialProps: { client: clientA as { id: string } | null },
    });

    const plainRun = result.current.begin();
    const listRun1 = result.current.beginChannel("list");
    expect(plainRun).not.toBeNull();
    expect(listRun1).not.toBeNull();
    expect(plainRun!.isCurrent()).toBe(true);
    expect(listRun1!.isCurrent()).toBe(true);

    // 同通道新请求使旧请求立即失效，但不影响普通作用域或其他通道
    const listRun2 = result.current.beginChannel("list");
    let ran1 = false;
    let ran2 = false;
    expect(listRun1!.apply(() => { ran1 = true; })).toBe(false);
    expect(listRun2!.apply(() => { ran2 = true; })).toBe(true);
    expect(ran1).toBe(false);
    expect(ran2).toBe(true);
    expect(plainRun!.isCurrent()).toBe(true);

    // 手动使通道失效
    result.current.invalidateChannel("list");
    expect(listRun2!.isCurrent()).toBe(false);

    // 切换节点后，旧节点全部作用域立即失效
    rerender({ client: clientB });
    let ranAfterSwitch = false;
    expect(plainRun!.apply(() => { ranAfterSwitch = true; })).toBe(false);
    expect(ranAfterSwitch).toBe(false);
    expect(result.current.isCurrentClient(clientA)).toBe(false);
    expect(result.current.isCurrentClient(clientB)).toBe(true);

    // 断连态 begin / beginChannel 返回 null
    rerender({ client: null });
    expect(result.current.begin()).toBeNull();
    expect(result.current.beginChannel("list")).toBeNull();
  });

  it("captureEpoch 在代次推进后自动拒绝过期状态写入", () => {
    let epoch = 1;
    const guard = captureEpoch(() => epoch);
    expect(guard.epoch).toBe(1);
    expect(guard.isFresh()).toBe(true);

    let applied = 0;
    expect(guard.apply(() => { applied += 1; })).toBe(true);
    expect(applied).toBe(1);

    epoch = 2;
    expect(guard.isFresh()).toBe(false);
    expect(guard.apply(() => { applied += 1; })).toBe(false);
    expect(applied).toBe(1);

    // 支持外部显式指定 expectedEpoch
    const staleExpected = captureEpoch(() => epoch, 1);
    expect(staleExpected.isFresh()).toBe(false);
  });
});
