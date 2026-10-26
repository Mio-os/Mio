package com.mine.minechat.core.model

/**
 * 配置层作用域 = `config_snapshot.scope` 的取值（2026-10-26 配置层表落地）。
 *
 * 三层同一张表、同一份 payload schema（`SessionConfig` 整包 JSON）：
 *  - [GLOBAL]：**出厂种子**，全库唯一一行（`owner_id = ""`）。新建助手时读它一次并物化，
 *    此后改全局**不回溯**已有助手（重置换种子是显式动作）；
 *  - [ASSISTANT]：助手级配置（`owner_id` = assistant.id），会话创建时物化成会话行；
 *  - [SESSION]：会话级配置（`owner_id` = session.id），**运行期唯一真相源**
 *    （生成零引用链只读这一层，缺行 = 新聊天未落库态 ⇒ 整包回退助手一次）。
 *
 * 存库用 [name] 字面量（映射层钉死，改枚举名 = 编译期连带改迁移，不会像 JSON 键那样静默丢数据）。
 */
enum class ConfigScope { GLOBAL, ASSISTANT, SESSION }
