# Changelog

## [Unreleased] - 2026-12-24

### 文件夹化的动画导入与电视端熏听（真机反馈）

- 看动画统一为「只选文件夹」：网盘选择页新增文件夹模式与「导入当前文件夹」按钮，
  手机/电视都可直接选择百度网盘里的视频文件夹；导入时逐目录配对同名字幕（含子目录，
  最深 4 层、上限 200 个视频），无字幕视频照常导入为「待添加字幕」。
- 电视端看动画与动画管理合并：看动画分区不再平铺所有视频，改列「动画文件夹」卡片
  （无文件夹的单个视频归入「单个导入的动画」卡片），点卡片进入文件夹内视频列表，
  换字幕/重命名/删除等管理能力就在该页；原「管理动画」按钮改为「添加动画文件夹」
  直达来源选择，家长设置保留动画管理入口。
- 电视端「看动画 → 选择动画文件夹」与家长设置「添加动画文件夹」不再进入逐个视频的
  导入页，而是先选来源（本机/外接存储 · 百度网盘）再直达文件夹浏览器；导入页电视
  布局改为文件夹优先。
- 电视端熏听补齐文件夹选择：家长设置新增「音乐文件夹」入口，可从本机/外接存储
  （电视专属浏览器，支持选择整个文件夹并扫描入库）或百度网盘（新增音频文件夹模式，
  收藏后在电视熏听首页直接播放）添加；电视熏听首页文件夹卡片同时展示本机曲库文件夹
  与收藏的网盘文件夹，播放网盘文件夹时在线流式播放，不下载。
- 文件夹管理页（本机+网盘收藏）在电视上适配遥控器焦点；网盘收藏文件夹可取消收藏。
- 构建：新增可选 `-Pmeow.applicationId=...` 包名覆盖（用于电视上同名覆盖安装保留
  网盘授权与学习数据）。

## [Unreleased] - 2026-12-23

### 使用时间限制（家长设置）

- 设置页新增「支持视频播放」家长开关：关闭后隐藏/拦截首页视频入口、视频库、TV 看动画入口和视频学习页。
- 新增「使用时间限制」页：可分别设置熏听、视频的每日总时长、单次最长时长与单次后休息时长（均可选不限制）。
- 新增中英文熏听轮换：分别设置每轮英文/中文分钟数，按文件夹标记的中英文分类到点切换阶段并提示；未标记分类的文件夹不拦截。
- 熏听在 `SongPlayerService` 进度回调中按真实播放时长计量并在达到限制时暂停；视频学习页按播放中每秒计量；每日额度本地 0 点重置，单次休息状态持久化在 SharedPreferences，不修改 Room 表结构。
- 使用时间限制页与设置页继续受家长锁保护，支持清除今日使用记录；新增纯 JVM 策略与 Robolectric 设置/拦截测试。

## [Unreleased] - 2026-12-21

### 看动画学英语（视频学习 P0 / P1 / P2）

- 新增百度网盘视频学习：在导入页/学习页从已授权的网盘目录选择视频与 SRT/VTT 字幕；
  视频不下载到本机，复用网盘授权、dlink 解析与 `CloudPlaybackDataSourceFactory` 刷新，
  支持通过网盘引用直接在线播放。网盘视频暂不支持 AI 生成字幕，使用本机或网盘 SRT/VTT。
- 真机测试修复：百度网盘全盘授权账号首次进入视频/字幕选择器时误显示「先连接百度网盘」；
  全盘授权现在直接打开根目录，并补充 Robolectric 回归测试。

- 体验修正（真机反馈）：视频改为整集连续播放，不再按学习分组或句子边界自动暂停，也不再
  在段尾强制弹出答题框；新增「上一句」「下一句」按 SRT/VTT cue 起点跳转，进度条与时间
  改为整集/逐句；「单句循环」「再听一遍」作用于当前句；「答题闯关（选做）」不再打断播放，
  已解锁课程的所有学习单元可直接作答，旧课程的解锁计数在读取时自动归一化。
- 视频播放升级：百度网盘视频优先使用 `method=streaming` HLS（144P/480P/720P/1080P），
  处理 errno=133 的 adToken 等待重试并回退原始 dlink；新增左上角清晰度选择（自动/四档）
  与基于带宽/缓冲的应用层自动切换、边播边缓存（512 MB LRU，缓存 HLS 分片与原始流、
  复用完整播放列表）、缓冲/加载/切换清晰度提示，恢复阈值改为 4 秒。
- 本轮体验改动：播放中自动隐藏画面中央的播放/暂停按钮（轻点画面临时唤出，暂停时显示）；
  播放前显示课程缩略图/自动截帧封面替代黑屏，旧课程自动补缩略图；字幕叠层移除「第 xx 句」
  标签（保留在句子面板）；网盘选择视频时自动搜索并选择同名字幕文件；离线词表补充英文释义；
  收藏生词时保存当时的视频画面、对应句子音频、来源动画与时间点，生词详情可播放原句音频并
  跳回动画时间点（词库 v1→v2 迁移，画面/音频仅存本机、不参与云同步）。
- 新增首页「看动画学英语」入口与「看动画」库；保留原底部 5 个 Tab 不变。
- P0：本地导入视频（SAF，不复制文件）与 SRT/VTT 双语解析；整集连续播放器、字幕叠层、
  上一句/下一句、点词卡片、重点词/短语、例句和中文翻译开关；生词本与 SRS 复习；选做
  片段答题与整集挑战解锁下一集；独立 Room 数据库 `VideoLearningApp.db` 和 6,150 词
  ECDICT 精编词表（MIT 许可）。
- 跟读练习：16 kHz 单声道 WAV 录音、本机保存与回放，申请麦克风权限，不评分。
- P1：App 自己的家长邮箱账号（注册/登录/退出/刷新/注销）；Keystore 保存会话 token；
  家长同意与隐私说明；会员状态与兑换码；生词本/奖励 revision 云同步与 409 合并重试；
  AI 字幕（仅音频轨 M4A 上传）、AI 单词讲解。AI 功能要求有效会员，服务端再次强制校验。
- P2：AI 发音评测（Azure，本机 WAV 当次上传）、星星/徽章页、家长学习报告；游戏平台
  一次性绑定码、绑定状态查询与奖励事件 HMAC webhook 联动。
- 新增 `backend` 学习接口与 0002 迁移、175 个 Vitest 测试；更新后端配置文档、README、
  架构文档、隐私说明草稿与视频学习文档。
- 新增 App 单元测试（字幕/分段/关键词/测验/SRS/词表/仓库/学习后端客户端/MockWebServer）
  与页面 Robolectric 冒烟测试；`:app:testDebugUnitTest` 与 `:app:assembleDebug` 通过。

> 未完成/发布前必须处理：真机/模拟器端到端验证（导入、连续播放与逐句切换、录音权限、深色/浅色、平板）；
> 真实 Worker + ASR/LLM/Azure 密钥联调；游戏平台 webhook 联调；应用商店支付/IAP；正式
> 法务审定的隐私政策与发布者联系方式；后端 AI 路由的同意版本强制校验；网盘视频的 AI
> 字幕生成（在线音频轨提取）。

## [1.2] - 2026-12-16

### 百度网盘与离线下载

- 新增底部「网盘」Tab，每人连接自己的百度网盘账号；采用自建 Cloudflare Workers + D1
  Token Broker，App 不保存 AppKey/SecretKey/refresh_token。
- 百度官方目录授权（指定目录或全盘）；App 对每次列表与直链解析校验授权范围，拒绝越权路径。
- 目录浏览：返回上一级、面包屑、自然排序、分页加载、空态/错误/重试；在线播放支持常见音频格式。
- 离线下载：单曲/当前文件夹入队、暂停/继续、Range 续传、失败重试、仅 Wi-Fi、前台进度通知
  （含暂停动作）、Android 15 dataSync 超时暂停并转为后台限制失败、退出登录前自动暂停。
- 离线页：下载任务与已下载分段、全部暂停/开始、单任务重试/取消、离线播放全部、删除，
  并展示存储占用与仅 Wi-Fi 开关。
- 下载文件保存在 App 专属外部目录，不写入系统媒体库；离线歌曲不进入本地歌曲表。
- 新增 Room `cloud_downloads` 表与 7→8 迁移，保留旧版本曲库、歌单、统计与文件夹数据。
- App 接入 `PlaybackEnvironment` DataSource：支持云盘 URI 解析、已下载 cloud 歌曲直接走本地文件；
  新增 401/403 强制刷新 dlink 重试与友好播放错误提示。
- 云盘队列改用进程内 `PlaybackQueueStore` 交接，修复大队列 Intent 风险和小播放器展开时被
  本地曲库重建队列的问题。
- 云盘歌曲隐藏本地收藏，不写入听歌统计；本地曲库与云盘队列互不污染。
- 修复播放通知大/小布局引用不存在 View ID 的问题（`UnknownId` lint）。

### 配置、安全与文档

- 新构建项 `meow.baiduApiBaseUrl` / `MEOW_BAIDU_API_BASE_URL`；地址为空时网盘页显示
  「服务未配置」。release 强制 HTTPS。
- 百度 token 在服务端 AES-256-GCM 加密；刷新在 D1 锁内单次轮换；App 登录数据用 Android
  Keystore 加密，退出登录删除服务端会话；会话数据与离线媒体文件不参与自动备份。
- 新增 `backend/`（Cloudflare Worker + D1 + TypeScript）与 71 个 Vitest 测试。
- 新增 App 单元测试与 Robolectric 启动测试；新增百度网盘接入/部署文档、架构/维护/测试文档更新。
- 版本升级到 1.2（versionCode 12）。

> 发布前必须完成：百度开放平台实名认证、公网 HTTPS 回调地址配置、上线审核、
> 真实 AppKey/SecretKey 与 Worker 部署，以及真机端到端验收。当前仓库未进行真实百度账号
> 与真机的端到端验证。

## Basic music player 2025-11-11
Support tab browser style music management
minSdkVersion from `16` to `23` because of room use `2.8.0`

## [1.1] - May 19, 2020
- remove some redundant codes
- start service when a song is played
- avoid to close the notification when a song is ended (it can be optional)
- update exoplayer from `2.9.2` to '2.11.4'
- update buildToolsVersion from `29.0.1` to `29.0.3`
- update kotlin version from `1.3.61` to `1.3.71`
- modify play function in ExoPlayerManager
- android:requestLegacyExternalStorage="true" in AndroidManifest.xml due to external storage access limitation in android 10
- solve issues relating MediaNotificationManager


## [1.0] - March 30, 2020
- solved some issues related to:
   - close the notification when a song is ended
   - removed calling updateNotification() when not needed
   - handled skip to next operation when list ended
   - added clear queue function
   - handled add parent stack in MediaNotificationManager
   
