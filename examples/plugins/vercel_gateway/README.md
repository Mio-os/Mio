# vercel_gateway — Vercel AI Gateway 联网检索插件（官方样例）

`vercel-gateway`（`v1.0.0`，插件清单见 [plugin.json](plugin.json)）基于 Mio Agent Plugins 1.0（QuickJS）构建，通过 Vercel AI Gateway 服务端检索工具提供公开网页搜索与指定网址内容摘要能力。

## 提供工具

- `vercel_search`：按搜索词（1–128 字符）检索公开网页，返回整理摘要与来源链接。
- `vercel_fetch`：读取指定 HTTP(S) 网址并返回内容摘要与来源链接。

## 插件配置

- `api_key`（密钥型，必填）：Vercel AI Gateway API Key。
- `model`（文本型，可选）：调度网关工具所用的模型 ID，默认 `alibaba/qwen3.7-flash`，可自定义为其他支持的模型。

## 权限范围

仅申请 Vercel AI Gateway 域名的细粒度 HTTP 访问白名单：`http:ai-gateway.vercel.sh`。

## 使用与同步

1. 在 Mio 插件管理界面导入同目录 `vercel_gateway.zip` 并启用插件，在插件设置中填写 `API Key`（及可选 `model`）。
2. 修改本目录源码后需同步重打包 `vercel_gateway.zip`，确保归档包与源码目录 100% 镜像一致。
