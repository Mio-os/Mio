# 本地第三方依赖盘点材料

结论见[本地第三方依赖盘点](../../docs/本地第三方依赖盘点.md)。本材料记录盘点证据，不是单测或运行验收结果。

`inventory-20261127.json` 保存当前文件身份、上游正式发布/npm 分支、比较范围与尚未核验的边界。实际下载的包、原始响应、源码归档和逐文件 diff 留在本机忽略目录 `.dsh-tmp/local-dependency-audit-20261126/`，不混入运行源码。

核对方法：

- 当前 JS/头文件读取版本标识；二进制及源码归档读取 SHA-256，与已有 NOTICE/官方资产摘要对照。
- Turndown 与官方 npm 7.2.0 归档中的 `package/dist/turndown.js` 逐字节相同，不靠文件大小推断版本。
- Live2D Framework 与固定 R3 归档比较，忽略换行符；Core 用 NDK llvm-objdump 静态读取三个 ABI 的 csmGetVersion，按本地 CubismFramework.cpp 的位掩码解码为 5.0.0，不在电脑或手机执行它。
- MCU 对固定 Kotlin 快照进行包名归一及 token 比较：字符串和字符字面量保留，移除普通/嵌套块注释和字符串外空白；代码 token 相同不等于运行性能或视觉已验。
- Tailwind 同时检查状态码与正文，HTTP 200 的报错脚本不当作有效 JIT 资产。

上游页面和 latest 标签会变化，复查时另存新日期记录；不要覆盖本轮快照，也不要把 npm 包版本、GitHub monorepo 其它子包版本或其它 Live2D 产品线的版本混用。
