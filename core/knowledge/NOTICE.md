# USearch 溯源

`src/main/cpp/vendor/usearch-2.26.6.zip` 是 GitHub 上游 [v2.26.6 源码归档](https://codeload.github.com/unum-cloud/USearch/zip/refs/tags/v2.26.6)，许可为 Apache-2.0。源码原样入库，构建时从归档编译 `c/lib.cpp` 及所需头文件。

归档 SHA-256 为 `a7cafca63be305190fe65189132fffcaad98374d5391cbdd00e6eb9b693ea8a1`。CMake 校验归档后解包。USearch 的许可证全文随 APK 位于 `assets/LICENSES/USearch-Apache-2.0.txt`。

Android JNI 由 NDK 28.2.13676358 与 CMake 3.22.1 从源码构建，产物为 `libminechat_usearch.so`。使用上游 portable C++ 路径，关闭 NumKong 和 OpenMP。ABI 为 arm64-v8a、armeabi-v7a、x86、x86_64。包装层 `usearch_jni.cpp` 归 MineChat，绑定初始化、构建、mmap、查询和关闭。

验包确认各 ABI 的共享库与许可证均随包，arm64-v8a 和 x86_64 的 ELF LOAD 段均按 16 KiB 对齐。
