// Shizuku UserService 接口（M3 ADB 通道）：在 shell uid 进程里执行单条命令。
// AIDL 规矩：事务码要么全方法都配要么都不配——exec 配 1；destroy = Shizuku 解绑终止事务
// （AIDL 固定码 16777114，框架侧即 16777115）。
package com.mine.mio.core.mobile;

interface IMobileShellService {
    String exec(String command, int timeoutMs) = 1;
    String execInDir(String command, String cwd, int timeoutMs) = 2;

    void destroy() = 16777114;
}
