# Live2D SDK 溯源

- alive2d 的 Java/JNI 与 C++ 封装取自 [MineAvata](https://github.com/Mr060805/MineAvata)（原基线 `680111a`，后续同步 10-float 本体包络与可见部件边界 `getDrawableBounds`），上游为 [EasyLive2D/alive2d](https://github.com/EasyLive2D/alive2d) 提交 `f948836`。保留原包名供 JNI 绑定。
- Cubism Framework 和 Android Cubism Core 静态库各自沿用 SDK 附带许可，见 `src/main/cpp/Live2D/Framework/LICENSE.md` 与 `src/main/cpp/Live2D/Core/LICENSE.md`。
- 本模块编译 Android ABI arm64-v8a、x86、x86_64。模型由用户导入。
- MineChat 适配位于 CMake 接入和 JNI 模型加载错误回报。NDK 28.2.13676358 与 CMake 3.22.1 将各架构 Cubism Core 静态库与 Framework 链接为 `libalive2d.so`。

| Cubism Core ABI | SDK 静态库 SHA-256 |
|---|---|
| arm64-v8a | `7f208de348b5b1b190b72295bacbc7698251ece15337e5fe0421deb038156633` |
| x86 | `c6498d05e30605ceaf3a2e09db6dbe319e3b1242cd7f92f04b4066278630a9ef` |
| x86_64 | `4f5575dff620868594c35d723a1be82bdf04841e33042cac2ad26831116525e2` |

Copyright 2026 MineAvata contributors. The MineAvata changes are under Apache License 2.0. See `LICENSE-MineAvata`.
