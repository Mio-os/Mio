# Gemini TTS 模板、流式朗读与云端音色

## §1 目标与边界

入口定在「设置 → 提供商 → TTS → ＋ → Gemini TTS」。模板名称下显示 `/v1beta/interactions`。点选后按现有流程新建一条语音配置，进入详情填写本条配置的 API Key。默认朗读模型为 `gemini-3.8-flash-lite-tts`，默认音色为 `Kore`，新配置默认流式播放。在 TTS 列表启用这条配置后，Chat 通过现有朗读按钮使用它。

本期交付已有消息的朗读、预置音色、项目云端音色列表，以及用两段录音创建并选用一个云端音色。ASR、通用模型、图片配置均有独立的配置来源。音色操作归 Gemini TTS 配置详情。边生成聊天文字边读、多人配音、文字设计新声音和删除云端音色留给各自的需求。

## §2 现状与证据

- `VoiceProtocol` 决定模板方向及协议默认值，`VoiceViewModel` 创建配置，`VoiceDetailViewModel` 实施即改即存。语音配置落在 VOICE 类型提供商及对应 TTS 模型，密钥由仓库加密，`model.capability_config` 已有音色、播放方式等字段。[现行实现](../../docs/语音配置实现.md)
- `TtsPlaybackController` 取当前启用且就绪的 TTS 配置。`SpeechService` 已能分段并传递 PCM 音频块，`PcmStreamPlayer` 已能边收边播，缓存区分配置、模型、音色、格式和风格。当前 `TtsRepositoryImpl.streamPcm` 只接收 MiMo，其 SSE 解码逻辑属于 MiMo。[既有流式方案](../语音流式传输/方案.md)
- 2026-11-19 开发机真实调用 Flash-Lite + Kore，中文短句首个音频块 3.17 秒，5.04 秒收完，音频 7.08 秒。用同一 Key 过滤查询项目的设计及复刻音色，HTTP 200，返回 0 条且无下一页。已验证的是合成和读取；手机首声、已有云端音色的真实恢复、两段真人录音创建及创建后的朗读均待验收。空列表无法推断项目的付费等级。

## §3 实施设计

### 3.1 朗读

1. Gemini 模板的基础地址默认 `https://generativelanguage.googleapis.com`，合成路径为 `/v1beta/interactions`，音色管理固定使用同一基础地址下的 `/v1beta/voices`。现有模板选择器直接显示合成路径。版本号只出现在路径里，认证使用本条语音连接的 `x-goog-api-key`。流式和整段均使用 Interactions API。
2. 对每个文本分段，原样放入用户输入的文本字段，发音人放入 `generation_config.speech_config[].voice`。风格字段有值时写入该文本的 `speech_metadata.style`。两种来源都传音色标识，预置用 `Kore` 等官方名称，云端用返回的 `voice_…`。
3. 默认 `stream=true`。按 SSE 事件边界读取，解码 `step.delta` 中的 audio 数据即交付 24 kHz、单声道、16 位小端 PCM；以成功完成事件收尾，检查有效数据与采样帧完整。一次播放共用一个播放器，段间顺序衔接。手动停止或切换消息时，取消 HTTP 和播放，丢弃未完成段的临时缓存。断流或失败就地报错，由用户决定是否重试。
4. 保留既有「整段合成」选择。它使用普通响应，读取模型输出里的音频、验证 WAV 后交给现有文件播放器。命中对应缓存时走本地播放。手机验收分开记录「点朗读到第一个字」和「收完整段」两个时间。[Google 合成与音频格式](https://aistudio.google.com/docs/speech-generation)

### 3.2 选预置音色与获取云端音色

在详情点「音色」打开一个选择器。顶部右侧 ＋ 进入「复刻音色」。选择器与复刻表单在同一详情作用域内切换，一次展示一个弹层。

| 区域 | 展示与动作 |
|---|---|
| 预置音色 | 随应用内置官方标准预置名称清单，含 Kore、Puck 等，首次打开即可选。使用厂商规定的大小写，点选立即保存到当前配置。扩展公共音色库的在线搜索留给后续。 |
| 我的音色 | 「获取云端音色」使用本配置的连接发起一次刷新。通过 `GET /v1beta/voices` 带上 `type=replicated`、`type=prompted`，按 `next_page_token` 取完各页，以 ID 去重展示。名称相同的记录用类型和可辨识的 ID 区分。换机时，只要 Key 有权访问同一个 Google 项目，就能取回已有音色。 |
| 加载与选择 | 初次展示获取按钮；查询中显示加载，成功且确实为空才居中显示「暂无」，失败显示原因和重试。刷新本身不改绑定。选择条目后在同一次配置写入中保存音色 ID 和显示名，收起弹层。重开先显示本地已选值，点击刷新再读云端。 |

Google 项目持有音色，本地每条 Gemini TTS 配置只持有自己的选择。列表只做本次详情的内存快照。切换配置、改变地址或 Key 时清掉旧快照并忽略旧请求的迟到结果。完整刷新后若已选 ID 消失，显示「音色已失效，请重新选择」，保留原引用供辨认；朗读遇到云端拒绝同样提示用户。网络故障或刷新半途失败不判定音色被删除。切换到另一位同名音色需要显式选择。[Voices API](https://aistudio.google.com/api-reference/voices)

### 3.3 上传、复刻、保存与选用

1. 在「复刻音色」填写显示名。**声音样本**与**授权录音**各有独立输入，均支持从设备选文件或当场录制，可替换、重录。声音样本为同一成年说话人 10–30 秒的清晰自然讲话。授权录音由本人另行朗读官方声明，中文界面直接显示 Google 的简体中文原文。该时长要求针对声音样本。录音权限在点「录音」时申请，选已有文件可独立完成。
2. 在本机读取文件，校验可解码、非空及声音样本时长。直接录制采用 24 kHz 单声道 PCM16 WAV。导入兼容 WAV 与 Android 可解码的常用音频（验收含 M4A、MP3），按实际内容解码、必要时转换为上述 WAV，保留真实时长。选文件或录完只更新草稿。表单说明材料将发给当前配置对应的服务，并在提交按钮旁标明复刻需要付费等级项目。
3. 用户点一次「复刻并使用」，以快照固定本配置、音色名与两份录音。向 `POST /v1beta/voices` 发送 `store=true`，`voice.type=replicated`、`display_name`、`replicated.source_audio` 与 `replicated.consent_audio`。两份均按各自的 MIME 和 Base64 数据提交。创建按官方示例使用 `gemini-3.8-flash-tts`，创建好的 ID 可交给配置中所选的 Flash-Lite 或 Flash 朗读。录音上传与云端保存是这一次创建操作。[Google 复刻接口与授权声明](https://aistudio.google.com/docs/voice-replication)
4. Google 返回 `voice_…` 后即已云端保存。将返回项加入「我的音色」，在原配置立即写入这个 ID 和显示名，返回详情显示已选新音色。若本地写入失败或配置已切走，区分「已保存到云端」与「已选用」，允许重新获取后点选。若提交后连接中断、结果未知，先获取云端列表，避免再次上传形成重复音色。明确失败时保留当前表单供修正，原已选音色继续有效。
5. 云端长期保留的是音色特征；本机持久化的是选择。原始录音、Base64、密钥均避开网络抓包正文、日志、导航参数和备份中的音色字段。在本次表单退出或提交成功时释放录音缓冲并清掉临时转码文件，用户选取的原文件保留。Google 的有状态自定义音色每项目最多 200 个，设计与复刻共用，成功合成会续期至最近使用后一年。项目返回的 ID 和到期信息为准。[Google 保存期限与项目限额](https://aistudio.google.com/docs/voice-replication#custom-voice-limits-and-ttl)

### 3.4 费用与权限

| 动作 | 费用口径（2026-11-19） |
|---|---|
| 本地选择音色、录制、选择文件 | 均在设备上完成。请求由「获取云端音色」「复刻并使用」或「朗读」分别触发。 |
| 获取云端列表、保存音色特征 | Google 当前价目未单列查询和音色存储费用，仍受项目权限、数量和接口配额约束。拉取名单不触发合成。 |
| 用真人录音创建复刻音色 | 项目必须开通 Gemini Developer API **Paid Tier 1 或以上**。官方说明 replicated 创建不报告 token 用量，未列单次复刻费。页面提示付费项目门槛，实际账单以项目为准。 |
| 用预置或已选音色朗读／试听 | 发起一次真实合成，按所用模型和项目层级计量。Flash-Lite 标准免费层有额度；2026-12-31 前标准付费价每百万文本输入 token 0.50 美元、每百万音频输出 token 6 美元。升级到付费项目后按付费档核算。App 中「整段合成」指普通非流式请求，仍属标准实时 API。 |

价格与创建权限以厂商当期说明为准。应用直接显示服务返回的权限、配额或授权录音校验结果。[Gemini 定价](https://aistudio.google.com/docs/pricing#gemini-3.8-flash-lite-tts) · [Google 关于 Voices 计量的答复](https://discuss.ai.google.dev/t/gemini-voices-api/186815) · [复刻的项目等级](https://aistudio.google.com/docs/voice-replication)

### 3.5 修改文件与依赖

下表路径以模块为起点。Kotlin 文件省略标准源码目录及与模块对应的包前缀，同一行内列出的是同一目录下的文件。「新增」是拟建文件。

| 位置 | 拟修改文件 | 归属 |
|---|---|---|
| `core/model` | `VoiceProtocol.kt`、`VoiceProfile.kt`，新增 `GeminiPrebuiltVoices.kt` | 声明仅支持 TTS 的 Gemini 协议、默认模型/音色/PCM 格式，维护官方预置目录；补可选的已选音色显示名，调用始终使用 `voice`。 |
| `core/repository` | `VoiceProfilesRepositoryImpl.kt` | 在已有 `capability_config` 读写显示名，缺键从原有音色值显示。沿用现有加密连接、绑定、播放方式和配置 ID；本批无需修改 Room schema。 |
| `core/domain` | 新增 `repository/GeminiVoicesRepository.kt` | 定义按连接取云端列表、提交两份音频并返回新音色的端口及精简数据类型。只向 feature 暴露名称、类型、ID 和必要时间字段。 |
| `core/network` | `voice/TtsRepositoryImpl.kt`、`voice/TtsWireRequest.kt`，新增 `voice/gemini/GeminiTtsWire.kt`、`GeminiTtsResponse.kt`、`GeminiVoicesRepositoryImpl.kt`，装配在 `di/NetworkModule.kt` | 请求体、Google 鉴权、SSE/普通响应、分页及创建适配。沿用可取消的 OkHttp 调用，录音请求使用无正文抓包、禁止重发的客户端路径。口令与音频不进入错误消息。 |
| `core/audio` | `AudioRecorder.kt`，新增 `VoiceSampleDecoder.kt` | 录音采样率参数随 WAV 头一同生效；既有 ASR 调用保留 16 kHz 默认值。文件解码、声道及采样率转换集中在音频模块。 |
| `feature/voice` | `VoiceViewModel.kt`、`VoiceDetailViewModel.kt`、`VoiceUiState.kt`、`VoiceDetailScreen.kt`、`component/VoiceDetailContent.kt`、`src/main/res/values/strings.xml` | 新建 Gemini 时预选流式。详情沿用即时保存，管理项目列表与选中状态，Gemini 的风格提示使用自己的文案。 |
| `feature/voice` | 新增 `component/GeminiVoicePickerSheet.kt`、`component/GeminiVoiceReplicationSheet.kt`、`GeminiVoiceLibraryViewModel.kt`，修改 `di/VoiceModule.kt`、`build.gradle.kts` | 同一详情内分别处理选音色及两份录音草稿，按当前配置实例隔离请求。接入 `:core:audio`、系统文件选择器及按需录音权限。成功选用由详情 VM 更新音色与显示名，使用提交时的配置 ID 校验归属。 |
| 复用与接线核对 | `app/navigation/ProviderNavEntries.kt`、`feature/voice/component/VoiceProtocolSheet.kt`、`TtsPlaybackModeField.kt`、`core/domain/voice/SpeechService.kt`、`SpeechCacheKey.kt`、`feature/chat/voice/TtsPlaybackController.kt`、`core/audio/PcmStreamPlayer.kt` | 现有 TTS 路由、选择器、播放模式、分段缓存和播放器。核心依赖方向为设置页 → domain 音色端口 → network 实现；聊天只消费已启用 TTS 配置。模板副标题沿用现有选择器规则，显示 Gemini 的完整请求路径。 |

## §4 施工顺序与验收

| 顺序 | 实现 | 进入下一步的验收条件 |
|---|---|---|
| G1 | 建立 TTS 专用协议、默认值、预置音色和配置往返。模板仅在合成适配接通后开放 | 扩 `VoiceViewModelProtocolTest.kt`、`VoiceProfilesRepositoryImplTest.kt`。覆盖 TTS 有模板、ASR 无模板、旧配置默认值、音色与显示名原子保存、重开、同名两条配置独立。 |
| G2 | 接普通与流式合成，再开放模板并接入现有 Chat 播放 | 新增 network 的 `GeminiTtsContractTest.kt`；复用 `ProviderSpeechServiceTest.kt`、`TtsPlaybackControllerTest.kt`。验证真实请求形状、首块在结束前交付、分片和无关事件、完整 WAV、多段衔接、缓存命中、取消、中途断流、401/429 及无自动重发。 |
| G3 | 接「我的音色」获取、刷新、选择及重开 | 用本地 HTTP 和 VM 测同项目已有记录、分页、同名不同 ID、空列表、403、第二页失败、Key 改变后的迟到结果。换机验收时使用同项目有记录的 Key；首次查询为空仅覆盖空态。 |
| G4 | 接两段录音的录制／导入、声明、创建、云端保存后本地选用 | 新增 network 的 `GeminiVoicesRepositoryTest.kt` 与 feature 的 `GeminiVoiceLibraryViewModelTest.kt`，扩 audio 的 `WavWrapTest.kt` 并测导入解码。覆盖两份音频字段与顺序、拒绝麦克风权限后选文件、取消和清理、授权失败、付费等级不足、重复点击、结果未知、远端成功但本地未保存。 |
| G5 | 编译回归与人工验收 | 运行 `:core:domain:test` 和 network/repository/audio/voice/chat 相关 JVM 用例、`:app:compileDebugKotlin`、`agentBoundaryGate`、`lineGate`。修订成品语音文档与文件树。出包和装机按后续指令执行。 |

人工验收分两条。① 用预置音色朗读短句和长消息，测首声、段间停顿、停止及切换；换一个预置音色再听。② 用具备 Tier 1+ 的项目和同一成年说话人的两份真实录音显式创建一次，确认详情已自动选用、Chat 能读、同项目另一条配置能重新获取并手选该 ID。缺少付费项目或两份录音时，该项保留为待验，不以模拟响应代替。

## §5 风险与取舍

创建占用项目音色名额，是独立的远程写操作，取消已经发出的请求可能只中止本地等待。恢复入口是「获取云端音色」。本地删除 TTS 配置仅释放本地选择，云端音色可供该项目的其他配置继续使用。免费层合成验证、云端列表查询、创建复刻、真机听感分别记录结果。

## §6 实施记录

- 2026-11-19，完成 G1–G5 方案与费用核对。当前交付为方案文档，开发机实测范围见 §2，应用接入与真人复刻验收待后续实施。
- 2026-11-19，G1–G5 应用接入完成。音色状态与录音草稿随当前详情及弹层释放；已选 ID 与名称按配置事务写入。按朗读、预置、云端列表与复刻分批运行测试，最终完成六个模块的 JVM 回归、App Debug Kotlin 编译、架构与行数硬门。创建接口使用合成测试数据验证字段及异常路径。真实设备首声、导入 M4A/MP3、付费项目真人复刻及同项目恢复保留为人工验收。[成品实现](../../docs/语音配置实现.md)
