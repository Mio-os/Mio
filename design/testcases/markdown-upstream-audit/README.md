# Markdown 上游补丁对拍

本材料用于决定旧补丁是否仍需保留，当前结论见[补丁核对报告](../../docs/渲染/Markdown上游补丁核对.md)。不接入常规测试源集，不修改解析器或 UI。

- `cases.json`：27 个公开合成样本，包含 CJK 强调、段落/引用表格、货币、公式、HTML 和三个崩溃边界。
- `MarkdownAudit.java`：同一反射入口，在独立 JVM 中读取各解析器的 AST 和默认 HTML 输出，并检查来源钩子接口。
- `run.py`：编译记录器、运行两份 artifact，生成完整对拍结果。工具退出成功只表示记录完整，不代表行为符合 Mio 约定。
- `observations-20261126.json`：升级前的 27 对输出和 artifact 哈希；本地 24 项能解析、3 项抛异常，上游 27 项能解析，但有 CJK/公式策略等行为差异。
- `inventory-20261126.json`：本地全部 100 个 vendor 文件与旧基线的核对、18 个有改动的文件、发布源包及 master 静态核对范围。

先生成当前本地解析器 runtime JAR（不生成 APK）：

```powershell
.\gradlew.bat :core:renderengine:bundleLibRuntimeToJarDebug
```

准备 Maven Central 的 `org.jetbrains:markdown-jvm:0.7.18` JAR 及本地 Kotlin stdlib JAR，再在仓库根运行：

```powershell
python design/testcases/markdown-upstream-audit/run.py --local-jar core/renderengine/build/intermediates/runtime_library_classes_jar/debug/bundleLibRuntimeToJarDebug/classes.jar --upstream-jar <markdown-jvm-0.7.18.jar> --stdlib-jar <kotlin-stdlib.jar>
```

示例中的尖括号参数替换为实际文件路径。构建输出若由本机 init 脚本重定向，使用实际产物路径；不存在的文件、空用例或观察数量不全会报错。

升级前对拍使用 JDK 21、Kotlin stdlib 2.4.10、Maven Central 0.7.18 原包与当时 vendored 解析器的已编译 JAR。当时产物来自 `7415fbd25` 加既有工作区；vendor 源码相对该提交无未提交修改。master 仅作固定提交的静态核对，没有编译执行。不含 Compose、Android API 26 设备、模板再生成、整页渲染或性能验收；27 次解析成功不能冒充这些验收。

## 升级后的核验

当前实现与回归结论见[解析器升级验证](../../docs/渲染/Markdown解析器升级验证.md)，旧清单与旧观察作为升级前快照保留。

- `upgrade-inventory-20261126.json`：0.7.18 发布源包与仓库提交的 102 文件对应、当前 105 个 vendor 文件指纹与必要适配。
- `upgrade-observations-20261126.json`：同一记录器对拍升级后本地产物与官方二进制，27 对均可解析；6 处 HTML 差异分别属于中文强调与公式单入口约定。`local` 指升级后的产物。
- `upgrade-validation-20261126.json`：本轮最终测试套件、用例名、数量与 XML 指纹，以及编译、门禁与 lint 证据；没有把逐个输入数量冒充单测数量。

复跑仍用上方入口，把 `--local-jar` 指向当前源码构建的产物，并显式指定新的 `--output-dir`；不覆盖两份已保存的观察。新源码来源是发布源包，flex/Ruby 是逐文件对应提交中的原版；没有执行 JFlex 再生成，不宣称整个生成工具链通过。
