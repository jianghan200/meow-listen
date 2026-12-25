# 看动画学英语（视频学习）

「看动画学英语」是内置在「猫听听」里的家长可付费功能：家长可以导入自己手机或平板上的
动画和 SRT/VTT 字幕，也可以直接从已连接并授权的**百度网盘**选择动画和字幕（视频不复制到
本机）。孩子可以整集连续看动画，按 SRT/VTT 字幕切上一句/下一句，点词、跟读并选做答题；
完成整集挑战后解锁下一集。账号是 App 自己的家长邮箱账号，不是游戏平台账号。

## 已实现的功能

### P0：学习闭环（本机导入的课程可离线使用）

- 从系统文件选择器导入本地视频（只保存长期读取 URI，不复制、不上传视频）。
- 从已授权的百度网盘选择视频和 SRT/VTT 字幕：复用现有网盘的 OAuth 授权、分页目录、
  dlink 解析与 `CloudPlaybackDataSourceFactory` 过期刷新；只保存
  `baidu://track/<fsId>?path=...` 引用，播放和读取字幕时按需从百度网盘获取，不复制视频。
  选择视频时会自动在同一网盘目录搜索同名/同前缀字幕（如 `xxx.srt`、`xxx.en.srt`、
  `xxx.vtt`），匹配到后直接读取字幕并完成导入，无需再手动选一次字幕。
- 导入可选 SRT / VTT；程序自动识别 UTF-8 / UTF-16 / GB18030 与双语字幕，逐句解析为
  cue 时间轴。为了生成可选答题，cue 会按固定规则分组为学习单元：相邻 cue 间隔超过
  2.5 秒、或累计超过 30 秒 / 6 句 / 280 字符时另起一组（超长单句除外）。该分组**只用于
  可选的答题与星星**，不作为播放边界，也不会自动暂停或强制弹窗。
- 整集连续播放器（Media3 ExoPlayer）：
  - 默认从头到尾连续播放，不因句子或学习单元边界暂停；播完有完成提示；
  - 「上一句」「下一句」按 SRT/VTT cue 的起点跳转（保持当前播放/暂停状态，首句/末句有提示），
    进度条与时间显示整集播放进度，句子面板和字幕叠层跟随当前 cue；
  - 「单句循环」循环当前字幕句，「再听一遍」从当前句起点重播；
  - 播放中自动隐藏画面中央的播放/暂停按钮，轻点画面可临时唤出；暂停时显示；
  - 播放前用课程缩略图/自动截取的视频画面覆盖黑屏，首次渲染出画面后再隐藏封面；
  - 字幕叠层只显示当前 cue，不在画面上叠加「第 xx 句」标签（句序号留在句子面板）；
  - 句子面板中点击任意英文单词查词；重点词/短语高亮（按当前句过滤）；
  - 中文翻译开关、重点句型、例句与词性。
- 缩略图：导入本机/网盘视频时自动截取一帧保存到 `files/learning_thumbs/`；缺失或文件失效的
  旧课程会在课程库后台自动补帧，播放页在元数据取帧失败时还会从首帧渲染画面兜底保存。
- 单词说明：离线 ECDICT 精编词表（约 6,150 词，含表情图、词性、音标、中文释义，以及来自
  ECDICT `definition` 字段的英英释义），底部卡片加入/移出生词本；生词本详情展示来源句、
  英文释义和收藏时的动画语境。
- 生词上下文收藏：在动画里加入生词本时，除单词本身外还会保存当时的视频画面快照、对应
  句子的音频片段（本机视频直接提取；网盘视频按需读取远程音轨切片），以及来源动画标题、
  lessonId、句子起止时间点。生词详情中可查看画面、播放原句音频，并「回到动画这一刻」
  直接打开对应动画并跳到当时的时间点。画面与音频只保存在本机，不参与云同步。
- 生词本：待复习数量、间隔重复（SRS）复习与掌握度；复习题从词表生成。
- 选做片段测验：每段 2–4 题（词义/选词/补全句子），一次答对计星；「答题闯关（选做）」
  默认挑战当前句所在单元，已完成的单元会跳过到下一个未完成单元；不会打断连续播放。
  已解锁课程的所有单元都可直接作答，旧数据在读取时自动归一化。
- 结课挑战：全部单元答题完成后可挑战整集测验，通过后解锁下一集。
- 学习进度、星星、徽章与学习时长写入独立 Room 数据库；不触碰原有 `AppDatabase` 与歌曲数据。
  学习页/测验/单词复习在前台的时间由 `LearningSessionTracker` 记录为学习会话，供报告统计。
- 家长端学习报告：累计时长、次数、片段、星星、生词、活跃天数、连续天数、最近动画、徽章。

### P1：家长账号、会员、同步、AI

- **家长账号**（`POST /v1/learning/auth/register|login` 等）：邮箱 + 密码，密码由后端
  PBKDF2-HMAC-SHA256 哈希；App 只保存 Keystore 加密的会话 token；支持登录、注册、退出、
  刷新、注销账号。
- **家长同意与隐私**：注册前必须勾选同意；登录后可在「家长账号」中补签。AI 功能在本地
  先检查同意版本，再检查会员；隐私说明在 App 内可查看，另有 [docs/PRIVACY.md](PRIVACY.md)。
- **会员权益**：一个 `premium` 档；当前通过兑换码开通/续期，支付渠道不在此仓库中实现。
  AI 功能每次调用都要求有效会员，服务端在 Bearer 鉴权后再次检查，免费/过期返回 402。
- **云端同步**：登录后同步生词本与奖励快照（`schemaVersion: 1`，含已删除单词以便跨设备
  传播删除），使用服务端 revision 做条件更新；409 时合并并最多重试 3 次。动画视频、
  字幕文件与跟读录音不上传云端（仅 AI 调用时按需上传音频）。
- **AI 生成字幕**：仅对本机视频的音频轨做重新封装（M4A），**不上传视频画面**；成功后替换
  字幕并重置该集学习进度（会先提示确认）。无音轨或音频格式不支持时给出明确提示。网盘
  视频的在线音频轨提取尚未接入，网盘视频请选择 SRT/VTT 字幕；对应的 AI 入口会隐藏。
- **AI 小老师**：单词卡片内按需调用，只发送单词和当前例句文本，返回儿童友好的中文解释、
  词性、例句与提示；结果可补充离线词表中没有的词。
- **重试与错误**：登录过期、会员过期、未配置、上游失败、音频过长/无音轨等均有用户可读
  提示；需要登录/会员时会引导到家长账号/会员页。

### P2：发音评测、奖励与游戏联动

- **跟读录音回放**：P0 即支持，录音只存在本机 `files/recordings/`；不做评分。
- **AI 发音评测**：仅当有本次录音且会员有效时可用；上传 16 kHz 单声道 WAV 与参考文本，
  显示发音分数、识别文本并写入片段进度。会员/同意/识别失败有对应提示；不保存服务端
  音频。
- **星星与徽章**：片段、整集与结课奖励写入 `learning_rewards`；「我的奖励」页展示星星、
  徽章与最近奖励；「学习报告」向家长汇总。
- **游戏平台联动**：家长账号生成 8 位一次性绑定码（10 分钟）；游戏平台服务端用
  `X-Meow-Service-Key` 调用配对接口；App 通过新增的
  `GET /v1/learning/integration/status` 显示绑定状态。登录后，App 在同步时把未派发的
  奖励事件发给 `/v1/learning/rewards/emit`，服务端按事件 id 幂等去重，并在配置了
  webhook 时用 HMAC-SHA256 签名转发给游戏平台。

## 不在本次范围

- AI 对话式外教（口语对话/自由问答）。
- 网盘视频的 AI 字幕生成（在线流式音频轨提取）与网盘的离线缓存/转码；当前网盘视频直接
  在线播放，字幕可由本机或网盘选择 SRT/VTT。
- 真实应用商店支付/IAP：后端提供管理员发码与回调发放会员，客户端提供兑换码入口。
- 对 AI 小老师生成内容的人工审核/审核后台。
- 正式法务审定的隐私政策（当前 `PRIVACY.md` 与 App 内文本为上线前的功能草稿）。

## Android 结构

| 位置 | 内容 |
| --- | --- |
| `learning/model` | 字幕、词表、测验、SRS、课程、奖励、报告模型 |
| `learning/domain` | 字幕解析/分段/逐句时间轴（`LessonCueTimeline`）、分词、关键词/句型、测验生成、SRS、星规则、文件读取、本地与网盘视频元数据/字幕读取、网盘文件分类、同名字幕匹配（`CloudSubtitleMatcher`） |
| `learning/data` | 独立 `VideoLearningApp.db`（version 2）、DAO/Entity、`LessonRepositoryImpl`、`WordbookRepositoryImpl` |
| `learning/account` | 学习后端 API 客户端、家长账号仓库、云同步、AI 仓库、音频轨提取 |
| `learning/media` | 16 kHz 单声道 WAV 录音器、缩略图/词境帧与句音频切片（`LearningMediaCapture`） |
| `player/.../video` | `VideoLessonPlayer`，独立的 Media3 ExoPlayer 封装 |
| `presentation/learning` | 入口/库、导入、网盘视频/字幕选择、学习页、测验、生词本、复习、报告、家长账号、会员、奖励页与 ViewModel |
| 资源 | `activity_video_*`、`activity_word*`、`activity_account`、`activity_membership`、`activity_rewards`、`layout/activity_parent_report`、`bottom_sheet_word_detail`、`values/strings_learning.xml`、`values*` 中 `video_*` 颜色/尺寸 |

### 播放器说明

原有 `ExoPlayerManager` 与歌曲队列、前台服务和播放通知绑定；视频学习是整集连续播放、
前台页面、无队列/无后台播放的场景，因此新增了仅用于视频学习的 `VideoLessonPlayer`（仍使用
Media3 ExoPlayer），位于 `player` 模块，不在 Activity 中直接创建播放器。连续播放时播放器
范围设为整段视频，单句循环/听原音时才临时收窄到当前 cue；视频学习的音频不与现有音乐播放
队列混用。

### 存储与数据流

- 独立 Room 库 `VideoLearningApp.db`（version 2，exportSchema 开启，提供 1→2 迁移保留已有
  课程/生词/奖励），不会改变 `AppDatabase` 的版本或用户已有歌曲/歌单/统计。表前缀为
  `learning_`。
- 课程导入保存本机 `content://` URI（`takePersistableUriPermission`）或网盘引用信息
  （`sourceType=BAIDU`、`remoteFsId`、`remotePath`、`baidu://track/...`），不复制视频文件；
  缩略图缓存在 `files/learning_thumbs/`，生词画面/原句音频缓存在
  `files/learning_word_context/`（临时取帧在 `cacheDir/word_context_tmp/`），
  HLS 播放列表在 `cacheDir/learning_hls/`，边播边缓存位于 `cacheDir/learning_video_cache/`，
  AI 临时音频在 `cacheDir/ai_audio_*.m4a` 包内，使用后立即删除，启动时也会清理残留。
- 网盘视频播放：优先调用百度 `method=streaming` 获取 144P/480P/720P/1080P HLS
  （`M3U8_AUTO_*`）媒体播放列表；遇到 `errno=133` 按 `adToken`/等待时间重试，
  M3U8 改写为本地文件并把相对分片/密钥 URI 解析为绝对地址，未完成转码时短暂轮询，
  不可用则回退到原始 `baidu://track` dlink 渐进播放。
- 清晰度与自适应：播放页左上角可手动选择自动/144P/480P/720P/1080P；自动模式基于
  ExoPlayer 带宽估计与缓冲状态由 `AutoQualityController` 主动切换（百度 HLS 无原生
  ABR）：缓冲欠载立即降一档，带宽不足/充足分别降档/稳定升级，带冷却和缓冲门槛防抖。
- 边播边缓存：视频学习使用独立 `VideoPlaybackDataSourceFactory`，通过 Media3
  `CacheDataSource` + `SimpleCache`（LRU 上限 512 MB，位于 `cacheDir/learning_video_cache/`）
  缓存 HLS 分片与原始流；本地 `content://`/`file://` 不重复缓存。已完整播放过的 HLS
  播放列表按课程+清晰度复用 2 小时，避免重复等待转码。
- 缓冲提示：加载清晰度、切换清晰度和 ExoPlayer 缓冲时在画面中央显示进度与文案
  （“正在加载视频…/正在切换清晰度…/缓冲中…”）；恢复阈值 4 秒。
- `CloudPlaybackDataSourceFactory`（音乐与视频共用）按需把 `baidu://track` 解析为
  短期 dlink 并附加 UA，HTTP 401/403 时强制刷新 dlink 重试当前 Range；HLS 分片直接
  HTTPS 请求也附加 streaming UA。视频不经过学习后端。网盘字幕通过同一授权范围读取
  （≤2 MB、SRT/VTT），不经过学习后端，也不写入云同步快照。
- 生词表资产：`app/src/main/assets/lexicon/kid_lexicon.tsv`，来源 ECDICT（MIT，可商用，
  需保留 LICENSE 与署名），包含中文释义和英英释义；许可见同目录 `ECDICT_LICENSE.txt`；
  生成脚本在 `tools/build_lexicon.py`（第 8 列为 ECDICT `definition` 清洗后的英文释义）。
- 账号 token 通过现有 `SecureSecretStore`（Android Keystore AES-GCM）保存；账号资料和
  会员快照缓存于普通 SharedPreferences，仅用于离线展示和提前提示，AI/同步仍以服务端为准。
- 服务端契约和错误码见 [LEARNING_BACKEND_API.md](LEARNING_BACKEND_API.md)。

## 配置与部署

1. **后端**：按 `backend/README.md` 部署更新后的 Worker；执行 `0001` + `0002` 迁移，配置
   `ADMIN_API_KEY`、ASR/LLM/Azure 密钥及可选的游戏平台密钥。详细 API 见
   [LEARNING_BACKEND_API.md](LEARNING_BACKEND_API.md)。
2. **App 后端地址**：视频学习复用现有 Worker 地址：
   ```bash
   MEOW_BAIDU_API_BASE_URL="https://<你的 Worker 域名>" ./gradlew assembleDebug
   # 或
   ./gradlew -Pmeow.baiduApiBaseUrl="https://<你的 Worker 域名>" assembleDebug
   ```
   地址为空时，网盘和视频学习账号/AI/同步会显示「服务未配置」，本机学习闭环仍可使用。
   release 构建不接受明文地址。
3. **会员开通**：用管理员 key 调用 `/v1/learning/admin/codes` 生成兑换码，家长在
   「家长账号 → 会员与兑换」中兑换；或由支付回调服务调用 `/v1/learning/admin/grant`。
   不要将管理员 key、兑换码明文写入日志或客户端。
4. **AI Provider**：`/ai/transcribe` 使用 OpenAI 兼容的转写接口；`/ai/word` 使用聊天补全；
   `/ai/pronunciation` 使用 Azure Speech。所有 provider key 只保存在 Worker secret。

## 隐私与安全

- 不向第三方上传视频画面。本机 AI 字幕只提取音频轨（M4A），AI 发音评测只上传当次 WAV，
  AI 小老师只发送单词 + 例句文本。网盘视频在当前版本不参与 AI 字幕上传。
- 从百度网盘播放视频/读取字幕时，App 使用用户的百度授权直接向百度网盘请求 dlink 和
  文件内容；学习后端只提供百度 Token Broker，不接收视频/字幕文件。
- 密码只在传输中使用 HTTPS，后端仅保存 PBKDF2 哈希；客户端不保存密码。
- AI 功能需要家长同意（注册时记录同意版本，App 内可补签并查看说明）。最终上线前请由
  法务审核 [PRIVACY.md](PRIVACY.md)，补充发布者联系方式、AI 服务提供方清单与儿童数据
  处理条款，并在后端 AI 路由增加基于同意版本的强制校验（当前同意检查在客户端，会员和
  登录在服务端强制）。
- 同步快照包含生词与奖励，不含视频/字幕/录音。跟读录音保留在本机直到用户清除 App 数据。
- 视频学习数据库（`VideoLearningApp.db`）、录音、缩略图、生词词境画面/原句音频、账号/同步本地缓存已在
  `backup_rules.xml` / `data_extraction_rules.xml` 中排除，不参与 Android 自动备份或换机迁移；
  跨设备恢复依赖家长账号同步（仅生词与奖励）。
- 没有网络时，本地导入、学习、生词本、复习、报告仍可用；账号、同步和 AI 不可用。

## 验证状态

已完成：

- `:app:testDebugUnitTest`：原有测试 + 字幕解析、分段、关键词/句型、测验、SRS、词表、
  学习仓库（Robolectric）、学习后端客户端（MockWebServer）、网盘文件列表/字幕下载
  （MockWebServer）、网盘文件分类、导入页与网盘选择器 Robolectric 冒烟。
- `:app:assembleDebug`、`:app:assembleRelease` 成功；`backend`: `npm run typecheck`、
  `npm test`（175 个测试）通过。
- 线上学习后端已部署，并通过 `health`、无凭证 401、注册/同步/会员兑换/注销冒烟。

**真机已验证（Redmi 25060RK16C，Android 16）**：

- 新版 debug APK 覆盖安装并启动；视频学习库、导入页和新增来源按钮正常显示。
- 百度网盘全盘授权账号下，网盘选择器成功读取并展示真实目录；修复了初次进入时误判为
  未连接的问题并添加回归测试。
- 已走通从百度网盘选择视频（读到时长 4:04）→选择网盘字幕→进入学习页的导入流程。

**尚未验证（本轮体验改动）**：

- 本轮已通过 `:app:testDebugUnitTest`（新增同名字幕匹配、词表英英释义、生词上下文存储/同步
  排除本机路径、生词详情语境卡片冒烟等测试），但以下交互仍待真机确认：播放中隐藏播放/暂停
  按钮与轻点唤出、播放前缩略图/首帧封面、网盘选择视频自动匹配字幕、生词本播出原句音频与
  跳回动画时间点、本机/网盘视频音轨切片、深浅色与平板布局。
- 上一轮仍待真机确认：连续播放（不自动暂停）、上一句/下一句、单句循环、选做答题、旧课程
  归一化、网盘视频实际画面/声音/进度推进。
- 自动化已覆盖：整集/逐句时间轴单测、课程解锁归一化测试、字幕同名匹配、词表英英释义加载、
  学习页/生词详情 Robolectric 冒烟（逐句控件、句进度、初始时间渲染、语境卡片）。
- 自动化未覆盖真实 MediaExtractor/MediaCodec 音轨切片与 PixelCopy 取帧（依赖真机媒体栈）。
- SAF 本机导入、录音权限、Keystore、深色/浅色与平板布局的完整流程仍待验收。
- 真实 ASR/LLM/Azure 密钥的端到端 AI 调用（本机视频 AI 字幕、单词讲解、发音评测）；
  网盘视频的 AI 字幕尚未实现。
- 游戏平台真实 webhook 联调与签名校验。

上线前请按上述清单在至少一台手机和一台平板上走完整 P0→P1→P2 验收。

## 视频文件夹导入与自动匹配同名字幕（2026-12）

- 导入页面新增「选择视频文件夹（自动匹配同名字幕）」：
  - 电视端在外接存储/内部存储选择页进入某个文件夹后，右上角出现「导入当前文件夹」；按下后递归扫描该文件夹（最多 6 层）内的支持格式视频。
  - 手机/平板通过系统文件夹选择器（SAF tree URI）选择并持久化文件夹读取权限。
  - **百度网盘（2026-12 新增）**：导入页另有「从百度网盘选择文件夹」按钮，网盘选择页支持文件夹模式与「导入当前文件夹」；`CloudVideoFolderScanner` 递归扫描（最深 4 层、上限 200 个视频），同目录按同名字幕规则配对，字幕按需下载（≤2 MB），`folderKey = baidu:<路径>`，不下载视频、不读远程元数据。
  - 扫描时同一目录下按“同名字幕”规则自动匹配：
    - `episode.mp4` → `episode.srt` / `episode.vtt`
    - `episode.mp4` → `episode.en.srt` / `episode.zh.srt` / `episode.en.vtt` 等语言后缀
    - 忽略 `._*`、隐藏文件、`$RECYCLE.BIN` 等系统文件；避免把 `episode_extra.srt` 误配给 `episode.mp4`
    - 多个候选时优先精确同名、`.srt` 与英文语言后缀
  - 无字幕的视频仍会导入为「待添加字幕」，导入完成后提示视频数、自动匹配字幕数与跳过数。
- 视频库（动画管理）新增「动画文件夹」区域：
  - 导入文件夹会生成一张文件夹卡片，显示视频数、已看完数和有字幕数；同一文件夹再次导入不会重复创建视频，而是复用已有课程并补齐文件夹分组/字幕。
  - 点击文件夹进入文件夹内视频列表，按自然顺序（001、002…）展示，点击任意视频直接进入全屏学习页；文件夹导入的视频默认可看（不受同系列逐集锁定影响）。
  - 文件夹视图保留重命名、更换/添加字幕、删除视频等管理能力。
- 播放时自动找同名字幕：
  - 本地单个视频导入时，如果同目录已有同名 SRT/VTT，会直接自动匹配并完成导入；
  - 没有字幕的本地课程在播放页打开时，会再次尝试从视频所在目录查找同名 SRT/VTT 并自动挂载，然后进入正常学习界面（找不到时才显示“还没有字幕”）。
- 数据库 `VideoLearningApp.db` 升级到 version 3，迁移 `2→3` 仅新增 `folderKey` / `folderName` 可空列，保留已有课程、进度、生词和奖励。
