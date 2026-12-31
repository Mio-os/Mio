# hanime — Hanime1 动漫检索插件（官方样例）

`hanime`（`v1.0.0`，插件清单见 [plugin.json](plugin.json)）基于 Mio Agent Plugins 1.0（QuickJS）构建，提供 Hanime1 站点条件筛选搜索与视频详情、播放直链解析能力。

## 提供工具

- `hanime_search`：支持按关键词、类型、排序、时长与分页筛选浏览视频列表。
- `hanime_details`：按视频链接或纯数字 ID 获取标题、简介与播放直链。

## 插件配置

- `cookie`（密钥型，可选）：当站点触发 Cloudflare 防护（HTTP 403 / 503）时，在插件设置中填入包含 `cf_clearance` 的浏览器 Cookie 即可继续抓取。

## 权限范围

仅申请 Hanime1 域名的细粒度 HTTP 访问白名单：`http:hanime1.me`、`http:www.hanime1.me`。

## 使用与同步

1. 在 Mio 插件管理界面导入同目录 `hanime.zip` 并启用插件，按需在插件配置中填写 Cookie。
2. 修改本目录源码后需同步重打包 `hanime.zip`，确保归档包与源码目录 100% 镜像一致。
