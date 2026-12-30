# telegram_bot — Telegram 全能远程终端（官方样例）

`telegram-bot`（`v4.0.0`，插件配置见 [plugin.json](plugin.json)）展示基于 Mio Agent Plugins 1.0 构建 Telegram 远程终端的完整范式：统一信号灯驱动，支持私聊/群聊/话题、绑定会话自动化回复自动回推、运行中智能插话、远程控制指令、引用回复与多图相册、识图/文档/语音转写与语音条回复（TTS），以及 AI 主动推送工具。

## 使用与同步

1. 在 Mio 插件管理界面导入同目录 `telegram_bot.zip` 并启用插件，按插件配置表单填写 Bot Token 与绑定目标会话。
2. 修改本目录源码后需同步重打包 `telegram_bot.zip`，确保归档包与源码目录 100% 镜像一致。
