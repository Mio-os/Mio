export interface StageNodePreset {
  id: "windows" | "android" | "linux";
  label: string;
  shortLabel: string;
  icon: "windows" | "android" | "server";
  endpoint: string;
  statusTitle: string;
  statusSub: string;
  taskLabel: string;
  taskCode: string;
  taskTitle: string;
  taskDesc: string;
  engineLabel: string;
  engineMetric: string;
  engineDesc: string;
  capabilities: string[];
  phoneTitle: string;
  phoneMeta: string;
  phoneSyncLabel: string;
}

export interface SyncPlatformItem {
  icon: "windows" | "android" | "server";
  title: string;
  description: string;
  tag: string;
}

export const STAGE_NODES: StageNodePreset[] = [
  {
    id: "windows",
    label: "本机 Windows",
    shortLabel: "Windows",
    icon: "windows",
    endpoint: "127.0.0.1 · Local Core",
    statusTitle: "本地沙箱执行完成 · 3 个本地数据库已加密",
    statusSub: "AppContainer 隔离工作区校验通过，全部记录保存在本地 data\\ 目录",
    taskLabel: "工作区 Agent",
    taskCode: "Shadow-Git",
    taskTitle: "代码审查与自动检查点已就绪",
    taskDesc: "高危命令经两步确认后在隔离目录内运行，支持随时一键回滚。",
    engineLabel: "本机引擎",
    engineMetric: "~70ms 冷启",
    engineDesc: "Rust Sidecar 原生直连，零云端托管开销。",
    capabilities: ["AppContainer 沙箱", "CDP 浏览器控制", "本地三库加密"],
    phoneTitle: "本地沙箱执行完成\n3 个本地数据库已加密",
    phoneMeta: "同步自 本机 Windows",
    phoneSyncLabel: "局域网实时同步",
  },
  {
    id: "android",
    label: "随身 Android",
    shortLabel: "Android",
    icon: "android",
    endpoint: "libmio_ffi.so · On-Device",
    statusTitle: "手机端本地真核已就绪 · 离线也可持续工作",
    statusSub: "主进程直嵌 Rust 动态库，无需依赖电脑或远端服务器",
    taskLabel: "随身自动化",
    taskCode: "PRoot Linux",
    taskTitle: "今日待办与笔记已在本地容器整理完成",
    taskDesc: "结合本机通知与隔离 Linux 容器自动归档，敏感数据绝不离开手机。",
    engineLabel: "移动端真核",
    engineMetric: "ARM64 直嵌",
    engineDesc: "单库直嵌主进程，支持一键共享为局域网节点。",
    capabilities: ["PRoot Linux 容器", "无障碍设备控制", "局域网节点共享"],
    phoneTitle: "手机本地真核运行中\n对话与记忆全留本机",
    phoneMeta: "libmio_ffi.so · 本地直连",
    phoneSyncLabel: "Android 原生在线",
  },
  {
    id: "linux",
    label: "自有节点",
    shortLabel: "自有节点",
    icon: "server",
    endpoint: "Private Host · SSE Delta",
    statusTitle: "自有节点在线 · 定时巡检与知识库随时直连",
    statusSub: "Landlock 进程沙箱常驻运行，手机与电脑随时接入同一上下文",
    taskLabel: "后台巡检",
    taskCode: "Landlock",
    taskTitle: "每日自动化巡检与本地知识检索已启用",
    taskDesc: "在私有主机上持续执行周期任务，结果实时同步至所有在线设备。",
    engineLabel: "无头引擎",
    engineMetric: "全天候在线",
    engineDesc: "单一二进制独立部署，全端共享混合检索知识库。",
    capabilities: ["Landlock 隔离", "混合向量知识库", "跨端上下文续聊"],
    phoneTitle: "已接入自有 Linux 节点\n执行轨迹实时同步",
    phoneMeta: "Private Host · 端到端连接",
    phoneSyncLabel: "跨端直连已同步",
  },
];

export const SYNC_PLATFORMS: SyncPlatformItem[] = [
  {
    icon: "windows",
    title: "Windows 绿色便携版",
    description:
      "免安装解压即用，内置独立 Rust Sidecar 引擎。全部配置、对话记录与知识库保存在目录 data\\ 内，换机拷走即恢复。",
    tag: "Windows 10 / 11 x64 · 绿色便携",
  },
  {
    icon: "android",
    title: "Android 随身客户端",
    description:
      "主进程直嵌 Rust 真核，自带隔离 Linux 容器与系统自动化能力。开启局域网共享后，电脑也能直接连入手机节点。",
    tag: "Android 8.0+ · ARM64",
  },
  {
    icon: "server",
    title: "自有 Linux 无头节点",
    description:
      "可部署在家庭主机或私有服务器，手机与电脑共用同一份长期记忆与知识库，始终保持单一事实源。",
    tag: "mio-server-rs · 私有部署",
  },
];
