# Live2D SDK 溯源

- alive2d 的 Java/JNI 与 C++ 封装取自 [MineAvata](https://github.com/Mr060805/MineAvata)（原基线 `680111a`，后续同步 10-float 本体包络与可见部件边界 `getDrawableBounds`），上游为 [EasyLive2D/alive2d](https://github.com/EasyLive2D/alive2d) 提交 `f948836`。保留原包名供 JNI 绑定。
- 本地 Framework 与官方 Native `5-r.3` 归档的 161 个文件比较，160 个忽略换行后相同，`src/Effect/CubismBreath.cpp` 保留项目差异；不能按无修改 SDK 整树覆盖。
- 本地 Core 三个 ABI 的 `csmGetVersion` 静态返回值均为 `0x05000000`，依 Framework 的位掩码即 **5.0.0**；只反汇编读取，不执行库。纹理加载包含的 `stb_image.h` 为 **2.34**（上游提交 `1da9ade1e66195252114f5da497f244704a6c58d`，278,442 字节，SHA-256 `dfc2aadda6295f67f677587773f25e5bf8c8ad427ed0db7c518525c91e72e020`）。
- 当前身份核对与新版边界见[本地第三方依赖盘点](../../design/docs/本地第三方依赖盘点.md)；SDK 本体维持 R3，仅升级单头文件 `stb_image.h`。
- Cubism Framework 和 Android Cubism Core 静态库各自沿用 SDK 附带许可，见 `src/main/cpp/Live2D/Framework/LICENSE.md` 与 `src/main/cpp/Live2D/Core/LICENSE.md`。
- 本模块编译 Android ABI arm64-v8a、x86、x86_64。模型由用户导入。
- Mio 适配位于 CMake 接入和 JNI 模型加载错误回报。NDK 28.2.13676358 与 CMake 3.22.1 将各架构 Cubism Core 静态库与 Framework 链接为 `libalive2d.so`。

| Cubism Core ABI | SDK 静态库 SHA-256 |
|---|---|
| arm64-v8a | `7f208de348b5b1b190b72295bacbc7698251ece15337e5fe0421deb038156633` |
| x86 | `c6498d05e30605ceaf3a2e09db6dbe319e3b1242cd7f92f04b4066278630a9ef` |
| x86_64 | `4f5575dff620868594c35d723a1be82bdf04841e33042cac2ad26831116525e2` |

Copyright 2026 MineAvata contributors. The MineAvata changes are under Apache License 2.0. See `LICENSE-MineAvata`.
