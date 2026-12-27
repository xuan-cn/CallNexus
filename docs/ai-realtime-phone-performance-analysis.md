# CallNexus 供水热线实时电话性能分析与第二阶段实施

第 1～9 节为第一阶段基线，第二阶段代码、配置与验证步骤见第 10 节。

基线：后端分支 `xininggongshui`，HEAD `7d39179` **加本地未提交的工作区修改**。按本次读取的文件行号定位，不代表服务器部署包逐字相同。只读分析，未访问模型地址、数据库或生产服务，未实际施压。

证据：2026-12-26 电话日志（附件目录 `d75d578e-9077-4738-96af-4c7e28b2046c`，下称 L）、工作区根目录 `outputs/water_prompt_v3.txt` 和 `outputs/water_test_v3.py`（下称 PY）、用户提供的直连统计。日志是截段，核心样本只有同一通电话的第 3～5 轮。无线上 jar 校验值、数据库快照、模型服务请求记录、Piper/SenseVoice 服务端实现、现场代理配置和 RTP 抓包。不能把项目默认值当成现场值。

## 1. 结论和决策

1. **已确认：平台等完整决策，之后才开始整段合成。** 这三次都是 KNOWLEDGE_RETRIEVAL → CHAT → GUIDED，候选能力 5 个，没有命中子流程。模型往返 3157 ms 已超过整轮预算；HTTP 首块 1392 ms 是第二大项。先隔离实时队列、缩短需要生成的业务结果和首个合成单元，不优先调整 Qdrant 或降低 VAD 灵敏度。
2. **已确认：5052 ms 不是用户停口至听见声音。** 它从 Java 接受识别结果起，到插件确认收到 PCM 为止。尾静音、识别、上行事件和真实下行播放尚未完整计入。仅再计入不重叠的 FunASR 调用就约 5540 ms。现有数据不能证明 ASR 首字、P95、容量或接通率达标。
3. **合理怀疑：** 历史及工单协议增加预填充与解码，动态知识打断前缀复用；TTS 在上游或代理晚出首块；实时线程池同池等待会放大并发尾延迟。每个假设都需要对照实验，不能把约 2.6 秒差额直接归到“提示词太长”“网络慢”或“双卡慢”。
4. **待核实：** 模型实际部署参数、每次调用的输入输出和缓存 Token、重试、Piper 是否增量推理、最后有效语音帧和首个有效 RTP、后台异常的原始业务原因。先做第 7 节关联测量，再按第 8 节灰度。

### 源码定位约定

下文路径相对后端仓库。Java 名称均加 `.java`；例如 A:329 是 `callnexus-modules/callnexus-ai/src/main/java/org/dromara/ai/service/impl/AiAgentApplicationServiceImpl.java:329`。

|代号|路径|
|---|---|
|AI| `callnexus-modules/callnexus-ai/src/main/java/org/dromara/ai/` |
|A、M|AI 下 `service/impl/AiAgentApplicationServiceImpl`、`service/AiRealtimeMrcpEventService`|
|W、T、P|AI 下 `realtime/AiRealtimeTtsStreamWebSocketHandler`、`service/AiRealtimeTtsInternalService`、`provider/CustomHttpStreamingTtsProvider`|
|E| `callnexus-modules/callnexus-esl/src/main/java/org/dromara/esl/infrastructure/` |
|R、S|工作区根目录（后端仓库上一级）`plugins/callnexus-recog/src/callnexus_recog_engine.c`、`plugins/callnexus-synth/src/callnexus_synth_engine.c`|

## 2. 当前时序与实测拆分

```mermaid
sequenceDiagram
    participant U as 电话
    participant F as FreeSWITCH
    participant R as UniMRCP Recog
    participant B as CallNexus ASR
    participant A as FunASR HTTP
    participant M as 实时会话与办事
    participant K as Embedding与Qdrant
    participant L as 模型HTTP
    participant S as UniMRCP Synth
    participant W as 内部TTS WebSocket
    participant P as 本地TTS接口
    M->>F: ESL 设置 grammar 并 luarun
    F->>R: RECOGNIZE 与媒体帧
    U->>F: 用户说话
    F->>R: 连续音频
    R-->>F: VAD 启声 START-OF-INPUT
    F-->>M: begin-speaking
    R->>B: asr-stream 分块上传，带前置缓存
    Note over R,B: 最后有效帧后等 VAD INACTIVITY，再结束上传
    B->>A: 收完 PCM 转 16k WAV，整句 HTTP
    A-->>B: 最终文本
    B-->>R: HTTP 结果
    R-->>F: RECOGNITION-COMPLETE
    F-->>M: detected-speech，Java 接受结果并排队
    alt 等待中的业务流程
        M->>M: 先续跑、核验参数和执行权限
    else 本次三轮知识问答
        M->>M: 保存用户消息，检查路由和精确 FAQ
        M->>K: 向量化，再搜 FAQ，未达阈值再搜文档
        K-->>M: 候选知识
        M->>L: system + 历史 + 办事协议 + user，stream=false
        L-->>M: 完整响应体
        M->>M: 解析决策、业务约束、记录回复、整段入队
    end
    M->>F: ESL uuid_broadcast speak
    F->>S: SPEAK，turnId、seq、turnEnd
    S->>W: 建立或复用本轮 WS，请求文本段
    W->>P: POST stream=true，期望 PCM
    P-->>W: WAV 22050 Hz，首块可读
    W-->>S: 重采样到 8000 Hz，分块 PCM
    S-->>W: audio_ready
    W-->>M: 首块入缓冲事件，并非 RTP
    S-->>F: 媒体线程逐帧取出
    F-->>U: RTP 与终端播放
    W-->>S: segmentEnd
    S-->>F: 缓冲耗尽，播报结束
    F-->>M: 完成事件，派发下一段或重新收音
```

图示逻辑依赖，不表示首个媒体帧必须等 Java 收到回执；音频和事件走不同通道。后台话后任务不在此串行路径。

### 2.1 原始数据（毫秒）

|计时项|3 自来水|4 饮用水|5 卫生标准|均值|
|---|---:|---:|---:|---:|
|asr-stream 请求总时长|1991|1983|3009|2328|
|其中 FunASR|476|452|535|488|
|请求减 FunASR（不等于静音）|1515|1531|2474|1840|
|Embedding / FAQ / 文档|124 / 4 / 3|127 / 13 / 10|116 / 12 / 25|122 / 10 / 13|
|检索总计|144|163|168|158|
|提示准备|5|18|12|12|
|模型往返|3199|2819|3452|3157|
|办事决策总计|3360|3011|3647|3339|
|接受 ASR 至派发|3433|3151|3765|3450|
|其中实时入口排队|0|0|0|0|
|HTTP 首块 PCM 可用|1347|805|2024|1392|
|WS 首次二进制发送计时|1355|831|2049|1412|
|WS 整段合成完成|1382|855|2096|1444|
|派发至插件音频就绪|1546|1011|2248|1602|
|接受 ASR 至插件就绪|4980|4162|6014|5052|
|再计入 FunASR 调用的部分路径|5456|4614|6549|5540|

L:126–170、184–210、212–262；357–391、403–439、441–489；590–636、652–670、672–722。按业务通话号、session、conversation、turn、WS 会话及相邻事件核对；部分 Provider 无跨层关联 ID，并发时不能仅靠相邻行。第 2 轮 L:13–25 只作为 TTS 补充对照，不混入均值。

**互斥拆分**（按未舍入数据算）：模型 3156.7 ms（62.5%）＞HTTP 首块 1392（27.6%）＞派发至就绪扣除 HTTP 首块 209.7（4.2%）＞检索 158.3（3.1%）＞接受至派发的其余开销约 123.0（2.4%，含决策前后）＞准备 11.7（0.2%）。独立毫秒截断有约 1 ms 误差。HTTP 首块已包含在 WS 和派发窗口内，不能三次相加。把模型时间降为零，仍约 1895 + 488 = 2383 ms，留给尾静音和真实播放仅约 117 ms；单点优化不足。

A:333–354、436–447，检索前还有建会话和写消息；准备窗口含历史 SQL、模型/服务商读取，不含真正 HTTP 请求体序列化。M:535–562、956–982、2096–2116、2244–2269 的起点是识别事件被接受、构造 ActiveSpeak、处理 audio_ready；不是人声结束、网络发包或听筒出声。第 5 轮 HTTP 首块和 WS 首发均已超 2000 ms。

## 3. 422 ms 与 3157 ms 为什么不同

### 3.1 请求与返回契约不同

|项|直连 PY:3–14、22–38|对话办事 A:329–452，OpenAI 兼容分支|
|---|---|---|
|场景|短提示、缴费、地址、投诉，脚本没有上述三道知识题|本通三轮连续知识问答，含“卫生标准是什么”这种指代|
|模型|用户给出的双卡海光 DCU、Qwen3.6-35B-A3B；脚本指向 `198.10.19.6:8011/v1/chat/completions`，模型 `qwen3.6-35b-a3b`|日志仅证实 modelId 2136739109301710849、内部代码 MODEL_C195B46CF32C311E20483938。实际名称取 modelName，地址取 baseUrl 去尾斜杠再接 /chat/completions；需核对运行配置|
|采样和上限|0.1，96 Token|agent.temperature；min(配置或 2048, 2048)，纠错温度 0。上限不等于生成量|
|流式|stream=true，include_usage，首个非空 delta.content|stream=false，同步读完整响应字符串，解析外层 choices，再读业务 JSON。不是 SSE 聚合|
|结构|无 response_format、tools；自然语言|jsonObject=true；未设置 structured_outputs 时默认补 response_format: {"type":"json_object"}，显式扩展值优先；不主动生成 tools，业务能力作为文字传递|
|思考|chat_template_kwargs.enable_thinking=false|扩展参数从 requestOptionsJson 原样转 Map，不自动把顶层 enable_thinking 移入嵌套对象。未提供现场有效请求，不能保证关闭，也不能认定正在思考|
|时间|短提示 212/348；完整提示平均 422/561，均为用户提供|模型窗口约 3157，含构造请求、往返、完整解码、解析及可能重发，不含前面的检索和准备|

同口径先比较**完整响应**：3157 vs 561，约 5.6 倍、差 2596 ms，但仍非同一输入输出。422 是首个有效正文，不是 HTTP 首字节，也不是安全可播句。模型阶段可能包含连接、排队、预填充、约束解码、输出长度、重试、解析；目前无法分摊。直连完整与短提示只差约 213 ms 也不能外推到平台。**不要把 max_tokens 直接改成 96**，截断结构会触发纠错甚至转人工。

定位（AI 下）：`provider/ChatRequest:8–13`；`provider/OpenAiCompatibleSupport.client/request/options:18–81`；`provider/OpenAiCompatibleChatProvider.chat/stream/send/body:18–47、54–94、97–108`；`provider/ChatResult:3`。只看到模型代码，需确认 providerType 确实指向该实现。建议在授权环境只读核对，以下 SQL 未执行，按现场租户绑定 :tenant；地址只核主机和路径，不导出密钥或完整 options。

```sql
SELECT a.chat_model_id,a.ticket_analysis_model_id,a.temperature,a.max_output_tokens,
       a.history_message_limit,CHAR_LENGTH(a.system_prompt) AS system_chars,
       CHAR_LENGTH(a.guided_business_prompt) AS business_chars,
       m.id,m.model_name,p.provider_type,
       SUBSTRING_INDEX(SUBSTRING_INDEX(p.base_url,'?',1),'@',-1) AS endpoint,
       JSON_EXTRACT(NULLIF(m.request_options_json,''),'$.chat_template_kwargs.enable_thinking') AS thinking,
       JSON_EXTRACT(NULLIF(m.request_options_json,''),'$.enable_thinking') AS top_level_thinking,
       JSON_CONTAINS_PATH(NULLIF(m.request_options_json,''),'one','$.tools') AS has_tools
FROM cc_ai_agent a JOIN cc_ai_model m ON m.tenant_id=a.tenant_id
 AND m.id IN (a.chat_model_id,a.ticket_analysis_model_id)
JOIN cc_ai_model_provider p ON p.id=m.provider_id AND p.tenant_id=m.tenant_id
WHERE a.id=2128397799367856130 AND a.tenant_id=:tenant;
```

当前库不代表历史快照；另查当时版本、vLLM 服务端模型别名、模板参数、实例 ID 与 token usage。请求建议嵌套 `{"chat_template_kwargs":{"enable_thinking":false}}`，同时用实际 chat template 和返回 usage 对照，不记录思考正文。

### 3.2 messages 复原与字符账本

A.buildPrompt / answerSystemPrompt:794–819 先生成 system、历史、user，A:367–435 再在末条 user 前插入第二条 system。下为**实际拼接顺序和条件**，不是捏造的线上原文。未提供库中配置、历史行、命中正文、模板值和原始响应，不能逐字还原线上请求。字符按源码文字块去公共缩进、含 LF 统计，不含角色模板；“变量”必须采集，不能按固定汉字比例折算 Token。

|部分（按进入模型顺序）|字符数或构成|Token 证据 / 源码|
|---|---|---|
|system 1：助手系统词|配置值；空时 185|未知；A:45–53、810|
|同条的知识|命中加 31 + 各段 [来源：标题]、换行、全文、段间双换行；fallback 加 38；其余 0|未知；A:811–819；搜文档不等于命中|
|历史 role/content|同会话 COMPLETED，排除当前，按创建时间倒序 limit 后反转。配置缺省赋值 10 条，不是 10 轮|未知；A:797–804、1042；未按 Token 截断|
|system 2：决策主协议|1077|未知；A:510–529|
|能力规则和配置|538 + 12 + 5 项序列化清单；每项 id/name/triggerGuidance/inputGuidance/fields|未知；A:372–385；AI/service/impl/AiBusinessSubflowPreviewService.voiceCapabilities:175–181|
|上轮问答、查询限制|有上一轮加 17 + HistoryTurn JSON；LIVE_QUERY 才加实时限制；无 intake 另加禁用规则|未知；A:386–392|
|能力确认和参考答复|无待确认加 71；有则加 ID、前缀和 188 字符规则；有 directAnswer 再加参考答复|未知；A:393–403|
|办事与采集口径|9 + 配置，缺省 113；用户提供的独立文件去首尾空白为 2865，不能证明配置落在哪个栏位|直连整包约 1785 Token，非本字段；A:404、530–534|
|普通咨询留痕、分类、回电、地标、转人工、确认|咨询开时 +244；其他按条件；不允许登记确认时 +29|未知；A:405–431|
|结束策略、追问保护、登记上下文|策略文本、可选 questionCounts；8 + fields/currentValues/missing/active/saved 的 JSON 或无能力提示|未知；A:368–370、432–435；AI/service/model/GuidedCallPolicy.instructions:37–43|
|user|三轮分别 7、7、8 字符（含问号）|未知；L:162、391、636|
|输出 reply 对照|实际播报 31、21、48 字符，不一定等于模型原始 reply|未记录 usage；L:220、449、680|

仅协议、能力规则及其前缀、业务标题前缀和登记前缀就有 1644 字符。若 2865 字填在办事栏，这部分已达 4509 字符，还没有加系统词、历史、知识、能力值和字段。默认系统词的“纯文本”与业务 JSON 要求有潜在冲突，应明确前者只约束 reply。检查相同文案是否同时填入两栏；previousTurn 可能与历史末对重复，但前者代表**已播完**，后者可能含被打断回复；参考答复可能与 hits 重复，不能简单删历史。上一轮记录与当前轮去重靠消息 ID，建议历史排序加稳定次键。

首条 system 后立刻插入变化的知识，后面才是大段固定协议。未见强制在开头放时间戳或随机请求 ID，但知识、字段 JSON、列表顺序和历史会变化。建议固定租户规则、精简协议、稳定排序的能力定义靠前，动态已播上下文和检索证据靠后，用明确数据边界隔开；先验证多 system 与当前模板的实际渲染和优先级，再比较 cached_tokens、prefill、质量。不能由重复测试稳定推断缓存命中。

**精确 Token 复核办法（隔离环境）**：入口按组件记录字符数及渲染区间；在相同模型目录、相同 tokenizer 修订、相同模板参数下，用合成测试数据构造最终 messages。下面示例只读本地模型，不向外发请求；`requests.jsonl` 每行是一条脱敏后的有效请求，不含鉴权。生产只保留计数，不落原文。

```python
import json, os
from transformers import AutoTokenizer
tok = AutoTokenizer.from_pretrained(os.environ["MODEL_DIR"], local_files_only=True)
for line in open("requests.jsonl", encoding="utf-8"):
    b = json.loads(line)
    for i, m in enumerate(b["messages"]):
        s = m["content"]
        print(i, m["role"], len(s), len(tok.encode(s, add_special_tokens=False)))
    opts = dict(b.get("chat_template_kwargs", {}))
    if "tools" in b: opts["tools"] = b["tools"]
    ids = tok.apply_chat_template(b["messages"], tokenize=True,
                                  add_generation_prompt=True, **opts)
    print("rendered_input_tokens", len(ids))
```

组件 Token 同理对 A 构造的各片段单算；精确归因可用模板渲染文本的 offset_mapping 对齐分段，跨界 Token 单列。逐段相加受边界和角色标记影响不等于整包。以服务端 usage 为准，另计 reasoning_tokens、cached_tokens（未返回记 NA）。在受控内存对原始 content 的 reply 字符串区间和其余 JSON 区间分桶，转义字符和边界单列，另对最终播报文本重分词；播报被程序改写时不能直接相减。A:480–483 只取 content，Provider:41–42 虽读 usage，当前决策日志没有输出，所以三轮正文与控制 Token 占比不可追溯。

### 3.3 实际请求次数、检索和安全流式

- M.processTurn:956–1031 在办事模式先处理已有等待，再进 processGuidedTurn:1276–1365。显式结束、确认、地址/回电等已有短路。非办事分支才走 recognizeAndHandleIntent 和 streamChat；日志的 “AI intent handled” 是 M.completeIntentTurn:1905 的通用记录，不证明额外调用。L:128/136、158/168 同轮有重复事件观察，只有一次接受和一条决策耗时，不按事件数算推理。
- A:341–365、455–470：非采集中、无待确认等前提下，唯一配置的“直接触发：”整句可直接进能力，不靠词片段。FAQ_DIRECT 受 PROCEDURE、无能力、未采集、未开咨询自动留痕、无转人工口径、精确直接命中等共同限制。本次有 5 项能力，不能走此捷径。AI/service/model/GuidedTurnRouting.select:54 和 A:348–354 决定跳过检索与否。
- A.retrieve:698–754 先查绑定与精确 FAQ，再一次 Embedding，同租户和知识库 ACTIVE FAQ 向量取至少 10 条候选，阈值和优先级选中就返回，否则再查 DOCUMENT TopK。AI/vector/QdrantVectorStore.search/send:50–56、94–104 同步。文档计时包含 FAQ 评估；即使消除全部向量检索也不可能省几秒。可先做版本化公开 FAQ 缓存，禁止跨租户共享私有问句。
- 每轮看到一次办事决策，通常一次 chat，未见该会话解析失败或纠错。A.requestDecision/parseGuidedDecision:477–507 最多两次，去围栏、拒绝尾随内容、要求合法 action；第一次失败加纠错 system，第二次失败抛错。Provider.chat:22–28 若自动加的 response_format 被 400/422 明确拒绝，去掉再发。叠加理论最多 4 次 POST，非默认次数；不包含代理重试。需逐次计数。没有证据本通触发这些重试。
- AI/service/model/GuidedTurnDecision:5–31 把分类、reply、updates、工单、能力和确认依据放同一对象。A:367–435 不因普通 CHAT 自动省去登记和能力协议。M:1416–1418、1443–1517 才校验、调用或记录；AI/service/impl/AiBusinessSubflowPreviewService:184–193 校验引用、绑定和参数，:409 有独立模型调用入口，不能推断所有子流程都只一次请求。普通办事知识轮无独立分类、工具调用或话后总结串行证据。
- 常规对话 A:290–298 → Provider.stream:54–88 → M:1045–1111 支持 SSE delta 分句；本通 **没有 SSE 事件**。首个 HTTP 字节、首个有效正文、首个安全句、完整响应与解析各自时间均未单记。模型总耗时不能当作首字。SSE 不缩短解码本身。
- 可流式的范围：先由已有确定性状态排除转人工、风险、待确认/采集、明确查询、投诉、改口、结束等；仅对已审核、证据唯一且上下文充分的公开问答放行。先试单次小协议（分类、答复、留痕必要字段，省无关空字段）；对必须在结果里确认动作的场景等完整 JSON，解析后才可切语音。进一步可对**只有只读权限**的通道路由一次 SSE，用增量解码器处理 UTF-8、转义和句界，只有证据审核通过的独立完整句可播；后文能推翻前句则等全文。不流出 JSON、工具参数、推理或未经核实的承诺。复杂或歧义输入从一开始走原协议，不增设串行分类模型。若已出音，不重新生成重播首句；若模型异常保留人工路径。

## 4. 合成、播放与打断

### 4.1 为什么 48 字只有一段

M:1498–1517、1888–1913 将 llmStreaming 置 false，保存回复及转写，直接 enqueueSpeak(answer)，并未把办事回复交给 SentenceSegmenter。M:2511–2529、2645–2667 出队，isTurnEnd:2193–2203 此时非流式且待播为空，所以 seq=1、turnEnd=true，见 L:672–692。该标志描述文本段，不是只有一个 PCM 包。

AI/service/SentenceSegmenter.append/drain/findCutIndex:17–86 最短 4，首段软/硬 8/16，后续 24/48。先扫描整个缓冲中的句号、问叹号、分号、换行等，再找软界以后的逗号、冒号，最后硬切；**一次 append 完整 48 字且末尾有句号，仍可能整段返回**。类内无定时强刷，drain 收尾。M:120、2566–2574 播放中尾段可合并至 72；W:605–616 的切分属于 HTTP 回退。W:76–78、256–275 队列 64、poll 200 ms 是空队列轮询，不是每段固定加 200 ms。

### 4.2 哪里在等

|字符|HTTP 首块|WS 首发|WS 完成|完成减首发|PCM 对应播放秒数|
|---:|---:|---:|---:|---:|---:|
|30|1200|1212|1235|23|6.44|
|31|1347|1355|1382|27|7.42|
|21|805|831|855|24|5.06|
|48|2024|2049|2096|47|10.65|

按 8000 Hz 单声道 16 bit，字节数除 16000。WS 首发与完成同起点，HTTP 计时起点更晚；不把两者相减当网络延迟。**几秒音频的大部分发送集中在首发后几十毫秒**，符合上游晚交付或整体缓冲的表现，但 WAV 既可整包也可逐块，不能断言 Piper 一定整句推理。4 个点也不是线性拟合依据。

- E/FreeSwitchAiRealtimeMrcpGateway.speak:30–49 下发播报，L:232/461/692 ESL 提交 1/3/2 ms，不是实际播放。E/FreeSwitchEslCommandGateway:712–731 每批建 Socket 并鉴权，先量握手再决定是否池化，禁止重放非幂等命令。
- W.synthesizeSegment:339–468 → T.generateStream:133–255 → P.open/finish/streamPcm:53–171。每个完整文本段提交一次；AI/provider/CustomHttpTtsProvider:28、57–77、122–123 持有 HTTP/1.1 client，POST stream=true、format=pcm，使用 ofInputStream。P:138–161、188 起探测 RIFF，跳过元数据，按头部采样率或原始配置读 4096 字节上限的块，非等满整句。AI/provider/StreamingPcm16Resampler.accept:24 跨块保留半样本和位置。L:242–262 等为 PCM_STREAM、WAV、22050→8000，音色 zh_CN-xiao_ya-medium。普通 WAV_SENTENCE 和 HTTP 回退各自要等当前请求的完整音频。
- T:169–182 逐块回调，W:381–395 同步发 BinaryMessage；S:1218–1237、1332、1431–1454 按 callId+turnId 复用 WS，校验 seq、stop 后 realloc 追加，首块入队即回 audio_ready；W:144–153 → M:2244–2295。S.cnx_synth_stream_read:2025–2089 按媒体帧取数，无数据补静音。不是等整段，也不证明已有首个非静音样本。需测 PCM 缓冲深度、欠载补零、首帧和 RTP，不能从回执反推实际播放。WS 不等于跨轮长期连接。
- `script/docker/nginx/conf/nginx.conf:88–104` 的 /prod-api/ 关闭响应缓冲，不证明本地 TTS 经该路由。未找到本次 Piper 和其代理实现。隔离环境从应用同网络以同文本、音色、格式分别直打合成服务、经过代理、经过平台；记录服务排队、模型首样本、每次写出/flush、响应头、首个非头部 PCM、后续块间隔及 EOF。若直连早、代理晚查实际 location 的 proxy_buffering、压缩、网关聚合；若服务端首写已晚查是否拼接 WAV、子进程全量读取或推理本身晚。ASR 另查 proxy_request_buffering。不要全局关缓冲。

### 4.3 分段和容量设计

**最小试验**：仅对已完成验证的长 CHAT 做两段。优先在前 10～15 个汉字附近选完整短句或语义停顿，向后找安全边界，找不到就保持原句。第 5 轮可在“各项水质指标，”后试切（约 20 字），不能为追求 15 字切断“国家规定的”。保护否定词、条件与结论、金额小数、日期、单位、地址、户号、确认句和安全提示。短答、动作、确认、告别先不切。限界内找标点再判断长度；真正 SSE 可设软刷新计时，超时也只能释放已验证完整句，不播半句。

**衔接**：M:2464–2468、2532–2556、2645–2667 在播完后再派下一段，WS 跳过 HTTP 预热。只拆字符串会产生段间停顿。宜在 W 同一个 SPEAK 内试验顺序子段，首段回调可发即发，首段合成完成后在其播放期间合成下一段；只发一次 segment_started、一次 segmentEnd，保留原 turnEnd 和完整转写。最多预取 1 个子段、按序号发、按可播毫秒限流，记录段间欠载；当首段播放时间不足以覆盖下一段合成 P95 时，缩短后段或使用上游增量接口。二段合成不能重入同一不可重入会话。发生部分播报错误时禁止整句重放，按原故障策略处理。

**取消**：M.interruptCurrentOutput/claimPlaybackTransition:3343–3399、3541–3555 失效 generation、清队列和播后动作、取消本轮连接，E 网关:81 uuid_break all；M:2999–3039 挂机取消。W:230–247、439–467、599–601 取消活动任务，P.close:171 起中断并关流。新预取也要登记取消句柄，入队、发送、写库、工具执行前再次校验租户、call、turn、generation、seq；断开上游模型请求并确认服务端释放，不能把丢弃晚到输出等同于停止推理。挂断清理计时器；只在最后一段成功播放后执行挂断/转接。示例 L:331/558 bargeInEnabled=false，不是打断验收。

**缓存**：T:45–49、86–114、152–180、359–396、488–506，W:346–361、437–438 已有进程内缓存，10 分钟、256 条，租户/Provider ID 与版本/音色/格式/采样率/文本摘要组成键，流式开场可写，普通生成也 putCache，不能认为只存开场。先给普通路径加公开固定文案白名单，明确加入模型版本、语速、音调和规范化版本，配置变更失效；禁止缓存姓名、地址、户号、金额及动态查询，摘要键不代表 PCM 已匿名。固定开场、合规转接提示可发布时预合成；不能用填充话术替代真实答复。

**容量估算，不是实测**：三段 WS 合成均值 1.444 秒，播放均值约 7.71 秒，按合计时长的实时率约 0.187。若每路每 12 秒请求一次、30 路即 2.5 段/秒，按单工位串行、目标利用率 70% 估算 ceil(2.5×1.444/0.7)=6 个等效工位；不等于 6 个 CPU 核，也不代表扛住 30 路同时发声。若全部首块都超过 500 ms，单靠加实例仍达不到 500 ms。分别测每实例并行 1/2/4、推理线程 1/2/4、CPU 核时、限频、NUMA、RSS、等待队列和冷启动；核数按请求率×实测 CPU 秒/请求÷利用率计算。优先常驻音色模型、受限预热、复用 HTTP；按本轮 WS 复用，先测建连占比再考虑跨轮复用和隔离。

## 5. 收音和识别

- E/FreeSwitchAiRealtimeMrcpGateway:59–67、291–302 写 grammar、按打断模式注入 sensitivity；`script/freeswitch/callnexus_detect_speech.lua:13–25` 取通道变量并执行 detect_speech。`callnexus-admin/src/main/resources/application.yml:294、307` 允许环境覆盖；AI/config/AiKnowledgeProperties:38–45 默认 no-input 15000、speech-complete 800、speech-incomplete 1200 ms。R:58–60、656–659、830–861 默认能量 100、启声 120 ms（配置范围 60–300），敏感度可改变能量阈值；no-input 和 speech-complete 传入检测器。**该插件上述路径未见消费 speech-incomplete-timeout 或 recognition-timeout**；不要把它们当已生效尾静音。插件 HTTP 默认 20000 ms 与应用识别停滞保护、AI 故障转人工是不同计时器。需对照现场 RECOGNIZE 头、容器环境和实际插件版本。
- R.cnx_recog_stream_write:1005–1090 从 RECOGNIZE 就缓存音频，ACTIVITY 触发 START-OF-INPUT；R.cnx_recog_worker_main:552–595、cnx_upload_read:366–391 在 collecting 后可追发前置 PCM 并继续上传；INACTIVITY 才结束上传，失败可整句回退。成功需 EOF 且上传长度一致。R:914–999 负责事件。前导音频可防吞短字，也会放大上传和推理输入。
- AI/controller/AiRealtimeInternalController.asrStream:37–43 → AI/service/AiRealtimeAsrInternalService.transcribeStream/streamInTenant:50–92。L:130/359/594 都是 FUNASR HTTP_SENTENCE。AI/provider/FunAsrStreamingProvider.sentenceMode:32–40 按 HTTP 地址选择整句，readNBytes 等 EOF 后再调 AI/provider/FunAsrProvider.transcribe:34–56，归一化 8k→16k、包装 WAV、AI/provider/FunAsrHttpClient:28–69 同步 HTTP。costMs 从归一化后、toWave 前起，不是纯模型推理。默认模型名 sensevoice，可配置覆盖；只证明本链路没有增量文字，不能据此断言部署模型内核。
- 三次归一化 PCM 为 236800/144320/183360 字节，即 7.40/4.51/5.73 秒，长于 asr-stream 请求本身，符合追发前置缓存，不代表客户说了这么久。1991/1983/3009 ms 从内部 HTTP 请求开始，含等待剩余音频、VAD 收尾、传输、校验/转换、调用及返回。剩余 1515/1531/2474 不是纯 VAD。**现有日志无最后有效帧，不能算停口至 final**，也不能将整条 HTTP 时间加到停口后延迟。
- 可选实时路径 AI/service/AiRealtimeAsrInternalService:95–139 按 40 ms 读、转 16k，finish 后等最终结果最多 5 秒；AI/provider/FunAsrStreamingProvider:58–76、104–151 用 WS，online 只观察，offline/2pass-offline 校正后收尾。必须验证服务支持握手、音频格式、is_final 和结束消息，不能只把 URL 换为 ws。局部结果不直接建单、查账或挂断。
- 先在录音回放中比较原始缓存与保留约 300–500 ms 启声前环形缓冲，保留启声判定期间全部音频；测短词“对”、首位零、方言弱音、噪声和误打断。尾静音按普通问答 800→600→450→300 分档，号码/地址保持原基线或更长，允许跨段累积和末次确认。当前全局 grammar 不能单独满足分场景策略，需按会话下发。若真实停顿保护与 300 ms 冲突，单列分段场景报告，不提前伪造 final。

## 6. 并发与工单异常

### 6.1 实时线程池的同池等待风险

AI/config/AiRealtimeExecutorConfiguration:13–48 默认实时池 core=8、max=16、队列 200；意图池默认 4、队列 100，调度池 2。M:147–151、557、1014–1025、1362 在实时工作线程同步等决策；W:95、260–265、437–467 消费者占用同池线程并 await；P:30、99 又把合成任务投给同池。若 8 个消费者先占满核心线程，它们等待的合成任务可以全部排在其后，队列未满不会因 max=16 就扩容。**这是源码可构造的饥饿风险，不是三轮已发生的死锁**。done.await(1s) 是可立即唤醒的循环，不是固定增加 1 秒；T:48–49、232–255 首音/后续无音频保护为 15/10 秒，M:2111、2141、2320 起另有通话保护与回退。排队可能消耗保护时间。

M:960–982、1280、1380、1443、2099 使用会话级播放转换锁；模型调用不在同一大锁包围内。W:386 同步发送可能受慢读端反压，S:1435–1446 锁内扩容拷贝。入口 queueMs=0 不能代表 TTS 队列、数据库连接池或推理调度无等待。AI/provider/OpenAiCompatibleSupport:18–69 按 baseUrl+连接超时缓存 HTTP/1.1 client，距上次借用超过 5 秒即新建；默认连接 10 秒、请求 120 秒，不是每轮固定耗时。单路长间隔可能失去复用；并发时须分解排队、TCP 和推理，不能盲目放大超时。A.decideGuidedTurn 未标单独长事务，但有消息和会话 SQL；需核实外层事务及连接持有。

### 6.2 工单失败不是模型耗时的直接证据

L:504–520，17:25:46，ai-ticket-2，GUIDED_TICKET_ANALYSIS 1744 ms，失败草稿 **2136754268044849153**、任务 **2136754268053237761**，retry=3。L:819/823 此通 businessCallId `02bfbc2c-d0e3-4912-8933-5b81ec8b6422` 的待审通知是另一草稿 **2136755452558295042**。第 4 轮决策完成在 17:25:43，第 5 轮检索在 17:25:55 左右。不能将 1744 ms 叠加到任一轮。两个 ID 不同且当前通话未结束，倾向其他任务；**仅凭截段不能断定同通或不同通**。两条路径 modelId 与内部代码完全一致，说明同一模型配置；是否同一 vLLM 进程、是否同时排队，取决于路由和实例日志。

以下均为 AI 相对路径：

1. `service/GuidedVoiceDraftService.retain*:72–161` 先写原始草稿、任务、审计，配置分析模型则初始 WAITING。 `config/AiTicketExecutorConfig:11–19` 独立 2 线程队列 100，不隔离推理设备。
2. `service/impl/AiTicketDraftTaskDispatcher.dispatch/process/claim:43–101、135–165` 提交后调度、15 秒扫描、5 分钟租约；未结束延后 10 秒，不耗失败次数。失败第 1/2 次计划 1/2 分钟后重试，第 3 次 FAILED，不是第 3 次之后还会自动重试三次。
3. `service/impl/AiTicketDraftGenerator.pendingGuidedDraft/prepareGuidedAnalysis:172–222、analyze:492–510` 按来源通话、助手、策略取待审核 version=0 草稿；话后模型在写回事务前调用。分析异常本身有保留原信息的分支。真正失败堆栈落在 applyGuidedAnalysis 的提交，而不是模型返回处。
4. `applyGuidedAnalysis:224–272` 开事务，按版本和状态更新、审计、尝试自动转换，提交后才通知。`service/GuidedVoiceDraftService.attemptAutoCreation:194–219` 捕获 RuntimeException 返回 null。`service/AiTicketAutoCreationService:74–119、127–144` 事务入口默认 REQUIRED，FOR UPDATE 锁草稿，核对状态、模板、来源审计、必填等，非咨询还有重复检查；转换后条件回写，不一致可抛 ServiceException。
5. `callnexus-modules/callnexus-customer/src/main/java/org/dromara/customer/ticket/service/impl/AiTicketConversionServiceImpl.convert:39–86` 事务中调用同目录 `TicketApplicationServiceImpl.create:512–523`，带 sourceDraftId，并按策略提交或直接解决。若内层代理抛错标记共享事务 rollback-only，外层 catch 不会取消该标记，于是 L:510–519 提交报 UnexpectedRollbackException。**高度吻合，但原始 ServiceException 只有类型，无抛出点，不能猜是模板、字段或重复。**
6. 影响：原先已提交的草稿通常仍在，本次分析更新、审计和同事务建单可能整体回滚；重试重新执行 prepare，可能重复推理，不代表已生成三张单。`callnexus-admin/src/main/resources/db/migration/V123__add_ai_ticket_policy_and_prompt.sql:107–109` 定义 (tenant_id,source_draft_id,deleted) 唯一键；要核现场索引，不能防不同草稿或事务外副作用。长任务过期被重新领取时需防旧持有者写回。

只读核对（绑定租户参数，故障原因只在授权环境查看）：

```sql
SELECT id,business_call_id,ai_agent_id,trigger_type,status,retry_count,next_retry_at
FROM cc_ai_ticket_draft_task WHERE tenant_id=:tenant AND id=2136754268053237761;
SELECT id,source_call_id,ai_agent_id,status,version,formal_ticket_id,
       CHAR_LENGTH(failure_reason) AS reason_chars
FROM cc_ai_ticket_draft WHERE tenant_id=:tenant
AND id IN (2136754268044849153,2136755452558295042);
SELECT source_draft_id,id,deleted FROM cc_ticket WHERE tenant_id=:tenant
AND source_draft_id IN (2136754268044849153,2136755452558295042);
SHOW INDEX FROM cc_ticket WHERE Key_name='uk_cc_ticket_source_draft';
```

修复建议：先记录脱敏业务错误码、首个项目栈帧、阶段、任务/草稿/通话关联；不要吞掉参与事务的异常后声称成功。将分析结果和待转换任务在一个短事务持久化，提交后独立消费、重读并锁草稿，转换和状态回写同事务；失败在回滚后另记失败状态。**不能在外层已锁同一草稿时直接嵌套 REQUIRES_NEW**。用来源幂等键、版本与租约令牌防重，按草稿版本/模型/模板/转写摘要复用已提交分析，永久业务错误转待审、仅瞬时错误退避重试。不要关闭事务或删除历史任务来“修复”。

## 7. 精确测量设计

每轮建立 trace：tenant、businessCallId、客户腿 UUID、AI sessionId、conversationId、turnId、generation、seq、子段号、requestId、attempt、scene、实例和配置版本。WS sessionId 与 AI sessionId 不同。启声时尚未分配业务轮号，先用节点+腿 UUID+MRCP channel/request/插件 seq 建映射，再关联 turn，重复事件按源 ID 去重。后台另带 taskId、draftId、来源通话。使用进程内单调时钟算间隔，跨机以校准后的 UTC 与误差上界关联；不要相减不同 JVM 的 nanoTime。计时点如下，缺失值记 NA，不填零。

|编号|时间点与落点|当前可见性及补充|
|---|---|---|
|01–03|客户起声、最后有效语音帧、VAD 结束|R:1048–1089 只见检测事件；增加帧序号、采样时钟、能量判决和端点原因。用双轨测试录音标注校核，不把 START-OF-INPUT 当真实起声|
|04–06|ASR 请求、首个非空识别、最终结果|分 R:395 上传开始/EOF、后端调用开始、Provider partial/final、M.handle/handleInTenant:215、274、423–538 接受；HTTP 无 partial，另报首个非空 final，不伪造在线首字|
|07–09|业务开始、Embedding 起止、FAQ 与文档各自结束|M:956–982、A:698–749；附精确 FAQ、绑定查询、命中数量和阈值版本|
|10–12|完整请求组装、HTTP 发起、首字节|A:435–442，Provider.send:90–94，Support:57–69；区分逻辑 messages 和最终编码完成。记连接复用、响应头、首次 body onNext，线级首字节需传输层观测|
|13–16|首有效正文、首安全句、完整响应、决策解析完成|SSE 首 data、首个非空 content、reply 首正文、通过安全校验的完整句分开；无 SSE 标 NA。完整 HTTP EOF、外层解析、A:498–507、M:1498–1517 业务校验分别打点|
|17–18|工具起止、首段 TTS 请求|M:1174、1416、1564；区别工具校验、实际执行、工具返回；M:2097、W:344、P:125 起记录派发、消费、上游 POST|
|19–21|HTTP 首有效 PCM、WS 首 PCM、插件首段缓冲就绪|P:152–161，W:381–395，S:1431–1454，W:144–153；各记收/发、字节、音频时长，区分首非静音与首可解码|
|22–24|FreeSWITCH 实际混入首个有效样本、首个有效 RTP 发出、本轮播放结束|S:2025–2089 补首非静音帧；FS 媒体写出钩子、测试端 RTP 序号/时间戳与波形对齐；M:2438–2468 完成事件另记。终端录音验证真实听感，不能拿 CHANNEL_EXECUTE 代替|

每个请求记录排队、连接、首包、prefill、decode、输出速率、usage、有效上下文长度、缓存命中、状态码和重试原因；每轮统计逻辑决策数、实际 POST 数、工具数、TTS 请求/段/重试数、缓冲欠载及未播取消。线程池 active/queue/reject、SQL 连接等待/锁、vLLM waiting/running/KV、DCU、CPU、内存分实例采样。指标只用低基数标签，ID 用于受控追踪。生产禁记请求体、响应体、原音频、电话、户号、完整 URL 参数和密钥；现有 L:162、216、819 已见文本或号码，先整改日志，调试只用授权脱敏样本、短期留存。

主指标 = 23 − 02（同一媒体时钟校准），另报终端听感、06→21、02→06、01→05、18→19、18→21 和 21→23。将 01→05 作为从真实起声的 ASR 首字，另报服务请求→首字；TTS 从提交首个真实业务文本到首个有效 PCM，不用任意字节。并行阶段取关键路径，重试算入实际等待，不累加父子计时。

## 8. 优化顺序与回滚

下表收益全为**假设、估算或上界，不是已达指标**。按助手、租户灰度，每次仅变一个因素，配置保留版本，已进行的会话沿用原策略。安全、动作正确性与工单完整性先于速度。

|级别与措施|改动范围和预期|风险、兼容与回滚|
|---|---|---|
|P0 关联埋点、请求对齐|M/A/Provider/W/P/R/S，查实际模板、重试、缓存、后台排队；本身不承诺提速|控制采样、防隐私泄露，开关关闭详细追踪，保留聚合计数|
|P0 拆同池阻塞|W 改完成回调串行泵，或先把 P 的阻塞 HTTP 独立到有界池；决策与媒体调度隔离，记录拒绝、截止时间和取消；目标消除饥饿尾延迟|禁止无界并发和 CallerRuns 阻塞媒体线程；保持 WS 协议，灰度退回旧执行器|
|P0 分析与转换解耦|第 6 节事务边界，避免失败重跑推理；可减少第 2/3 次不必要分析|防双消费者、旧任务重复执行，灰度前对账；异常暂停新转换、留待审，不能回退已建单|
|P0 对齐模型和负载|确认嵌套关闭思考、实际模板、JSON 支持；后台限流或通过已有 ticketAnalysisModelId 指到独立资源，缩小排队|别名可能仍指同进程；保留原模型 ID、调度和超时，积压报警，可回切|
|P1 安全问答短路径|A:356、367–435，明确公开精确 FAQ 可绕开模型，命中时理论省约 3.16 s，精确命中还可能免向量；其余一次轻量决策，压缩空字段、重复摘要及历史|本例已搜文档，不能算作精确命中收益。必须保留咨询留痕、FAQ 学习、分类、改口和结束逻辑，危险/含歧义走旧路径；关闭短路径|
|P1 首段及上游合成|按第 4 节 W 内两段、同轮预取；若同机首块到 500 ms，可省约 892 ms；测试 Piper 直出 PCM、代理逐块透传|段间空隙、重复、断句；按服务商开关回整段，保留原 WAV 和无音频回退|
|P1 ASR 收尾|R 前置环形缓冲、场景静音和已支持的 WS 2pass；若实为 800→450 ms，理论尾等待减少约 350 ms，不保证实际|防切掉短词和号码，保留 HTTP_SENTENCE 与旧 grammar，按场景回退|
|P2 长期流水线|稳定前缀、受限 SSE 安全句、分段合成与播放并行；节省量看首安全句到最终结果的可覆盖区间|不对副作用动作提前执行，保留旧 JSON 解析，关闭流式决策|
|P2 连接及缓存|实测后调 5 s client 复用、静态提示预热、FAQ 版本缓存、插件分块环形队列，降低峰值和冷启动|防旧连接、过期知识和音色串用；按键版本失效、恢复原池和原缓冲，不清业务库|

**最小方案**：先对齐请求和计量，隔离 W/P 工作线程，确认实际模型参数与后台限流；只对无动作且已验证的完整 CHAT 试首段，复用现有 WS，保留现有业务决策、工具、工单模板及转接规则。工单事务单独发版。此方案主要降风险和 TTS 等待，**不足以保证 2.5 秒**。

**完整方案**：每通一个带 generation 的状态机，媒体和业务各有独立容量；确定性续跑和授权检查 → 精确公开 FAQ 或一次受约束决策 → 只读安全句闸门/完整动作闸门 → 受限有序合成 → 插件缓冲 → 播放完成确认。工具按幂等键执行，只有真实结果可播；话后分析消费不可变事实快照，独立队列与推理配额。不能提前播占位音，不用额外串行模型充当路由器。

**目标预算复算**：300 + 450 + 150 + 700 + 500 + 200 = 2300 ms，距 2500 留 200。若保持当前检索和模型外的残差，约 334 ms（5052−3157−1392−158，含准备、业务与音频链路），替换为上述四个核心目标后约 2434 ms，尚未覆盖未知 RTP、事件返回和抖动。200 的平台项须含所有未分配的串行开销。目前仅派发残差就约 210。700 指**可安全播报结果**，不是首 Token；查账还要计工具耗时，需按业务拆预算并测尾部，不将各阶段 P95 相加。

## 9. 复测与验收操作

### 9.1 隔离对照

1. 固定服务镜像、模型目录和模板版本、双卡拓扑、租户配置、实际话术、知识版本、采样参数和测试主机。预留独立测试号码、模拟用户与隔离工单库。先跑空载单路；测试端检测时钟偏差和丢包。不得对生产发起压测。
2. 依次跑同一个问题的原直连、同输入非流式、同输入 JSON、平台最终脱敏 messages 直连、平台同模型入口、完整电话。保持相同温度、思考、输出预算和网络路径；另把 96 与平台上限作为单独实验，截断记错误。固定题和随机题交错，分冷/热、后台开/关、并发和输出长度分桶。每组先预热 10 次，再至少 100 次，三题按原顺序复现。若完整请求直连也慢看 prefill/decode/调度；若仅平台慢看客户端排队、重发、网络、序列化。不能用不同输入做因果归因。
3. 后端根目录已有 `script/bin/benchmark-qwen3.py:186–198`，下列只做模型基线，环境变量必须是批准的隔离 /v1 地址和精确模型名；脚本内置题并非生产 messages，不作为电话验收。PY 原脚本硬编码地址，不直接跑。

```bash
set -eu
: "${TEST_V1:?隔离模型服务地址}" "${TEST_MODEL:?测试模型名}"
for n in 1 5 10 20 30; do
  python3 script/bin/benchmark-qwen3.py --base-url "$TEST_V1" --model "$TEST_MODEL" \
    --profile both --concurrency "$n" --requests 300 --warmup 10 \
    --temperature 0.1 --max-tokens 2048 --disable-thinking --output "baseline-c$n.csv"
done
```

4. TTS 单测固定 10、15、21、31、48、80 字和含数字、金额、长地址文本，各走直连/代理/平台三条路径；同时记录首个有效波形与 EOF。ASR 用同一 8k PCMA 源回放，人工标注最后有效帧、参考文本、号码和停顿；按 HTTP、WS 和不同静音配置对照，保留首次误截和重复率。

### 9.2 实际电话矩阵

- 在隔离 PBX 注册 20 个独立分机并让 20 个坐席实际登录、签入队列，记录每分钟在线数、心跳和接听；不能用单纯 SIP 注册代替在线。负载端使用能收发 RTP 的呼叫发生器或 SIPp 自定义媒体场景，先验证 SDP、双向媒体、DTMF、录音与路由。仓库未见可直接运行的本场景 SIPp XML，不能把模型并发当并行通话。
- 逐档保持 1、5、10、20、30 路 AI **实际在通**，每档均保留 20 席在线；另测 30 路 AI 加 20 席接听中的压力场景。每档 2 分钟预热、至少 15 分钟稳态且不少于 300 个有效轮次，独立重复 3 次；30 路另做 60 分钟耐久。完成即补呼，既做错峰对话也做同步停口突发，记录每秒速率、已接通峰值和最低稳定路数。20 席转接消耗 AI 并发时及时补呼。
- 每 100 通按 30 知识（含连续三题、无命中和指代）、25 营收（五类、零余额、分段号及更正）、10 无水核查、15 报修、10 投诉/咨询改口、5 反馈、5 人工/结束。机器人按上一句播完驱动下一段音频；另设打断、静默、噪声、弱音、连续“对”、用户挂机和紧急转接。注入超时、错误 JSON、TTS 首包前/后失败、断 WS、后台重复消费、人工同时修改草稿。故障注入与正常统计分列。
- 对账每轮预期动作、能力 ID、参数、知识依据、实际播报顺序、金额、工单类型、必填、来源、正文、唯一性及话后任务。测试现场危害、隐私泄露、错误金额、错办漏单、重复单、旧音频续播任何一项出现即暂停灰度。一般问答和识别准确率按相同样本与原版配对，禁止用更短错误答案换速度。

### 9.3 统计规则

按负载档、模型实例、场景、冷暖、故障与版本分组；同一层按 trace 去重，重试不是新一轮。输出总数、有效样本数、缺失事件数、均值 Σx/n，升序第 ceil(p×n) 个为 P50、P95、P99，合并原始样本后再求分位，不能平均各组 P95。P99 每组优先至少 1000 轮；小样本只作观察。对自然无播报的合法挂断/静默另列。失败、超时、取消、主动挂机单独标注，不能删除慢请求美化数据。

|验收项|分母和判定|
|---|---|
|首字和端到端|ASR ≤1000、TTS ≤2000、单轮 ≤2500、整轮 P95 ≤3000 ms；逐轮列超标数、比例和最大值，不用平均数替代单轮要求。无首字证据则未验证。统计有效业务答复，与失败率及全量达标率同时报告|
|业务错误率|错误轮数 / 应办理轮数；含错误工具、金额、丢答、错误转人工、错误工单。接口错误另按失败请求 / 实际请求，区分重试恢复|
|超时率|超过配置截止时间的轮数 / 应响应轮数；阶段超时单独计，正常要求人工不是失败。无响应轮计入未达标，不伪造延迟|
|接通率|有效呼入中收到最终接听且双向媒体可用的独立呼叫 / 全部有效发起呼叫，要求 >90%；另报 SIP 200、首个真实服务音和人工接通率。呼损、拒接、媒体失败不能从分母剔除|
|并发|稳态同时 AI ≥30 路、坐席 ≥20 在线；同报成功吞吐、各池积压与拒绝、模型等待、音频欠载、资源峰值和工单积压清空时间|

本阶段结论：现有三轮均未达到响应目标。先交付可追踪的同请求对照和队列隔离验证，再决定是减少生成量、改 TTS 服务还是调整推理容量。没有实测依据承诺优化后的绝对时间。

## 10. 第二阶段实施记录

第 1～9 节是改造前的取证和测量目标，行号按当时快照。以下以当前实现为准。**没有新的真实电话延迟样本**，本地测试不用于声称 P95 达标。没有改数据库、工单事务、分类、决策 JSON、子流程动作或结束策略。

### 10.1 改造范围

|环节|改造前|现在和文件位置|
|---|---|---|
|实时调度|收音后的业务与实时媒体共用执行器；WS 消费者等待排在同池的合成任务|AI 模块 config 下 AiKnowledgeProperties、AiRealtimeExecutorConfiguration、RealtimePool；service/AiRealtimeMrcpEventService 接收新一轮后交给决策池。媒体、意图、定时器仍分开。办事排队超时沿用已有语音故障预算，排队与开始执行用 CAS 争用一次处理权；队列拒绝不在调用者线程做推理。|
|模型|主要看模型整轮耗时|service/PhoneTurnMetrics 在业务轮建立、播放结束/失效/挂断时释放；service/impl/AiAgentApplicationServiceImpl 和 provider/OpenAiCompatibleChatProvider 拆开检索、请求、响应及解析。仍等待整个办事 JSON 通过校验；普通对话保留原 SSE。|
|播报|完整办事回复只合成一次；流式入口无音频时在回调做同步降级|service/SentenceSegmenter、provider/CustomHttpStreamingTtsProvider、realtime/AiRealtimeTtsStreamWebSocketHandler、service/AiRealtimeTtsInternalService。WS 消费者和 HTTP 执行器不同，回调只通知消费者处理回退。每次 SPEAK 仍一条文本、同一条 WS、同一个 seq，完成后只报一次段结束。|
|识别及媒体|Java 事件和插件日志分散|service/AiRealtimeAsrInternalService、ESL 模块 infrastructure 下 FreeSwitchAiRealtimeMrcpGateway、FreeSwitchEslCommandGateway。工作区同级 plugins/callnexus-recog/src/callnexus_recog_engine.c、plugins/callnexus-synth/src/callnexus_synth_engine.c 为独立原生源码，**不是 Java 包的一部分**。去掉原文、ESL 参数/响应和音频协议载荷日志。|

分段只在开关开启、完整答复已通过办事校验、CHAT/CHECK_MORE、没有待确认能力或活动采集、保留了原始答复且使用通用 HTTP 合成的 WS 路径时启用。普通对话的增量分句器不变。整句模式从左到右找自然停顿，首段目标 10～15 字，后续从 16 字寻找，末尾保留至少 6 字，最多 4 段。无合适停顿、短句、带数字、金额、日期、地址提示、户号、引号等保守整读，不硬切。条件开头不在第一个逗号停下。规则不是语言模型，专名与停顿仍需试听。

一个 HTTP 任务按顺序发请求，上一段 PCM 发完立即请求下一段，不等前段播完，不跨段并发抢序，不在 Java 拼整轮音频。PCM 模式按块读取（兼容受支持的 RIFF/WAV，解析头后重采样）；非 PCM 的 WAV 模式仍整**子段**取回再转换。插件直接 HTTP 模式仍整句缓存。WS 收到 PCM 后插件可边入缓冲边读，若下一段慢于前段播放就可能补静音，检查 underrunFrames。仓库没有现场 Piper 推理和真实代理配置，需按第 4 节分别测直连与代理首块，不能仅凭 Content-Type 判断流式。

首音等待 15 秒，已出音后空闲 10 秒，定时器每秒检查；HTTP 降级单段等待上限 15 秒；外层已有的故障策略可能更早生效。仅在 WS 未发送 PCM 时允许降级。开始发送与错误判断用同一把锁，部分出音后失败关闭会话，不重放前段。取消会清队列、关闭流并取消执行句柄；晚到回调检查轮次有效性。模型取消仅针对在途 HTTP 请求/响应流，不中断业务写入；远端是否停止推理需由服务端验证。

### 10.2 配置和回滚

配置在 callnexus-admin/src/main/resources/application.yml 的 ai 下。右栏是**服务容器环境变量**，不是前端配置。Compose 的 .env 只有被 environment 或 env_file 引用才会传进容器。

|配置键|默认值|变量|
|---|---:|---|
|decision-threads / decision-capacity|8 / 64|CALLNEXUS_AI_DECISION_THREADS / CALLNEXUS_AI_DECISION_CAPACITY|
|tts-consumer-threads / tts-consumer-capacity|32 / 32|CALLNEXUS_AI_TTS_CONSUMER_THREADS / CALLNEXUS_AI_TTS_CONSUMER_CAPACITY|
|tts-http-threads / tts-http-capacity|8 / 32|CALLNEXUS_AI_TTS_HTTP_THREADS / CALLNEXUS_AI_TTS_HTTP_CAPACITY|
|tts-early-segment-enabled|false|CALLNEXUS_AI_TTS_EARLY_SEGMENT_ENABLED|

线程数为正整数，容量为排队任务数，0 表示直接交接，不无限扩容。消费者每个活动 WS 占一条线程，HTTP 并行度按合成端实际承载能力调，避免只增队列。AI_POOL 中的 waitUs 是入池到开始执行的微秒数，active、queued 为该时刻快照，rejected 自进程启动累计；AI_POOL_REJECT 单列拒绝。不要把任务数当成同时通话数。

灰度前备份旧包、镜像及配置并排空测试节点通话。先保持 false，记录基线。仅给测试 server 注入 CALLNEXUS_AI_TTS_EARLY_SEGMENT_ENABLED=true，确认默认流式合成为 CUSTOM_HTTP、传输为 WS；按现场发布方式重建 server 容器。回退改 false 并同样重建（仅 restart 不会更新环境变量）。例如在测试 Compose 目录执行：

```bash
docker compose up -d --no-deps --force-recreate server
docker compose exec -T server printenv CALLNEXUS_AI_TTS_EARLY_SEGMENT_ENABLED
docker compose logs --since 15m server 2>&1 | grep -E 'AI_TURN_PERF|AI_ASR_PERF|AI_POOL(_REJECT)?|流式 ASR 首字|中途失败|回退 HTTP'
docker compose logs --since 15m unimrcp 2>&1 | grep -E 'vadEndEpochUs|finalEpochUs|AI_PLUGIN_PERF|underrunFrames|audio_ready'
```

服务名以 docker compose config --services 为准。退回线程池和埋点需恢复上一个 server 包及其配置。原生埋点需分别编译部署两个插件并重启测试 UniMRCP，回退用原镜像或原插件；不升级插件仍可用原协议和 Java 埋点。无需执行 SQL。这里的命令仅供现场操作，本次未执行。

### 10.3 日志读法

- AI_TURN_PERF 按 callId、leg、sessionId、turnId、generation、requestId 查一轮。requestId 是 Java 本轮随机标识，model1、model2 等是同轮 HTTP 序号，不是模型厂商 ID。仅覆盖已建立的实时对话轮次；开场、独立工作流信号和入池前拒绝不虚构轮号。失败、打断或挂断会提前输出，缺失阶段不能算成 0。
- 指标尾缀 Us 是相对 Java 收到最终识别事件的单调时钟微秒偏移（结束静默轮以静默处理开始为零）。beginSpeakingEvent 可为负；recognitionReceived 是收到事件而非 ASR 推理结束。businessStart 减 decisionQueued 为队列及租户切换耗时；retrievalStart/End、embeddingStart/End、faqEnd、documentEnd 用于区分跳过与实际检索。
- systemChars 为首条合成后的 system 消息，包含部分 agentChars、knowledgeChars，不能相加；historyChars 为实际历史正文，businessChars 为办事口径，capabilityChars 为能力说明和清单，ticketRuleChars、ticketContextChars 是规则和登记上下文，protocolChars 是基础协议。decisionSystemChars 为附加 system 消息总长度。按 Java UTF-16 长度统计，不等于 Token。
- modelPrepared 是逻辑请求准备完成，modelPrepareStart 是进入提供方构造请求，modelN.requestReady 是编码后，httpStart 是发起请求，headers 是交付响应头，firstBodyByte 是 Java 首个非空 body 缓冲，不是网络抓包。firstSse、firstContent 只统计 SSE 事件和非空正文，非流式为 NA。bodyDone 是 HTTP 订阅完成，envelopeParsed 是外层解析或 SSE DONE。decisionParseStart 为首次尝试解析，decisionParsed 为成功解析，decisionComplete 为取得决策；若重试，两者差值包含重试等待。safeSentence 是可播文本，不是开播。
- modelPosts / retries 分别统计 OpenAI 兼容请求和显式重试。inputTokens、outputTokens、cachedTokens 取 usage，未返回为 NA。stream 为发出的请求模式，thinkingRequested 为嵌套模板参数；模型服务未回传生效状态时 thinkingEffective=NA，不能根据缺少 reasoning 推定。其他提供商、网络握手、服务端排队及缓存缺失不做估算。
- toolStart/End、ttsDispatch、ttsConsumer、ttsQueued、ttsHttpStart、httpFirstAudio、wsFirstPcm、pluginReadyEvent、wsAudioSent、firstPlaybackCompleteEvent、lastPlaybackCompleteEvent 分别用于工具、合成、发送、插件确认、播放完成事件定位。httpTtsParts 统计本地合成分段尝试，含 WS 内 HTTP 回退。对比 pluginReadyEventUs 与 httpFirstAudioUs、wsFirstPcmUs 找出等待位置。以 leg + turnId + seq 关联 AI_PLUGIN_PERF 的 bufferEpochUs 和 firstNonzeroReadEpochUs；非零不等于人耳可听。
- AI_ASR_PERF 独立 asrRequestId 关联上传结束、首字与最终返回。原生识别按 MRCP 通道和 seq 看 vadEndEpochUs 和 finalEpochUs。现有识别上传不带可靠的 Java 轮次关联键，不用时间最近的并发请求硬拼。VAD 不暴露最后一帧真实人声，Java 不知道插件本机时间、FS 混音、首包 RTP 或话机出声，标 NA。跨机只按校时后的 epoch 对照，不直接相减 JVM 偏移。不要开启原文或认证头调试。

### 10.4 复测

本地结果：AI、ESL 模块及依赖的 test-compile 成功。AI 定向 Maven 测试 130 项通过，0 失败、0 跳过，含 30 路同步起跑。联合 test 在依赖模块 callnexus-agent 遇到 Surefire 分组缺少测试引擎，未改依赖；另用 JDK 17 JShell 加载编译产物和 JUnit Platform 1.12.2，单独执行 FreeSwitchGatewayRuntimeQueryTest、AgentPcmaDialStringTest，11 项通过，0 失败、0 跳过。不是全仓测试。当前 Windows 环境未找到原生编译工具和 Docker，两个 C 插件尚未编译验证；须在带 UniMRCP/APR 的构建环境复核。未连接生产数据库或现场电话服务。

在后端目录用 JDK 17、已缓存 Maven 依赖执行：

```powershell
mvn -o "-Dstyle.color=never" -pl "callnexus-modules/callnexus-ai,callnexus-modules/callnexus-esl" -am "-Dprofiles.active=dev" "-DskipTests=true" test-compile
mvn -o "-Dstyle.color=never" -pl callnexus-modules/callnexus-ai -am "-Dprofiles.active=dev" "-Dtest=CustomHttpStreamingTtsProviderTest,AiRealtime*Test,SentenceSegmenterTest,Guided*Test,FunAsr*Test,PhoneTtsPipelineTest,PhoneTurnMetricsTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-DskipTests=false" test
```

1. 本地 PhoneTurnMetricsTest 验证非流式首正文不可用、实际 usage 与挂断取消。PhoneTtsPipelineTest 以本机 HTTP 返回可区分的 PCM，检查顺序、短长句、保护文本、关闭开关、迟到任务、第二段失败、阻塞读取消和拒绝。30 个消费者同时到达屏障后在独立的 4 条 HTTP 线程上合成，必须全部完成且无错误。这不是 30 路真实电话容量测试。
2. AiRealtimeTtsInternalServiceTest 用可控时钟分别触发首音与连续静默超时，验证迟到回调被丢弃；AiRealtimeTtsStreamWebSocketHandlerTest 验证 WS 出音后中断及失败不重播。真实端另按第 9 节做单路和 30 路、开关各一轮，用相同模型、音色、采样率和知识库。
3. 测试电话问同一长知识答复，检查开关前后文本完全一致、启用后 httpTtsParts 大于 1 而 SPEAK 次数不增加；查余额、分段报号、确认户号、报修地址、转人工、结束、外呼各走一遍。分别在首音前、首段中、第二段请求时打断或挂断，确认旧音频不再发出，无重复播报、吞字或跨轮串音。
4. 隔离环境让 TTS 首包延迟、第二段失败、代理合并输出，核对回退次数、池等待和恢复情况。结合双轨录音测最后有效人声至首个实际答复的 P50/P95/P99、段间空隙、欠载、拒绝、超时和成功率。出现重播、语义断裂或延迟恶化即关闭开关。工单事务回滚另案；下一阶段再依据实测考虑精简协议或安全流式输出。
