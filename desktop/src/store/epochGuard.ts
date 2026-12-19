/**
 * Store 层节点/代次过期守卫原语：
 * 统一替代 `chatMessageActions` / `creationStore` / `petStore` 等文件中散落手写的
 * `if (epoch !== ...Epoch) return` / `if (getConfigNodeEpoch() !== startNodeEpoch) return`。
 */
export interface EpochToken {
  readonly epoch: number;
  readonly isFresh: () => boolean;
  /** 仅在代次仍新鲜时执行回调，返回是否生效 */
  readonly apply: (fn: () => void) => boolean;
}

export function captureEpoch(getEpoch: () => number, expectedEpoch?: number): EpochToken {
  const start = expectedEpoch ?? getEpoch();
  const isFresh = () => getEpoch() === start;
  return {
    epoch: start,
    isFresh,
    apply(fn) {
      if (!isFresh()) return false;
      fn();
      return true;
    },
  };
}
