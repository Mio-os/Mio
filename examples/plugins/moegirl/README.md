# moegirl — 萌娘百科检索插件（官方样例）

`moegirl`（`v1.0.0`，插件清单见 [plugin.json](plugin.json)）基于 Mio Agent Plugins 1.0（QuickJS）构建，提供萌娘百科 MediaWiki API 检索、页面正文与目录阅读、以及指定章节/模板提取能力。

## 提供工具

- `moegirl_search`：按关键词搜索萌娘百科条目，返回标题、页面 ID、链接与摘要。
- `moegirl_page`：按 `pageid` 或 `title` 读取条目 Wikitext，自动清洗为易读格式并附带页面目录。
- `moegirl_sections`：按 `section_titles` 或 `template_names` 精准提取页面中的指定段落或模板。

## 权限范围

仅申请萌娘百科域名的细粒度 HTTP 访问白名单：`http:moegirl.icu`、`http:zh.moegirl.org.cn`、`http:mzh.moegirl.org.cn`。

## 使用与同步

1. 在 Mio 插件管理界面导入同目录 `moegirl.zip` 并启用插件，即可在会话中按需调用上述工具。
2. 修改本目录源码后需同步重打包 `moegirl.zip`，确保归档包与源码目录 100% 镜像一致。
