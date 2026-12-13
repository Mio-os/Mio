-keep class com.mine.mio.platform.rustcore.MioRustNative { *; }
-keep class com.mine.mio.platform.rustcore.RustServerStartResult { *; }
-keep class com.mine.mio.platform.rustcore.RustServerStartResult$** { *; }
-keep class com.mine.mio.platform.rustcore.AndroidRustHostBridge {
    public java.lang.String dispatch(java.lang.String, java.lang.String, java.lang.String);
}
