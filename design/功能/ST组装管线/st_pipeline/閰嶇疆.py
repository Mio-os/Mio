# -*- coding: utf-8 -*-
"""
═══════════════════════════════════════════════════════════════
  配置区 —— 你只需要改这个文件
═══════════════════════════════════════════════════════════════

四样挂载物，各自独立开关：
  ① 角色卡   （必需）
  ② 正则     （可选，三选一作用域）
  ③ 世界书   （可选，四种来源）
  ④ 预设     （可选）

依赖方向：全部挂在角色卡上。没角色卡直接报错退出。
"""
import os

# ══════════════════════════════════════════════════════════════
# ① 角色卡（必需）
# ══════════════════════════════════════════════════════════════
CARD = {
    'path': '/data/inputs/TGv3.2.json',

    # 硬校验：这些字段非空才能挂载，任一为空直接退出
    'require': ['name', 'first_mes'],

    # 是否自动把 V2 卡提成 V3（补 data 层 + extensions 默认值）
    # 开：V2 卡也能跑；关：严格按原样，V2 卡会在读取 data 时报错
    'normalize_v2': True,

    # 角色卡字段覆盖（留空字符串 = 不覆盖，用卡里的值）
    'override': {
        # 'name': '改个名',
        # 'description': '覆盖描述',
        # 'personality': '',
        # 'scenario': '',
    },
}

# ══════════════════════════════════════════════════════════════
# ② 正则（可选）—— 三个作用域，可同时挂
# ══════════════════════════════════════════════════════════════
REGEX = {
    # 角色卡内置正则：读 data.extensions.regex_scripts
    'from_card': True,

    # 预设内置正则：读预设的 extensions.regex_scripts
    'from_preset': True,

    # 全局正则：独立 JSON 文件（酒馆「扩展→正则→导出」得到）
    'global': {
        'enabled': False,
        'path': '',          # 例如 '/path/to/regex.json'
    },

    # 额外正则文件（列表，每个是 ST 正则数组 JSON）
    'extra_files': [
        # '/path/to/more_regex.json',
    ],

    # 是否真正执行正则（默认 False = 只登记不执行）
    # 说明：渲染类正则（状态栏/HTML 面板）执行了会把几十 KB HTML 灌进请求体
    'execute': False,

    # 执行时允许的作用域（placement 数字）
    # 0=已废弃 1=用户输入 2=AI输出 3=斜杠命令 5=世界书 6=推理块
    'execute_placements': [1, 5],

    # 只执行这些名字的正则（留空 = 全部）
    'only_names': [],
}

# ══════════════════════════════════════════════════════════════
# ③ 世界书（可选）—— 四种来源，按 ST 源码优先级合并
#    优先级：聊天绑定 > 人格绑定 > (角色 / 全局，按策略)
# ══════════════════════════════════════════════════════════════
WORLD_INFO = {
    # 角色卡内嵌世界书（data.character_book）
    'from_card': True,

    # 角色关联世界书（独立 lorebook 文件，对应 ST 里绑定的「主要知识书」）
    'character_bound': {
        'enabled': False,
        'path': '',          # 独立 lorebook .json
    },

    # 全局世界书（ST 里勾了「全局有效」的）
    'global': {
        'enabled': False,
        'path': '',          # 独立 lorebook .json
    },

    # 聊天绑定世界书（最高优先级）
    'chat': {
        'enabled': False,
        'path': '',
    },

    # 人格绑定世界书（第二优先）
    'persona': {
        'enabled': False,
        'path': '',
    },

    # 合并策略：evenly / character_first / global_first
    # evenly  = 角色 + 全局 混在一起统一排序（ST 默认）
    # character_first = 角色条目全排前面
    # global_first    = 全局条目全排前面
    'strategy': 'evenly',

    # 排序方向：True = order 小的在前（"越小越往上"）
    # 源码 sortFn 是降序，但那用于扫描/预算优先级；文本拼接用升序
    'sort_ascending': True,

    # 同 order 时的兜底排序：'uid_desc'（数组逆序/UI从上到下）或 'uid_asc'
    'tie_break': 'uid_desc',

    # 手动覆盖某些条目的注入位置（卡导出时 position 可能塌缩成 0）
    # 格式：{条目 id: position 数字}
    'position_overrides': {
        # 2: 4,   # 强制 id2 走 @深度
    },

    # 是否只取 enabled 的条目
    'only_enabled': True,

    # 是否做激活扫描（源码 checkWorldInfo 行为）：
    #   常驻(constant) → 直接激活
    #   无关键词且非常驻 → 【跳过】（源码 'has no keys defined, skipped'）
    #   有关键词 → 拿聊天历史当扫描文本做匹配
    # 关掉 = 所有 enabled 条目无条件注入（不推荐，非源码行为）
    'do_activation': True,

    # 是否把 constant(常驻) 条目无条件计入（忽略触发词）
    'constant_always': True,
}

# ══════════════════════════════════════════════════════════════
# ④ 预设（可选）
# ══════════════════════════════════════════════════════════════
PRESET = {
    'enabled': True,
    'path': '/data/inputs/夏瑾+Pro+比邻星+1.90.json',

    # 用哪一组 order：100000=单角色，100001=群聊/全局
    'group_id': 100001,

    # 只取 order 里 enabled=true 的项
    'only_enabled': True,

    # 采样参数是否从预设透传（关闭则用下面 SAMPLING 的手动值）
    'use_preset_sampling': True,
}

# ══════════════════════════════════════════════════════════════
# 聊天历史（独立文件）
# ══════════════════════════════════════════════════════════════
CHAT_HISTORY = {
    'path': 'chat_history.json',      # 相对 运行.py 所在目录

    # 找不到该文件时：True=自动生成（只含开场白），False=报错
    'auto_create': True,
}

# ══════════════════════════════════════════════════════════════
# 请求 / 输出
# ══════════════════════════════════════════════════════════════
REQUEST = {
    'model': 'YOUR_MODEL_ID',     # 预设里没有 model，必须自己填

    # 手动采样参数（PRESET.use_preset_sampling=False 时生效）
    'temperature': 1.0,
    'max_tokens': 2048,
    'stream': False,

    # system 消息合并：True=连续 system 合并成一条（跟随预设 squash_system_messages）
    'squash_system': None,        # None=跟随预设，True/False=强制

    # 合并时的连接符（标准答案是单个 \n）
    'squash_separator': '\n',

    # 空内容消息是否跳过
    'drop_empty': True,
}

# 扩展提示词（深度注入项，对应 ST 的 setExtensionPrompt）
# 这几项默认都是关的，需要时填内容
EXTENSION_PROMPTS = {
    '1_memory': '',              # 摘要/记忆
    '2_floating_prompt': '',     # 作者注释
    '3_vectors': '',             # 向量记忆
    '4_vectors_data_bank': '',   # 向量数据库
    'chromadb': '',              # Smart Context（遗留）
}

# 输出路径（相对 运行.py 所在目录）
OUTPUT = {
    'request_body': '请求体.json',
    'expanded': '请求体_展开版.json',
    'report': '组装报告.json',
}

# 是否打印详细过程
VERBOSE = True
