import { useCallback, useMemo, useRef } from "react";

export interface ClientRunScope<C> {
  readonly client: C;
  /** 当前客户端引用（及可选通道序号）是否仍未过期 */
  readonly isCurrent: () => boolean;
  /** 仅在作用域仍有效时执行回调，返回是否生效（取代散落手写的 `if (clientRef.current === reqClient)`） */
  readonly apply: (fn: () => void) => boolean;
}

export interface ClientScopeController<C> {
  /** 开启普通节点作用域（切节点后旧请求的 `isCurrent()/apply()` 自动失效） */
  readonly begin: () => ClientRunScope<C> | null;
  /** 开启带独立序号通道的作用域（切节点或同通道新请求触发后旧请求自动失效） */
  readonly beginChannel: (channel: string) => ClientRunScope<C> | null;
  /** 主动使指定通道在途请求失效（如切换选中项、清空查询时） */
  readonly invalidateChannel: (channel: string) => void;
  /** 校验某个捕获的 client 是否仍为当前活跃连接 */
  readonly isCurrentClient: (reqClient: C) => boolean;
}

/**
 * 多节点异步请求过期守卫 Hook：
 * 统一替代各设置页手写 `clientRef.current === reqClient` 与 `seq === xxxSeqRef.current` 样板 `if`。
 */
export function useClientScope<C>(client: C | null): ClientScopeController<C> {
  const clientRef = useRef(client);
  clientRef.current = client;
  const channelSeqRef = useRef<Map<string, number>>(new Map());

  const isCurrentClient = useCallback((reqClient: C) => clientRef.current === reqClient, []);

  const invalidateChannel = useCallback((channel: string) => {
    const prev = channelSeqRef.current.get(channel) ?? 0;
    channelSeqRef.current.set(channel, prev + 1);
  }, []);

  const begin = useCallback((): ClientRunScope<C> | null => {
    const reqClient = clientRef.current;
    if (reqClient === null) return null;
    const isCurrent = () => clientRef.current === reqClient;
    return {
      client: reqClient,
      isCurrent,
      apply(fn) {
        if (!isCurrent()) return false;
        fn();
        return true;
      },
    };
  }, []);

  const beginChannel = useCallback((channel: string): ClientRunScope<C> | null => {
    const reqClient = clientRef.current;
    if (reqClient === null) return null;
    const seq = (channelSeqRef.current.get(channel) ?? 0) + 1;
    channelSeqRef.current.set(channel, seq);
    const isCurrent = () =>
      clientRef.current === reqClient && channelSeqRef.current.get(channel) === seq;
    return {
      client: reqClient,
      isCurrent,
      apply(fn) {
        if (!isCurrent()) return false;
        fn();
        return true;
      },
    };
  }, []);

  return useMemo(
    () => ({ begin, beginChannel, invalidateChannel, isCurrentClient }),
    [begin, beginChannel, invalidateChannel, isCurrentClient],
  );
}
