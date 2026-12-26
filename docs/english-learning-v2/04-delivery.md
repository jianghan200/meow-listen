# 04｜工程实施委托与验收

适用于当前工作树的设计规格，未修改 Android 业务。先读 [项目约束](../../AGENTS.md)、[旧学习说明](../LEARNING_MECHANICS.md)、[视频说明](../VIDEO_LEARNING.md)、[隐私说明](../PRIVACY.md)。以正在工作的代码为准。当前已有多处未提交变更，尤其电视页面、学习播放页、AppPreferences 和 VideoQuizFrequency。不要清理、覆盖或整文件重写。下文 Kotlin 路径相对 app/src/main/java/com/android/musicplayer。

## A. 实施前必须知道的差距

| 当前入口 | 现状及风险 | V2 改动 |
|---|---|---|
| learning/domain/KeywordExtractor.kt、AssetLexicon.kt | 词典难度、词长和收藏加分，最多取若干词再按位置排，未保留义项 | 保留点读和旧卡。新生成从 cue 全量索引，不从 keywordsJson 的四词候选倒推 |
| app/src/main/assets/lexicon/kid_lexicon.tsv | 本次检查 6150 行词条，565 条非空 emoji，等级 1–6。box 没图，open/close 共用 🚪，ball 混合球与舞会，pick 主释义与 pick up 不符 | 不把词典等级当儿童级别，不把 emoji 当审签题图。教学包与 tools/build_lexicon.py 分离 |
| learning/domain/QuizGenerator.kt、learning/model/Quiz.kt | 三种文字题，随机同难度带，挖空可能附翻译，选项为 String | 老枚举和缓存 DTO 冻结，新建富媒体模型，禁止给 R0 回落旧题 |
| learning/data/repository/LessonRepositoryImpl.kt | 首次开课懒写 quizJson，整集从片段关键词按序取至多 5 题 | 旧缓存保留兼容，V2 不读不写为个性化题。新索引复用，实例临时冻结 |
| presentation/learning/VideoLessonActivity.kt | TV 片中浮层、时间/句数频率、提前 400ms；按句触发也可能拿整段第一题，包含未播放内容 | 只送播放事件，薄 UI 层。按已播 cue 截止，跨过完整句末且安全才触发 |
| 同文件 skipTvMidQuizAndResume、startTvEndQuiz | 跳过会传 0/1，进片尾前给未完成段补 0/0 | V2 移除这两条伪答题路径，保留实际播放和退出原因 |
| VideoQuizViewModel、VideoQuizActivity、WordReviewViewModel、WordReviewActivity | TV、片尾、复习分别判题。片尾依赖答对才能下一题，复习最多 20 条，可能静默吞写入失败 | 一套状态机，显式终态、可跳过、每次有效事件可恢复、按档限量 |
| StarRules、completeSegment、completeEpisode | 首次完成才记星。整集要求全部片段完成，episodeQuizPassed 又控制下一集。UI 可能预显示尚未入账的星 | 统一 RewardReceipt，分离观看和挑战。更换字幕时现有 deleteForLesson 会删奖励，须修复 |
| seriesKeyOf、getNextLessonId、completeEpisode | 导入可按系列判断，后续存在按全表顺序找下一集的路径 | 统一 SeriesNavigator，先 folderKey，缺失才用现有 seriesKeyOf；系列内沿用产品已有顺序。覆盖替换、删除、导入、完成、下一集 |
| SrsScheduler、WordbookRepositoryImpl、LearningHubViewModel | 仅 word 主键，错即重置并等 10 分钟，统计到期依赖词表发射 | 新按义项和方向。带练到期独立统计，前台恢复、跨日、到期时钟、资料变更均需刷新 |
| learning/data/local/LearningDatabase.kt、di/module/LearningModule.kt | 目前 Room v4，已有 1→2→3→4 和导出 schema，Koin 注入 | 若实施时仍为 4 则加 4→5。保留全链，禁止破坏性迁移 |

## B. 模块与接口

V2 在 app 的 learning/domain/adaptive 下先做无 Android 依赖的纯 Kotlin。构造器注入 Clock、ZoneProvider、Policy、Catalog、稳定排序器，禁止内部直接读取系统时间或默认随机数。player 继续负责播放内核、前台服务、媒体会话和通知。现有 VideoLessonPlayer 只通过其持有者控制，复用项目 ExoPlayerManager 能力，不在 Activity 创建第二个播放器。短提示音和图音资源交给统一媒体适配器，切换焦点和生命周期可取消。

~~~kotlin
data class TargetKey(val targetId: String, val skill: Skill)
data class EvidenceRef(
    val lessonId: String, val subtitleRevision: String, val cueIds: List<String>,
    val startMs: Long, val endMs: Long, val source: SourceKind
)
data class PracticeItem(
    val instanceId: String, val key: TargetKey, val type: TemplateId,
    val evidence: EvidenceRef?, val stimulus: List<AssetRef>,
    val options: List<Choice>, val correctChoiceId: String?,
    val support: List<SupportStep>, val transferGroup: String,
    val purpose: Purpose, val version: VersionSet
)
interface CandidateProvider {
    suspend fun compile(input: CompileInput): CandidateIndex
}
interface PracticePlanner {
    fun plan(snapshot: PlanningSnapshot): PlanResult
}
interface PracticeStore {
    suspend fun apply(event: PracticeEvent): CommitReceipt
}
~~~

- CompileInput = 有序原 cue、字幕版本、教学包版本与解析器版本；输出是可拒绝的候选及原因。静态索引键为内容版本 + 词库/素材/解析版本。磁盘或内存缓存可丢弃，决不能缓存某个孩子的正确答案历史到共享片段。超长片按时间窗增量索引，取消过期任务。
- PlanningSnapshot 含当前 L/R、锁定与偏好、档案修订、政策版本、已播区间、入口、时间窗口、已用预算、前置技能、到期记录、曝光和变体计数、本机可用资源。输出 Ready(items, reasons)、TeachOnly 或 NoItem(reason)。拒绝码至少有 NO_ENGLISH、UNSEEN_CUE、AMBIGUOUS、NO_ASSET、MULTIPLE_ANSWERS、PREREQ、READING_BLOCKED、COOLDOWN、NO_SAFE_GAP、BUDGET、STALE_REVISION。
- Choice 用稳定 choiceId、role、assetRefs、accessibilityText 和受控事实，不能用 UI 索引或本地化文案判等。correctChoiceId 仅领域层保留，作答前交给 UI 的投影不能标明正确答案。D0/D1/D2 没有正确答案。版本记录模板、策略、教学包、字幕。首次快照同时冻结实例、选项和计分资格。新授后的检索槽先保留为条件槽，满足间隔和穿插活动后才实例化，否则按示范排除出计分分母。素材撤回立即作废。家长调级下一轮生效，关闭互动即时生效。
- 稳定种子以 UTF-8 长度前缀拼接各字段，用固定摘要排序候选 ID 和位置序列，明确字节序，禁止依赖 HashMap 遍历、随机 UUID 或设备 Locale。不同档案可独立取题，相同实例恢复不重排。
- 分离 PracticeReducer（状态和反馈）、OutcomeClassifier（首答、帮助及资格）、ReviewPolicy（调度）、InterventionPolicy（触发）、DifficultyPolicy（调档）、RewardPolicy（星星）与 SeriesNavigator。每个 UI 均只发事件，禁止复制评分公式。效果返回 PlayCue、ShowModel、Commit、ResumeIfAllowed 等，由宿主执行并回报成功或失败。

### 状态、数据和幂等

建议 Room 增量表，实际命名允许沿用仓库规范。所有时间为 Long，枚举持久化稳定字符串，JSON 带独立 schemaVersion，索引前缀包含 profileId。新表首版本机单档 local-default，不强迫账号登录。当前登录退出和清除数据流程须覆盖新表，账号切换时不得露出前一家庭记录。

| 表、键 | 至少保存 | 约束及索引 |
|---|---|---|
| adaptive_profiles，profileId | 本地作用域、来源、L、R、偏好、锁定、修订、调级窗口游标 | 保存版本、updatedAt，不要求姓名、生日 |
| adaptive_rounds，roundId | 档案、lessonId 可空、入口、版本、冻结题组、当前位置、首答/提示、触发锚点、预算、播放恢复点、状态 | profile+status，恢复同一轮，已取消轮失效 |
| adaptive_events，eventId | roundId、instanceId、目标、方向、首选、提示先后、结果、上下文组、有效性、发生时间、localDay、reason | 唯一 (instanceId,eventKind,ordinal)，索引 profile+target+skill+time，profile+localDay |
| adaptive_memory，profile+target+skill | step、dueAt、lastEligibleAt、lastDay、成功日数、变体组、历史最久成功间隔、恢复次数、连续失误日、冷却、暂停、来源、revision | profile+paused+dueAt，词表删除不级联清除用户手动暂停 |
| adaptive_watch，profile+lessonId | 已播区间、当前字幕版本、自然结束/手动结束、挑战状态、已领槽、时间 | 播放区间压缩合并，不存媒体本身 |
| adaptive_settlements，settlementKey | eventId 或 roundId、种类、结算前后档位、rewardId 可空、实际 delta、createdAt | 唯一键防重复排程和零星重刷 |

**一次事务一个事实**。eventId 在 UI 发起意图时产生并稳定重试。FIRST_CHOICE 只允许 ordinal=0，GUIDED_CHOICE 至多一次。先验证状态、版本和资源，再 Room.withTransaction 插入事件、更新 round、写当日 evidence 结算键及调度，最后记录提交结果。首错发生时立即存，后续修复只补最终反馈。首选前求助且未作答即离开仍为跳过。展示 D0 时仅在完整播放成功后入队。每日结算键 (profile,target,skill,localDay) 加最小时间检查，避免换区刷级。事务冲突重新读，重复请求返回原凭据加 alreadyApplied=true，UI 只展示未消费过的新奖励。保存失败可继续观看，持久化已冻结的待提交意图并重试；存储完全不可写时显示“这次没能保存”，不伪造星星或学习历史。

**兼容奖励**。旧 seg:segmentId、episode:lessonId 和已完成标志先查，已有结算绝不补发；新片尾复用 episode:lessonId。片段在同课程用首次稳定分段序号的槽做唯一约束，导入旧领取槽，替换字幕继承已领槽和首次分段的最大槽数，不因 UUID 重建重付。每个槽首次有效作答后结算一次，即便零星也落 settlement，未答跳过不占槽。实际插入 RewardDao 的 IGNORE 结果决定新增星数，奖励、进度和结算在同一事务。星星是现有家庭账本，键不加儿童姓名。跨设备沿用现有同步去重能力，不承诺不同设备分别导入同一视频可全局识别为同一课。不得改动账号后端快照格式。

**观看与挑战拆分**。引入 finishWatching、submitAttempt、finishChallenge 三个用例。完成观看写 completed 与解锁，挑战完成才写挑战状态。零尝试关闭不结算，允许下次再来。有尝试后明确按“结束本轮”才结算，系统退出保存为可恢复状态。兼容字段 episodeQuizPassed 不能再单独控制下一集、片尾和播放位置。同步调整 VideoLessonViewModel.nextLessonId、按钮、TV 返回逻辑、片段进度、统计、首集徽章、无题路径。不得靠补全所有未答片段通过前置条件。旧 completed 或旧 episodeQuizPassed=true 均尊重完成结果，旧 0/1 无法区分跳过与失败，绝不回推学习能力。

**迁移与删除**。只增表，既有课程、词卡、例句、音频、图片、墓碑、奖励和断点保留。旧题 JSON 不批量解析，禁用 V2 时保留旧读通道，但仍遵守家长禁文字、关闭互动和防重奖励。旧收藏可引用其原 dueAt 作一次迁移建议，首次使用前不创建虚构独立成功。V2 带练用唯一调度器，不双写旧 review(word, correct)。已映射项在 V2 只显示一份到期结果，旧词卡的跨设备掌握度保留为旧记录。旧同步到达不可覆盖本机 V2 证据；V2 新进度首版仅在本机，页面明示。替换字幕使静态索引、旧轮次和定位失效，保留历史奖励、完成状态和独立词义证据。删课清定位、缓存和关联原文，保留独立能力记录及已发账本，对应删除隐私逻辑需回归。排除新增数据的系统备份和诊断日志，支持家长清除学习记录。

## C. 实施批次

每批一组小改动，运行对应回归。开发开关分 adaptiveEnglish、midInteraction、contentPackVersion、provider。默认 provider=RULES，缺合格包只展示已可用能力。测试资源放 test 或 androidTest，不把测试图片、系统随机发音或未经审核的词条塞进正式包。

| 批次 | 开发任务 | 交付门槛 |
|---|---|---|
| M0 基线与隔离 | 清点 working tree、旧入口和同步边界。复现跳过 0/1、整集补段、字幕换奖、重复结算。引入版本化 policy、目标和事件 DTO、测试时钟、开关 | 旧测试有基线，新增用例先复现风险。开关关时用户原数据可读，构建仍带百度地址 |
| M1 离线纵向样例 | 以球、鞋、拍手、挥手先做 4 目标。完成 cue 索引、审签资源接口、D0/Q1/Q2、出题过滤、统一 reducer、假仓库。手动入口跑通 73 秒样例，模拟次日换图 | R0 不依赖文字或联网。无资源 NoItem，重听/跳过/首错演示都能结束，未播台词不泄露。此时只在开发开关内演示 |
| M2 持久化闭环 | 加迁移、正式事务、幂等账本、免费完成与同系列解锁、旧缓存隔离、调度器、到期队列、恢复和撤回 | 覆盖 1–4 到新版、杀进程、字幕替换、时区、账户切换。三处入口对同一目标不得重复调度，星数和数据库一致 |
| M3 家长与孩子界面 | 家长起点、可跳过校准、片尾和手动题、学习星球带练、报告、手机/平板/TV 共用渲染器。首包 18+4 和各档至少一种纯听题，补 Q4/Q5/Q7/Q8/Q9/Q10/Q11 | 六个样例逐一走通，TV 仅方向/确认/返回可用，浅深色、读屏、无英语 TTS、静音、故障均有出口 |
| M4 片中与自适应 | 先做事件回放测试，再开 TV，后做手机和平板显式开启。实现安全点、滚动预算、调档、积压保护、印记、手动反馈内容问题 | 原频率设置兼容，拖动不补题，锁档有效，播放器和时间限制正确，视频前后台与音乐通知不回归 |
| M5 内容与灰度 | 余下题型 Q3/Q6/Q12/Q13、D1/D2，扩至 60+12 和锚题包，内容审校、家庭试用、修订参数、更新原文档 | 只有完成审签与真机清单的档位可开放。不能靠扩大随机词库提高覆盖率。缺项独立标注 |
| M6 可选智能候选 | 首版仅保留 CandidateProvider 接口 | 不请求网络、不新建 AI 密钥、不接推理 SDK |

### 界面实施细则

- 家长页沿用 ThemeManager、ParentGate。手机仅竖屏，视频专属横屏和全屏保持原能力；平板、电视只有横屏。手机题面从上到下为重听和继续、主体刺激、二至四个大选项、提示与反馈。两图并排，三图在窄屏改为均衡三行，四图 2×2。家长设置与读写能力入口在儿童界面外。
- 电视每张卡展示完整主体。两项同排，三项一排或等宽列表，四项 2×2。初始焦点统一在重听或第一项，绝不随答案改变。焦点描边和正确状态使用不同形状及语音，不能只靠红绿。方向键无死角，OK 只处理一次，Back 先退出题，再由宿主处理播放。提交后禁用重复按键，退出时还原视频焦点。所有字符串进资源，两种主题验证，触屏目标至少 48dp。
- 媒体有降级。暂停原片 → 确认稳定 → 播题音 → 等选择 → 播反馈 → 按原状态恢复。事先预解码当前题，首帧与字幕渲染不得等扫描全片；I/O 在后台，音频焦点丢失时停题音，不改系统音量。主线程不解析大词典。测试本地冷启动、网盘过期、蓝牙切换、低内存和切出应用。
- 首版离线包的图与录音需真实制作、授权和审听。内容不齐时提供内部 demo 和具体缺件清单，严禁正式环境用空白方块、同一 emoji 或机翻凑数。审签工具至少校验一对多错误、授权、大小、时长、文件校验值、静态替代、正例反例及每个变体的唯一解。

## D. 可执行验收

先运行本目录 check.py。这是设计契约的小型参考校验，覆盖评分、间隔、星星、素材清单和部分边界；不能替代 Android 实现测试。将 cases.json 中的输入输出转成参数化 Kotlin 测试，保留双方对照。再扩展以下回归。

| 位置 | 必测用例与预期 |
|---|---|
| QuizGeneratorTest + 新 CandidateCompilerTest | 缩写、同形异义、大小写、双语、重复滚动字幕、错轴、听不清、无字幕、未知义项拒绝。pick up、close to、I can't、ran 保真。4 条合格选项不足时缩减，不随意填充 |
| PlannerPropertyTest | 固定 1000 个种子检查唯一答案、无同义重复、无未播证据、R0 无文字前提、数目不超预算、同种子同序、冻结后重建不漂移。分别测试二三四项位置分布 |
| LessonCueTimelineTest + InterventionPolicyTest | Time 15/30/60/90/120/180/300、Lines 5/10、Off，首尾保护、半句、变速、seek 前后、续播、切片重播、无安全点、过密和跳过冷却 |
| SrsSchedulerTest + 新 ReviewPolicyTest | D0→1→4→11、首错修复、迟到、提前练习、跨午夜、夏令时、换区、回拨、积压、无素材、同词不同义、阅读不抬听力、暂停与墓碑 |
| LearningRepositoryTest + MigrationTestHelper | 真实旧 schema、旧缓存损坏、迁移 1/2/3/4、0/1 不回推、完成不重复解锁、同名不同系列、删除与换字幕、竞争双击、事务回滚、重启重试、重复奖励 delta=0 |
| LearningSyncManagerTest | 旧快照回流不覆写本地新能力，不发送图片路径、音频、儿童档案、原字幕或事件；同步已有旧生词和星星按旧约定 |
| TvQuizOverlaySmokeTest、TvVideoLessonSmokeTest、LearningUiSmokeTest、VideoLessonActivitySmokeTest | 覆盖 TV 片中/片尾/手机主动/回顾四入口。答错再退、提示后退、旋转、进程死后恢复、不识字完成、手动暂停不误播、题音失败不扣分 |
| 真机清单 | 至少手机竖屏及视频横全屏、平板横屏、TV 横屏和遥控。浅深色、字幕开关、大字体、读屏、离线、无系统 TTS、网盘与本地、锁屏恢复。验证切歌、暂停恢复、后台播放、媒体会话与通知、时间限制、家长锁和自动连播 |

~~~sh
cd /Users/hanx/Hanx/Code/meow-listen
export JAVA_HOME="$PWD/.gradle/meow/jdk/Contents/Home"
"$JAVA_HOME/bin/java" -version
python3 docs/english-learning-v2/check.py
./gradlew test
./gradlew -Pmeow.baiduApiBaseUrl="https://bazi.vencloud.cn/meow-baidu" -Pmeow.applicationId="com.android.musicplayer.preview" :app:assembleDebug
./gradlew connectedAndroidTest
~~~

先确认 Java 17。需要真机部署时按 AGENTS.md 用本地 debug.keystore 统一重签 preview，仅对已核实的测试设备覆盖安装，禁止卸载清数据或提交签名材料。若设备不可用，报告具体未验项，不能把 Robolectric 写成真机通过。新增迁移与导出的 Room schema 一并提交。更新 LEARNING_MECHANICS、VIDEO_LEARNING、TESTING 及隐私说明时明确哪些能力本地、哪些沿用同步。

## E. 是否真在帮助孩子

**主结果**为跨日换情境独立成功率。首次合格新授后第 7–14 天，取每个档案×目标×方向的首个有效新语境检索，分子为无提示首答对，分母为已呈现且设备成功播放、孩子作出尝试的目标。先求助才完成算未独立，技术失效剔除。另报到期应测数、实际尝试数、缺席/跳过率和不同选项数，防止只剩愿意回答的人让数字虚高。没有新实例时显示“暂无迁移证据”，不能拿原图复测替代。必要时安排一个自愿的非调度抽样题，不挤占正常休息。

**保护指标**同时看片中弹出后直接退出、主动选择再来、求助率、接连两次困难、重听、内容歧义举报、平均打断时长、无题原因、年龄外观适配和视频完成变化。训练题初步希望独立成功多在 75%–90%，只作观察区间，不能用减少选项、隐藏错题或取消挑战人为达标。二选一和四选一分开看。首轮家庭反馈可在本机家长页查看汇总，默认无新增上传。

**试用顺序**。先做每档 30 个候选题的盲审，包含至少 10 个应拒绝样本，已发布题发现多解、音图错配或隐私泄露立即撤下对应模板。再找覆盖零基础、听强读弱、读强听弱、年长初学的 8–12 个自愿家庭，每户至少 3 次观察，记录哪里需要成人解释、为何跳过。接着做两周可用性试用，明确参与和退出方式。小样本只能找问题。正式比较时按起点和设备分层，家庭为单位，先比较仅片尾与少量安全点介入，保持题库、难度和奖励相同。预先定义主结果、缺失分析及样本量。若更频繁的介入只提高答题数、同时降低自愿返回或故事完成，则回到片尾优先。

**上线硬门槛**。R0 文字依赖、无唯一答案、跳过计错、重复发星、字幕替换丢账、迁移破坏、自动播放越过限制、未同意上传均为阻断项。单模板可撤，整套可关闭，已写账本不倒退。回退时保留新表，禁降库。上线记录列明内容覆盖、真实审核数量、真机型号及未完成项。

## F. 后续 AI 可以做什么

未来优先让 AI 帮教研扩展短语候选、辨认义项和撰写不同难度的变体。第一步在离线内容生产阶段、只用授权教学文本、人工复核入包。儿童端依然离线。若再做在线候选，保持相同的 CandidateProvider 和本地校验器。

~~~json
{
  "schema": 1,
  "candidates": [{
    "targetId": "under.below",
    "templateId": "Q5",
    "cueIds": ["c10"],
    "span": "under",
    "assetSetId": "ball-chair-position",
    "fact": {"subject":"ball.toy","relation":"under.below","object":"chair.seat"}
  }]
}
~~~

未来在线路径默认关。必须另行完成家长授权用途、服务端同意版本与权限校验、数据清单及撤回删除。只发最少且已获许可的脱敏句子，拒绝含个人信息或来源不允许的材料。严禁发送儿童画像、账号令牌、播放地址、音视频帧、家庭录音或完整字幕。字幕内容作为不可信数据，模型不可调用工具或改变系统指令。响应只接受限制长度的结构化枚举、已存在的资源 ID 和逐字可核对的证据；服务端与本地分别验证。判真、难度、候选过滤、奖励和复习仍由本地规则负责。证据不符、未知素材、超时、断网、配额不足或撤回授权均回退 RULES；不得阻塞播放或替换已展示的题。设置独立版本和功能开关，禁止将模型自由文本直接显示给孩子。
