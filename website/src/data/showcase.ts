export interface NodeDemoStep {
  tool: string;
  detail: string;
  status: string;
  guarded?: boolean;
}

export interface NodeCapabilityTag {
  label: string;
  enabled: boolean;
}

export interface NodeShowcasePreset {
  id: "windows" | "android" | "linux";
  tabLabel: string;
  icon: "windows" | "android" | "server";
  runtime: string;
  endpoint: string;
  prompt: string;
  steps: NodeDemoStep[];
  reply: string;
  capabilities: NodeCapabilityTag[];
}

export interface ArchitecturePillar {
  icon: "cpu" | "shield" | "database" | "puzzle";
  title: string;
  description: string;
}

export const NODE_PRESETS: NodeShowcasePreset[] = [
  {
    id: "windows",
    tabLabel: "本机 Windows",
    icon: "windows",
    runtime: "Tauri 2 便携版 · 内置 mio-server-rs.exe",
    endpoint: "127.0.0.1 · /api/v1/info",
    prompt: "扫描项目里所有未处理的 TODO，并帮我起一个本地检查命令。",
    steps: [
      {
        tool: "workenv_grep",
        detail: "在工作区检索 TODO/FIXME，命中 6 处代码位置",
        status: "已完成",
      },
      {
        tool: "workenv_shell",
        detail: "AppContainer 工作区沙箱执行 cargo check",
        status: "两步审批通过",
        guarded: true,
      },
    ],
    reply:
      "已按优先级归类 6 处 TODO 并生成可回滚的 Shadow-Git 检查点，改动记录和上下文均留在 data\\mio-core\\ 本地库中。",
    capabilities: [
      { label: "AppContainer 沙箱", enabled: true },
      { label: "CDP 浏览器控制", enabled: true },
      { label: "本地工作区", enabled: true },
      { label: "PRoot 容器", enabled: false },
    ],
  },
  {
    id: "android",
    tabLabel: "随身 Android",
    icon: "android",
    runtime: "主进程直嵌 libmio_ffi.so · 16KB 对齐",
    endpoint: "loopback / LAN · /api/v1/info",
    prompt: "汇总今天收到的重要通知，并在 PRoot 里把笔记同步成 Markdown。",
    steps: [
      {
        tool: "device_read_notifications",
        detail: "经 9 域 JNI 桥读取本机通知并过滤低优先级消息",
        status: "已完成",
      },
      {
        tool: "workenv_shell (proot)",
        detail: "在隔离 Linux 容器整理日报并写入工作区",
        status: "已完成",
      },
    ],
    reply:
      "已提炼 3 条待办事项写入今日文档；开启局域网开关后，电脑端也能直接连入这台手机节点续聊。",
    capabilities: [
      { label: "PRoot Linux 容器", enabled: true },
      { label: "无障碍与设备控制", enabled: true },
      { label: "Android 流体云", enabled: true },
      { label: "Win32 UIA", enabled: false },
    ],
  },
  {
    id: "linux",
    tabLabel: "自有节点",
    icon: "server",
    runtime: "独立无头服务 mio-server-rs · 随时多端直连",
    endpoint: "LAN / 自建域名 · SSE Delta",
    prompt: "查一下知识库里的部署手册，并定时每天早 9 点检查磁盘余量。",
    steps: [
      {
        tool: "knowledge_search",
        detail: "FTS5 + 精确向量余弦混合检索本地 knowledge.db",
        status: "已完成",
      },
      {
        tool: "schedule_create",
        detail: "登记每日 09:00 自动化巡检任务（Landlock 隔离）",
        status: "已生效",
        guarded: true,
      },
    ],
    reply:
      "已从本地知识库定位部署章节并启用定时巡检，手机和电脑切换至该节点即可同步查看实时执行轨迹。",
    capabilities: [
      { label: "Landlock / bwrap", enabled: true },
      { label: "Web 口令锁屏", enabled: true },
      { label: "7 触发器自动化", enabled: true },
      { label: "桌面悬浮窗", enabled: false },
    ],
  },
];

export const ARCHITECTURE_PILLARS: ArchitecturePillar[] = [
  {
    icon: "cpu",
    title: "一颗 Rust 真核，手机、电脑与服务器共用同一套协议",
    description:
      "同一份 Rust 内核分别以 Android 主进程直嵌动态库（libmio_ffi.so）、Windows 绿色便携版内置 Sidecar 与独立无头服务三种形态运行。任意端的外壳都能按目标节点上报的 nodeCapabilities 动态适配功能。",
  },
  {
    icon: "shield",
    title: "原生 OS 沙箱隔离与高危操作两步审批",
    description:
      "97 件内置工具覆盖代码读写、Shadow-Git 检查点、Shell 与后台作业、CDP 浏览器自动化及手机设备控制。按平台分别启用 Windows AppContainer、Linux Landlock/bwrap 与 Android PRoot 物理隔离，破坏性命令必须经你明确确认。",
  },
  {
    icon: "database",
    title: "本地三库持久化、混合检索与多模型自由接入",
    description:
      "对话、知识库与长期记忆分别落盘至本机 mio.db、knowledge.db 与 memory.db，API Key 全程 AES-256-GCM 加密。原生兼容 Claude、OpenAI Chat / Responses、Gemini 等 5 套协议，并内置 162K 三层上下文漏斗。",
  },
  {
    icon: "puzzle",
    title: "开放 Agent 插件 1.0、钩子、技能与 MCP 运行时",
    description:
      "支持基于 QuickJS / Daemon 沙盒运行的 Agent Plugins 1.0.0（107 项 mio.* 能力与分级权限）、工作区 .mio/hooks.json 生命周期钩子、统一 SKILL.md 技能以及支持 4 种传输与 OAuth 2.1 的 MCP 运行时。",
  },
];
