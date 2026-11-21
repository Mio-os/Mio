# ComfyUI 图片与视频工作流方案

2026-11-19 · #100 · 设计稿。下列文件、接口与验收项均为拟实施内容。基线为 MineChat 的 Seedance／HappyHorse 视频链路，以及本地 ComfyUI 的 d5d59c401 和其锁定的前端 v1.59.6。

## 1. 两个业务入口，一套工作流编辑能力

| | 图片生成 | 视频生成 |
|---|---|---|
| 创建 | 设置 → 提供商 → 图片生成 → ＋ → ComfyUI | 设置 → 提供商 → 视频生成 → ＋ → ComfyUI |
| 绑定 | 当前运行的 advancedImageProfileId | 当前运行的 videoProfileId |
| 发起 / 查询 | generate_image_advanced；长任务可用 get_image_task 查本次图片任务 | generate_video / get_video_task |
| 交付 | 选定图片输出，写入现有图库，在图片最近作品和 Chat 中展示 | 选定视频输出，写入视频作品库，在视频列表或 Chat 任务卡播放 |

每条配置独立保存名称、实例基础地址、可选鉴权和工作流。用户可给两条配置手填相同地址，也可分别导入同一个文件。两侧的记录、凭据、绑定和作品各自归属。设置负责配置和测试，正式作品由运行入口发布。简单生图继续走通用 IMAGE。页面不增加 ComfyUI 总入口。

新建配置后，打开编辑器可选「空白搭建」或「导入 JSON」。草稿可随时保存；运行需要选定一个本业务的输出。图片节点可以作为视频图的输入或中间步骤。用户选哪一个业务，在创建时就已确定。

## 2. 首批节点库固定为 18 种官方 class_type

| 序号 | 官方节点 | 在首版中的作用 |
|---|---|---|
| 1 | CheckpointLoaderSimple | 单文件 SD checkpoint，输出 MODEL、CLIP、VAE |
| 2 | CLIPTextEncode | 正、负提示词编码，一种节点可放两次 |
| 3 | EmptyLatentImage | 文生图画幅和初始 latent |
| 4 | KSampler | 对图像或视频 latent 采样 |
| 5 | VAEDecode | 把采样结果解码为图像或帧序列 |
| 6 | SaveImage | 图片最终输出 |
| 7 | LoadImage | 上传图片或读取实例已有的输入图片 |
| 8 | VAEEncode | 图生图的输入编码 |
| 9 | UNETLoader | 加载 Wan 的独立扩散模型 |
| 10 | CLIPLoader | 加载 Wan 文本编码器，类型选 wan |
| 11 | VAELoader | 加载 Wan 对应 VAE |
| 12 | ModelSamplingSD3 | 按 Wan 参考图配置模型采样偏移 |
| 13 | EmptyHunyuanLatentVideo | Wan 2.1 文生视频的宽、高、帧数和初始 latent |
| 14 | CLIPVisionLoader | 加载首帧用视觉编码器 |
| 15 | CLIPVisionEncode | 编码首帧视觉特征 |
| 16 | WanImageToVideo | 将首帧、正负条件与 VAE 转成视频采样输入 |
| 17 | CreateVideo | 将解码帧与 fps 合成 VIDEO |
| 18 | SaveVideo | 把 VIDEO 保存为选定容器和编码 |

模型文件、采样器和枚举从当前实例的节点定义读取；离线可打开草稿。首批从零搭建覆盖 SD 1.5 兼容 checkpoint 和 Wan 2.1。18 指工具箱中的节点种类，画布可重复放置。模板参数是编辑器叠加的映射，不占这 18 项，也不发送为服务端节点。

### 四个独立验收用例（本轮采用模拟服务，不启动 GPU）

| 用例 | 注入的输入与预期检查 | 目标作品 |
|---|---|---|
| T2I 文生图 | 提示词 → 文本编码，空图像 latent 进入采样 | 图片库一张图片 |
| I2I 图生图 | 原图上传 → VAEEncode → 采样器，检查 denoise 整图重绘强度 | 图片库一张图片 |
| T2V 文生视频 | 文本条件、空视频 latent、帧数和 fps | 视频库一条 MP4 |
| I2V 图生视频 | 首帧上传并接入视觉编码及 Wan 条件，三个输出进入采样 | 视频库一条 MP4 |

每例从空白图搭建官方节点，分别验证上传、提交、状态查询、最终节点选择和下载。按本轮裁定，以 HTTP 回环替代下文第 7 节原拟的 GPU 实例联验。图片和视频按各自业务发布。

### 接线参考

1. **文生图**。CheckpointLoaderSimple 的 CLIP 分两路进 CLIPTextEncode，正、负输出接 KSampler 的 positive 和 negative；MODEL 接 model，EmptyLatentImage 接 latent_image。采样结果接 VAEDecode，同一 checkpoint 的 VAE 接其 vae，最后接 SaveImage。烟测用单张 512 × 512。图生图变体用 LoadImage → VAEEncode 替换空 latent，给 VAEEncode 接同一个 VAE，并调整 denoise。
2. **文生视频**。用 UNETLoader 选 Wan 2.1 T2V，接 ModelSamplingSD3 → KSampler.model；CLIPLoader 选对应 UMT5，接两路 CLIPTextEncode → 正负条件；EmptyHunyuanLatentVideo → latent_image。采样后 VAEDecode 与 Wan VAELoader 配对，图像序列 → CreateVideo → SaveVideo。首个样本固定 seed、batch 1、33 帧、16 fps、MP4/H.264。分辨率、shift 和采样设置随选定官方示例与模型记录。
3. **首帧图生视频**。换 Wan 2.1 I2V 对应模型。LoadImage 同时接 WanImageToVideo.start_image 和 CLIPVisionEncode.image；CLIPVisionLoader 接视觉编码器，视觉输出接 WanImageToVideo.clip_vision_output。Wan VAE 和两路文本条件也接 WanImageToVideo。其 positive、negative、latent 三个输出分别接 KSampler；后半段沿用文生视频。用户传一张首帧，最终交付仍是一条视频。

这些是接线与验收基线；实际生成留待施工阶段用有对应模型的实例验证。[官方 Wan 2.1 工作流与模型依赖](https://comfyanonymous.github.io/ComfyUI_examples/wan/) · [WanImageToVideo 源码](https://github.com/Comfy-Org/ComfyUI/blob/d5d59c4011312df6b3a4241fb48c045289ad9441/comfy_extras/nodes_wan.py#L19-L49) · [视频节点源码](https://github.com/Comfy-Org/ComfyUI/blob/d5d59c4011312df6b3a4241fb48c045289ad9441/comfy_extras/nodes_video.py#L137-L235)

## 3. 一份文件导入，两种方向均可编辑

| 输入 | 打开画布 | 生成请求 |
|---|---|---|
| 画布 JSON，首批支持官方 0.4 与 1.0 | 识别版本，按原 ID、坐标、尺寸、组和连接恢复；保存未识别的节点、属性与扩展字段 | 根据节点实例定义把具名参数与控件值对应，按输入名写上游 ID 与输出序号。处理有明确语义的跳过、旁路、虚拟节点和子图展开；无法可靠转换的部分保留在草稿中，按节点提示 |
| API JSON，以节点 ID 索引 class_type 与 inputs | 先建节点，再接引用；按依赖层次从左至右分列，同层稳定排序。首次自动排版后保存用户布局 | 保留导入的执行字段；只改用户触及的值和线，删除节点时同步删除相连引用。保留字面数组包装、字符串 ID、扩展字段和元数据 |

编辑器同时保存原始 JSON、可编辑布局及执行映射。只移动卡片不会改请求。字段用结构化值写回；已连线的输入显示来源，解除连接后才直接填写常量。导出的画布保留布局，可生成执行图时也可导出 API JSON。API 单文件不包含的原始分组或子图外观，按其现有执行结构展示。

「＋」始终只有上述 18 种。导入的第三方或未内置官方节点用通用卡片展示已有名称、端口、连接与参数；实例有定义就补全字段类型与枚举。可移动、改已知值、接已知端口、删节点。删除后的撤销可恢复本次操作；新增菜单不给该类型入口。无需本机安装或执行第三方前端脚本。

运行只看这张工作流和用户的实例。服务端装有节点、执行数据完整即可提交。若仅有画布文件，遇到依赖自定义 JavaScript 序列化的字段，可补同一版本的 API 导出；按节点 ID、类型和连线对应，能确定的部分继续编辑。无法对应的局部直接标明，避免静默丢值或拿旧请求执行新图。服务端缺节点时引用其节点错误；不给普通导入额外加审批、安装向导或全库扫描。[画布格式](https://docs.comfy.org/specs/workflow_json) · [官方前端构造请求](https://github.com/Comfy-Org/ComfyUI_frontend/blob/v1.59.6/src/utils/executionUtil.ts#L62-L206) · [API 导入与排版](https://github.com/Comfy-Org/ComfyUI_frontend/blob/v1.59.6/src/scripts/app.ts#L2398-L2601)

## 4. 参数封装和三个入口

长按字段「暴露为调用参数」，或从参数面板连到目标字段。每项保存稳定键、展示名、类型、说明、必填或默认值、目标节点 ID 和字段路径。首批支持文本、整数、小数、布尔、枚举、单张图片引用。同一个键可以写入多个类型兼容的字段；一个目标只有一个对外参数来源。已连线的输入优先去上游暴露实际控制字段。删除字段所在节点时标出失效映射，用户可重连或移除。未暴露字段沿用图内值；seed 的固定或每任务随机由模板指定，实际采用的 seed 写入任务快照。

例如「首帧运镜」只公开 prompt、first_frame 和可选 seed。前两者分别映射到文本编码节点的 text 和 LoadImage.image，seed 映射到 KSampler.seed。运行时把附件引用上传到该配置的实例，使用服务端回传的文件名和子目录。Tool Call 传媒体引用，创作库用选图器，两个入口产出相同的类型化参数。保存节点与成片格式由模板作者指定。

- **Chat** 按当前运行的图片或视频绑定，为已有工具名生成这一次的 JSON Schema。每轮的发现、声明和调用使用同一配置版本，避免两个助手的同名工具串参数。普通模型和其他厂商沿用原工具参数。ComfyUI 图片排队时返回图片任务回执，完成后挂回图片与会话；现有同步高级生图提供商继续直接返回图片。
- **流程图** 沿用流程 Chat 节点的运行配置，经相同 Tool Call 和调用身份提交。需要把产物交给下一节点时使用完成后的作品引用；保存任务 ID，只查询该任务。定义映射与调用去重规则复用 Chat 服务。外层流程业务图与内层 ComfyUI 数据图分别保存和执行。
- **创作库** 在图片来源的「图片配置」组选图配置，在视频来源中选视频配置。根据该配置的同一参数定义绘制表单，直接调用对应业务服务。选择器、产物和最近作品均按当前业务展示。

## 5. 自托管实例、恢复和作品

共用协议客户端处理 GET /object_info、POST /upload/image、POST /prompt、GET /queue、GET /history/{prompt_id} 和 GET /view。提交体的 prompt 是执行图，需要保留编辑信息时随 extra_data.extra_pnginfo.workflow 附画布图。手机允许填写可达的局域网 HTTP 地址或反向代理 HTTPS 地址，鉴权按该记录选填。ComfyUI 自己的 /view 走同一实例连接；已有云厂商的 CDN 下载规则继续按各自协议处理。首版用 HTTP 即可完成任务，WebSocket 进度后置。[官方路由](https://docs.comfy.org/development/comfyui-server/comms_routes)

提交前保存本次配置版本、已解出参数、附件引用、执行图、选定输出和调用身份，凭据留在对应配置的密钥仓库。新任务使用新配置，运行中用原快照和原实例。使用支持客户端 prompt_id 的服务端时，在 POST 前落盘 UUID；接受响应后记录实际远端 ID。断线或重启后先查同一 ID 的历史与活动队列，空历史不等于失败。旧版实例在提交结果不明且无法查证时显示「提交结果待核实」，由用户决定重新发起。在本地任务或聊天回调重试时沿用原操作身份，每次提交至多发布一次。已有作品可在删除配置后继续打开。

每张首版模板选一个最终节点和结果序号（默认第一项），多节点或批量工作流可完整运行；只把选定结果发布为一次调用的作品。图片侧解码图片后走图库；视频侧首批交付 MP4，沿用暂存、轨道校验、原子保存和本地作品引用。尤其不能仅凭 history 的 images 键判定产物是图片：当前官方 SaveVideo 的 PreviewVideo 正是从这个键返回文件。使用所选输出节点及实际媒体确定归属；输出不符在原任务说明，不跨库发布。HTTP 下载中断只重取输出文件。[本地对应版本的 PreviewVideo](https://github.com/Comfy-Org/ComfyUI/blob/d5d59c4011312df6b3a4241fb48c045289ad9441/comfy_api/latest/_ui.py#L426-L432)

## 6. 模块边界与拟改文件

以下为施工清单，现有文件写实际文件名，新增项是建议名。路径以各模块现有 Kotlin 包为根。

| 目录 | 拟新增或修改 | 职责 |
|---|---|---|
| core/comfy（新纯 Kotlin 模块） | 新增 ComfyDocument.kt、WorkflowImport.kt、PromptCompiler.kt、GraphLayout.kt、NodeCatalog.kt、ParameterBindings.kt | 节点、两种 JSON、布局、18 项目录、参数映射和请求编译；可在 JVM 上用官方夹具独立测试 |
| core/model/generation、core/domain/generation | 修改 AdvancedImageFormat.kt、AdvancedImageProfile.kt、VideoProfile.kt、ImageGenerationServices.kt、VideoGeneration.kt；新增 ComfyTemplateRef.kt、ImageTaskReceipt.kt | 两类配置分别引用归属本侧的模板；定义参数、任务和作品端口。核心业务接口不引用 UI 或 OkHttp |
| core/network | 新增 comfy/ComfyClient.kt、ComfyNodeInfo.kt、ComfyHistory.kt；修改 imagegen/advanced/AdvancedImageRouter.kt、videogen/VideoNetworkGateway.kt、di/NetworkModule.kt | 共用实例接口、文件上传与下载；图片保留原同步路由，异步分支由图片服务接管；视频沿用现有网关分派 |
| core/repository、core/datastore、core/database、core/backup | 修改 generation/AdvancedImageProfiles.kt、VideoProfiles.kt、VideoTasks.kt 及两侧配置存储；新增 ComfyWorkflowStore.kt、ComfyImageTasks.kt、图片任务表与 DAO；扩展视频任务快照和备份登记 | 工作流 JSON 放应用私有文件内，按图片或视频、配置 ID 与版本组织，配置只存引用。复用队列调度做法；两侧分别发布和备份。旧配置与作品的读取列为回归项 |
| feature/comfyeditor（新）、feature/flow | 新增 ComfyEditorScreen.kt、ComfyEditorViewModel.kt、ComfyCanvas.kt、ComfyNodeInspector.kt、ComfyParameterPanel.kt | 新页承接两个配置入口。参考 FlowCanvas.kt、FlowCanvasPorts.kt、FlowCanvasConnection.kt；真正通用的坐标与手势组件可下沉 designsystem。流程执行器不解析 ComfyUI 图 |
| feature/imagegen、feature/videogen | 修改 ImageProfileTemplate.kt、AdvancedImageProfileEditScreen.kt、AdvancedImageProfilesViewModel.kt，以及 VideoProfileTemplate.kt、VideoProfileEditScreen.kt、VideoProfilesViewModel.kt | 本页创建、编辑、测试各自的配置；经导航回调进入同一个编辑器。返回保留当前草稿与业务归属 |
| core/domain/tool、core/tools/local、core/agent | 修改 ToolDeclarations.kt、AdvancedImageGenTools.kt、VideoGenerationTools.kt；接入本轮工具定义与发现逻辑，沿用 ResolvedTurn.kt 的声明快照 | 当前绑定决定 schema；执行端按相同版本校验并路由，图片、视频分别返回回执和结果 |
| feature/creation、feature/chat、app | 修改 CreationLibraryViewModel.kt、CreationLibraryScreen.kt、VideoCreationModel.kt、VideoCreationPanel.kt；图片新增任务卡；修改 ProviderNavEntries.kt、任务调度装配及 Koin 模块 | 动态表单、图片回执、视频卡、本地作品与恢复。新模块在 settings.gradle.kts、对应 build.gradle.kts 和 app 导航注册 |

依赖方向为：设置或创作入口 → 本业务服务 → 对应任务仓库 → ComfyClient → 用户实例；编辑器与协议编译共用 core/comfy。两个 feature 通过 app 回调打开编辑器。图片和视频可用相同工作流编辑逻辑而独立运行；简单生图、Seedance、HappyHorse 均有各自回归基线。

## 7. 施工顺序和验收门槛

| 步骤 | 本步交付 | 本步验收 |
|---|---|---|
| 1. 固定样本 | 取同一版本官方前端导出的画布／API 配对，覆盖上述三种场景；再取一份第三方图和一个特殊序列化反例 | 记录版本、模型依赖、输入、目标节点和结果类型；对拍比较执行图的值和连线，不比 JSON 键顺序 |
| 2. 先做纯核心 | 18 项目录、两种导入、布局、编辑、请求编译 | 0.4、1.0、API 各自单文件可打开；测试中文和引号、整数种子、动态选项、同类节点多个实例、节点 ID 与输出序号、子图、旁路、未知扩展字段和往返保存 |
| 3. 接配置和画布 | 图片／视频分别建档，从零搭图，导入、参数面板、保存和重开 | 「＋」只有 18 项；第三方节点可见、可删、菜单不可新增；移卡请求不变，改线请求随之变，删除后没有残留引用；同名两类配置独立 |
| 4. 先通图片 | 提交、查询、本地图片任务、图库发布 | 回环模拟排队、成功、服务端节点错误、上传返回子目录、超时、下载失败；验证重启不重复提交、只发布所选图片一次，设置测试不写作品 |
| 5. 再通视频 | 文生和首帧图生视频、原队列恢复、MP4 保存 | /history 内 images 返回视频也能正确交付；中途杀进程、重取文件、成片损坏、换实例、修改模板、重复回调均有覆盖；原视频协议测试通过 |
| 6. 接三个入口 | 动态工具声明、查询、同一模板驱动创作库表单 | 两个助手同名工具、不同参数并发；流程使用节点绑定；创作库使用选择的配置；同一快照的参数生成等价请求；简单／高级图片工具和原厂商视频不串用 |
| 7. 与真实实例联验 | 用自托管服务端和实际安装的模型执行三张基准图，并运行一张带已安装第三方节点的导入图 | 留实际输入、任务状态、图片尺寸和 MP4 轨道信息；另测远端缺节点。机器侧跑相关单测、Debug／Release 编译与仓库质量门；手机画布交用户验收触摸、连线、选图、播放。实例或模型缺失时标明哪些只完成了模拟 |

首版验收以「空白画布确实能出图和出片，导入第三方图能保真运行，同一模板能从三个入口复用」为准。节点市场、第三方控件运行时、云托管专用协议及实时预览留待后续需求。
