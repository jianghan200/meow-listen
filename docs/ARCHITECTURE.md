## 项目架构总览

- 模块
  - app: 应用层 UI、DI、领域用例与数据仓库、Room 存储、扫描与加载器
  - player: 播放内核封装（AndroidX Media3 ExoPlayer）、前台服务、通知栏、播放 ViewModel 与工具
- 关键依赖
  - UI: AppCompat, Material, RecyclerView, ViewPager2, ViewBinding/DataBinding
  - 架构: Lifecycle(ViewModel/Runtime KTX), Coroutines, Koin(依赖注入)
  - 数据: Room(Runtime/KTX/Compiler)
  - 播放: AndroidX Media3 ExoPlayer (common/exoplayer/dash/ui)
  - 其他: Gson, Coil, LeakCanary(debug)

## 分层设计

- 表现层(presentation): Activity/Fragment/Adapter 与 ViewModel；处理交互、展示与导航
- 领域层(domain): UseCase 与 Repository 接口，表达业务意图
- 数据层(data): Repository 实现、Room DAO/Entity、本地扫描器等数据来源
- 播放内核(player 模块): ExoPlayerManager、前台 Service、通知、回调接口
- 依赖注入(di): Koin Module 提供 ViewModel、Repository、数据库等实例

模块依赖关系：
- app -> player
- app -> Room/Koin/Lifecycle/Coroutines/Coil 等
- player -> AndroidX Media3 ExoPlayer

## 模块与包结构

### app 模块

- com.android.musicplayer
  - MainApplication: 应用入口，初始化 Koin/主题等
  - utils
    - ThemeManager: 深浅色/主题管理
    - MusicScanner: 扫描本地音频、生成元数据
    - AlbumArtLoader: 专辑图加载（结合 Coil/缓存）
  - di.module
    - AppModule: 提供通用依赖（ViewModel、UseCase、Repos、扫描器等）
    - DatabaseModule: 提供 Room(AppDatabase/DAO)
  - data
    - model: Album/Artist/Genre/Playlist/PlaylistSong/MusicFolder/Song 等实体
    - repository
      - FolderRepositoryImp: 文件夹与本地扫描数据源实现
      - PlaylistRepositoryImp: 播放列表数据源实现（Room）
    - source.local
      - AppDatabase: Room 数据库定义
      - dao
        - MusicFolderDao/SongDao/PlaylistDao: 访问本地表
  - domain
    - repository
      - FolderRepository/PlaylistRepository: 仓库接口
    - usecase
      - GetSongsUseCase/SaveSongDataUseCase/DeleteSongUseCase: 以业务意图组织的调用
  - presentation
    - main
      - MainActivity: 主界面与底部/Tab 导航
      - MainPagerAdapter: ViewPager2 适配
      - MainViewModel: 主页状态与交互
      - BaseTabFragment: Tab 基类
      - SongsFragment/AlbumsFragment/ArtistsFragment/GenresFragment/FoldersFragment/PlaylistsFragment: 各分类列表页
    - playlist
      - PlaylistActivity/PlaylistDetailActivity: 播放列表页与详情
      - PlaylistAdapter/OnPlaylistAdapterListener: 列表适配/交互
      - PlaylistViewModel: 列表状态
    - album/artist/genre/folder
      - AlbumActivity/ArtistActivity/GenreActivity/FolderActivity: 各分类的入口页
      - AlbumViewModel/ArtistViewModel/GenreViewModel: 对应状态
    - settings
      - SettingsActivity: 设置页
    - songplayer
      - SongPlayerActivity: 播放器 UI（与 player 模块交互）

### player 模块

- com.android.player
  - BaseSongPlayerActivity: 播放器 UI 基类（提供常用控制/绑定）
  - SongPlayerViewModel: 播放状态与命令（面向 UI）
  - exo
    - ExoPlayerManager: 对 ExoPlayer 的封装（播放/暂停/队列/监听）
    - OnExoPlayerManagerCallback: 向外发布播放回调
  - service
    - SongPlayerService: 前台播放服务、音频焦点、媒体会话
    - OnPlayerServiceCallback: Service 与 UI 的通信接口
  - notification
    - PlayerNotificationManager: 播放通知栏（控制按钮/封面/进度）
  - util
    - OnSwipeTouchListener/Utils/Extensions: 手势、扩展与工具

## 运行时数据/控制流

1) 启动与注入
- `MainApplication` 初始化 Koin -> 加载 `AppModule`/`DatabaseModule`
- `MainActivity` 创建 -> `MainViewModel` 注入依赖，初始化各 Tab

2) 数据获取
- 列表 Fragment -> 触发 `UseCase`（如 `GetSongsUseCase`）
- `UseCase` 调用 `Repository`（`FolderRepositoryImp` 或 `PlaylistRepositoryImp`）
- Repository -> 本地数据源（Room DAO）或 `MusicScanner`
- 数据通过 `LiveData/StateFlow` 返回 UI

3) 播放控制
- `SongPlayerActivity` 或 `BaseSongPlayerActivity` 与 `SongPlayerViewModel` 交互
- `SongPlayerViewModel` -> 与 `SongPlayerService`/`ExoPlayerManager` 交互
- `ExoPlayerManager` 控制播放/队列，回调 `OnExoPlayerManagerCallback`
- `PlayerNotificationManager` 更新系统通知与媒体控制

4) 持久化
- 歌曲/播放列表等通过 Room 持久化：`AppDatabase` + 各 `Dao`

## 依赖关系图（文字版）

- UI(Activity/Fragment/Adapter)
  -> ViewModel
  -> UseCase
  -> Repository(接口)
  -> Repository(实现)
  -> DAO/Scanner

- SongPlayerActivity/BaseSongPlayerActivity
  -> SongPlayerViewModel
  -> SongPlayerService
  -> ExoPlayerManager
  -> PlayerNotificationManager

## 文件树与核心职责（简版）

app/src/main/java/com/android/musicplayer
- MainApplication: 应用与 DI 初始化
- utils/
  - ThemeManager: 应用主题/暗色模式切换
  - MusicScanner: MediaStore 扫描本地音频
  - AlbumArtLoader: 加载/缓存专辑封面
- di/module/
  - AppModule: Koin 提供 ViewModel/UseCase/Repo/工具
  - DatabaseModule: Koin 提供 Room 与 DAO
- data/model/: 各业务实体
- data/source/local/AppDatabase: Room DB
- data/source/local/dao/: 访问表
- domain/repository/: 仓库接口
- domain/usecase/: 以业务意图组合仓库调用
- presentation/main/: 主界面与各 Tab
- presentation/playlist/: 播放列表 UI/VM/Adapter
- presentation/{album,artist,genre,folder}/: 各分类页面与 VM
- presentation/songplayer/SongPlayerActivity: 播放器页
- presentation/settings/SettingsActivity: 设置

player/src/main/java/com/android/player
- BaseSongPlayerActivity: 播放器交互基类
- SongPlayerViewModel: 播放状态/命令
- exo/ExoPlayerManager: 播放控制封装
- exo/OnExoPlayerManagerCallback: 播放回调
- service/SongPlayerService: 前台服务
- service/OnPlayerServiceCallback: UI-Service 通信
- notification/PlayerNotificationManager: 通知栏
- util/{OnSwipeTouchListener,Utils,Extensions}: 工具/扩展

## 关键设计决策

- 使用 Koin 进行 DI，降低模块耦合、便于测试替换
- 通过 UseCase 表达业务意图，提高可读性与复用性
- Room 统一数据落地，DAO 清晰分责
- Player 独立模块，UI 与播放内核解耦；Service 前台提升存活与系统集成
- 资源/权限适配：`READ_MEDIA_AUDIO`(Android 13+)、`READ_EXTERNAL_STORAGE`(maxSdkVersion 32)

## 性能与可维护性要点

- 列表加载使用协程与分页策略（如需要）
- 专辑图加载与缓存（Coil）
- 观察者基于 `LiveData/StateFlow`，生命周期安全
- 分层清晰，UI/领域/数据/播放器各司其职

## 风险与改进建议

- 权限分支复杂度：对 33+ 与 32- 的权限分流需覆盖测试
- 媒体库变化监听：可增加媒体库变更监听自动刷新
- 播放列表与队列一致性：引入单一播放队列源与持久化
- 通知栏与媒体会话：统一由 Service 管理，避免 Activity 泄漏

## 按文件树的详细说明（核心功能）

app/src/main/java/com/android/musicplayer
- MainApplication.kt: 应用入口，初始化 Koin/主题
- utils/
  - ThemeManager.kt: 管理深浅色/主题切换
  - MusicScanner.kt: 读取 MediaStore 扫描音频、提取元数据
  - AlbumArtLoader.kt: 加载/缓存专辑图（结合 Coil）
- di/module/
  - AppModule.kt: 注册 ViewModel/UseCase/Repository/工具
  - DatabaseModule.kt: 提供 Room 数据库与 DAO Bean
- data/model/
  - Album.kt/Artist.kt/Genre.kt/Song.kt/MusicFolder.kt: 音乐元数据实体
  - Playlist.kt/PlaylistSong.kt: 播放列表与多对多关系实体
- data/source/local/
  - AppDatabase.kt: Room 数据库配置（实体/版本/迁移）
  - dao/
    - SongDao.kt: 歌曲表 CRUD/查询
    - MusicFolderDao.kt: 文件夹数据 CRUD/查询
    - PlaylistDao.kt: 播放列表/关联查询
- domain/repository/
  - FolderRepository.kt: 抽象文件夹/本地源访问
  - PlaylistRepository.kt: 抽象播放列表访问
- domain/usecase/
  - GetSongsUseCase.kt: 获取歌曲集合（可带筛选/排序）
  - SaveSongDataUseCase.kt: 保存/更新歌曲数据
  - DeleteSongUseCase.kt: 删除歌曲或其关联
- data/repository/
  - FolderRepositoryImp.kt: 基于 Scanner/DAO 的实现
  - PlaylistRepositoryImp.kt: 基于 Room 的播放列表实现
- presentation/main/
  - MainActivity.kt: 主页容器，底部或 Tab 导航
  - MainPagerAdapter.kt: ViewPager2 适配多个 Fragment
  - MainViewModel.kt: 主页状态（当前 Tab/筛选等）
  - BaseTabFragment.kt: 列表页公共逻辑（加载/刷新/空态）
  - SongsFragment.kt: 全部歌曲列表
  - AlbumsFragment.kt: 专辑列表
  - ArtistsFragment.kt: 艺术家列表
  - GenresFragment.kt: 流派列表
  - FoldersFragment.kt: 文件夹视图
  - PlaylistsFragment.kt: 播放列表入口
- presentation/playlist/
  - PlaylistActivity.kt: 播放列表页
  - PlaylistDetailActivity.kt: 某一播放列表详情
  - PlaylistAdapter.kt: RecyclerView 适配器
  - OnPlaylistAdapterListener.kt: 列表项交互回调
  - PlaylistViewModel.kt: 列表状态与增删改
- presentation/album/
  - AlbumActivity.kt: 专辑详情或专辑入口页
  - AlbumViewModel.kt: 专辑数据与筛选
- presentation/artist/
  - ArtistActivity.kt: 艺术家入口页
  - ArtistViewModel.kt: 艺术家数据
- presentation/genre/
  - GenreActivity.kt: 流派入口页
  - GenreViewModel.kt: 流派数据
- presentation/folder/
  - FolderActivity.kt: 文件夹入口/浏览
- presentation/settings/
  - SettingsActivity.kt: 设置
- presentation/songplayer/
  - SongPlayerActivity.kt: 播放器 UI，与 player 模块交互

player/src/main/java/com/android/player
- BaseSongPlayerActivity.kt: 播放器交互基类（绑定 Service/处理按钮/进度）
- SongPlayerViewModel.kt: 暴露播放状态(State)与控制命令
- exo/
  - ExoPlayerManager.kt: 封装 ExoPlayer 初始化/播放控制/监听回调
  - OnExoPlayerManagerCallback.kt: 向 UI/Service 提供播放状态回调接口
- service/
  - SongPlayerService.kt: 前台服务，媒体会话、音频焦点、生命周期管理
  - OnPlayerServiceCallback.kt: Service 与界面通信接口
- notification/
  - PlayerNotificationManager.kt: 媒体通知控制（播放/暂停/上一首/下一首/封面）
- util/
  - OnSwipeTouchListener.kt: 播放界面手势
  - Utils.kt/Extensions.kt: 通用工具与 Kotlin 扩展


---

## 百度网盘与离线下载（Token Broker 方案）

### 模块边界

```
app/presentation/cloud       CloudFragment / CloudViewModel / Adapters
        │
        ▼
app/domain/repository         CloudMusicRepository（只读在线能力）
        │
        ▼
app/data/repository           CloudMusicRepositoryImpl（授权边界、dlink 缓存、401/403 重试）
        │
        ├── BaiduCloudApiClient ──▶ 百度 list / filemetas（Bearer access_token）
        └── BaiduAccountManager ──▶ BaiduBackendClient ──▶ Cloudflare Worker（Token Broker）
                                                │
                                                ▼
                                         百度 OAuth + D1（AES-GCM 密文）

app/download                   CloudDownloadManager / CloudDownloadStorage / CloudDownloadService
        │                         （Room 队列、Range 续传、前台通知、Wi-Fi 约束）
        ▼
Room cloud_downloads（AppDatabase v8，MIGRATION_7_8）

player/DataSource 适配        CloudPlaybackDataSourceFactory → PlaybackEnvironment
```

### 关键组件

- `app/src/main/java/com/android/musicplayer/data/source/remote/baidu/`
  - `BaiduBackendClient`：匿名会话创建、token 获取、refresh、删除；`X-Meow-Session-Secret`
    鉴权；release 强制 HTTPS。请求/响应 DTO 与错误码只在此层解析。
  - `BaiduAccountManager`：Pending/Connected 状态机；256-bit 会话密钥只在 Keystore 密文
    中；提前 10 分钟刷新、单飞 Mutex、服务端 429 重试、使用仍有效旧 token 兜底；不保存
    refresh_token；`onOAuthResult`/`reconcilePending`/`cancelAuthorization`。
  - `BaiduCloudApiClient`：百度 xpan `list` 与 `multimedia?method=filemetas&dlink=1`；
    固定 `User-Agent: pan.baidu.com`；errno/HTTP 错误映射为 `CloudFailureReason`。
  - `CloudPathPolicy`：授权路径规范化，拒绝 `.`/`..`，`isWithin` 检查目录边界。
  - `SecureStore`：Android Keystore AES-256-GCM；Keystore 不可用时降级为未登录而不是崩溃。
- `app/data/repository/CloudMusicRepositoryImpl`：每次列表和直链解析前重新校验授权边界；
  dlink 按 sessionId 隔离缓存 6 小时；401/403/授权错误时强制刷新 token 与 dlink 重试一次。
- `app/domain/repository/CloudMusicRepository`：只读能力（list / listAllTracksInFolder /
  resolveStreamUrl），不暴露 token/dlink 给 UI。
- `app/presentation/cloud/`：`CloudViewModel` 是账号、目录、离线任务和播放队列的唯一状态
  拥有者；`CloudFragment` 只渲染状态与转发事件。
- `app/download/`：
  - `CloudDownloadStorage`：App 专属外部文件目录、`.part` 临时文件、文件名、容量预检。
  - `CloudDownloadManager`：Room 为唯一持久化来源；单 Worker 串行队列；网络/Wi-Fi 判定、
    dlink 刷新、Range 续传、失败分类、批量授权失败、队列状态机；不依赖 Android Context，
    便于 JVM 测试。
  - `CloudDownloadEnvironment`：把 ConnectivityManager、仅 Wi-Fi 偏好、前台服务启动封装为
    可注入的 `DownloadNetworkGate` / `DownloadServiceLauncher`。
  - `CloudDownloadService`：`dataSync` 前台服务、通知渠道、通知栏暂停、Android 15
    `onTimeout` 主动暂停；服务只展示 manager 状态。
- `player/`：
  - `PlaybackEnvironment` 允许 app 注入 `PlaybackDataSourceProvider`。
  - `ExoPlayerManager` 通过 `DefaultMediaSourceFactory.setDataSourceFactory` 使用 app 的
    DataSource；播放异常向回调/Service/Activity 传递用户文案。
  - `CloudPlaybackDataSourceFactory` 解析 `baidu://track/...` URI，交给
    `CloudMusicRepository` 获取短期 URL；首次 HTTP 401/403 强制刷新 dlink 重试一次。
- `presentation/songplayer/PlaybackQueueStore`：进程内队列快照，替代用大 ArrayList 塞进
  Intent 的旧方式；小播放器展开、队列排序与切歌都读取同一份队列。进程被杀后播放服务
  同样结束，因此不持久化。

### 运行时数据/控制流

1. **登录**：`CloudViewModel.startLogin` → `BaiduAccountManager.beginLogin`（生成 secret、
   调 Broker、保存 pending）→ 深链/Custom Tab；`BaiduOAuthCallbackActivity` 只把
   `status/reason` 转给 `MainActivity`，`MainActivity` 调用 `onOAuthResult`；成功时向
   Broker 取短期 token，失败/取消清理本地与远端会话。
2. **浏览**：`CloudViewModel` 仅在账号状态 Connected 且 session 变化时初始化浏览器；
   `CloudMusicRepositoryImpl` 校验路径与回包条目，过滤非音频和越权路径，自然排序并返回
   自有分页游标。
3. **播放**：`CloudUiEvent.PlayQueue` → `SongPlayerActivity.start` 写入
   `PlaybackQueueStore` 并启动队列；云 Song 以 `@Ignore` 字段携带 fsId/remotePath/mime。
   播放时 `baidu://` URI 由 `CloudPlaybackDataSourceFactory` 解析；已下载歌曲直接使用
   本地 file URI。云盘歌曲不写 Song 表、不显示收藏、不计入听歌统计。
4. **下载**：下载按钮 → `CloudDownloadManager.enqueue`（Room 去重/重排）→ 启动
   `CloudDownloadService` 前台服务 → `onServiceStarted` 拉起 Worker → Range 下载 →
   流式写 `.part`，节流更新进度 → 完成后重命名并写 COMPLETED；暂停取消连接并保留
   `.part`，恢复重新排队。授权失败的剩余队列批量置 FAILED，重新连接时自动重新排队。
5. **离线播放**：`CloudViewModel.playOffline` 只从 COMPLETED 且文件真实存在的记录构造
   queue；文件丢失时给出错误提示，不自动回退到在线（在线需另行播放并验证登录）。

### 数据库

- `AppDatabase` 版本 8；`MIGRATION_7_8` 新建 `cloud_downloads` 表与 state/fsId 索引。
- 云下载记录字段：songId（PK，`baidu:{fsId}`）、fsId、remotePath、title、mimeType、
  sizeBytes、fileName、state、errorReason、downloadedBytes、时间戳与 completedAt。
- 云盘音频不进入 `Song` 表；离线下载与本地曲库互不污染。
- 旧版本数据保留：迁移只增表，不删除已有歌曲、歌单与统计。

### 关键设计决策

- 采用 Token Broker 而不是把 AppKey/SecretKey/refresh_token 内置到 APK；
- 授权范围在每个 API 调用前都检查，不依赖服务端单方面保证；
- 直链只做内存缓存，账号切换/会话变化使缓存失效；
- 下载与播放共用 OkHttp/Media3 基础能力，但队列交接不把大列表放入 Intent；
- 不把云歌伪装成本地 Song，避免破坏收藏、歌单、统计与数据库迁移语义；
- 后台下载必须有可见的前台通知，系统拒绝前台服务时任务转为明确可重试失败；
- 纯 JVM 测试覆盖可脱离 Android 的账号、仓库、下载与网络逻辑；Robolectric 覆盖
  Koin 启动、主界面与前端跳转。


## 视频学习（看动画学英语）

- 代码边界：`learning.model/domain/data/account/media` 与 `presentation.learning`，播放器
  新增 `player` 模块的 `VideoLessonPlayer`（Media3 ExoPlayer，独立于歌曲队列与前台服务）。
- 用户数据：独立 Room 库 `VideoLearningApp.db`（version 2，含 1→2 迁移），表前缀
  `learning_`，与 `AppDatabase` 的歌曲/歌单/统计/文件夹完全隔离；升级视频学习表结构时需单独迁移。
- 资产：`assets/lexicon/kid_lexicon.tsv` 由 `tools/build_lexicon.py` 从 ECDICT 生成，
  许可见 `assets/lexicon/ECDICT_LICENSE.txt`。
- 账号与后端：`learning.account.LearningApiClient` 调用现有 Worker 的
  `/v1/learning/*`；`LearningAccountRepository` 用现有 `SecureSecretStore` 保存会话 token；
  `LearningSyncManager` 负责生词/奖励快照同步与奖励事件派发；`LearningAiRepository` 统一
  做会员/同意前置检查和音频轨提取，服务端仍强制会员校验。
- 存储位置：缩略图 `files/learning_thumbs/`，生词画面/原句音频 `files/learning_word_context/`，
  跟读录音 `files/recordings/`，AI 临时音频 `cacheDir/ai_audio_*.m4a`（用完即删并在启动时清理）。
- 导航：首页卡片 → `VideoLibraryActivity`；导入 → `VideoImportActivity`（可跳转
  `CloudVideoPickerActivity` 选择网盘视频/字幕）；学习页 `VideoLessonActivity` →
  `VideoQuizActivity`；UI 与状态由 `presentation.learning` 下的 ViewModel 持有，配置变更
  后保留。
- 百度网盘视频：`CloudMusicRepositoryImpl.listFiles/readFileBytes` 复用网盘授权范围和
  token 刷新；课程保存 `sourceType=BAIDU`、`remoteFsId`、`remotePath` 与
  `baidu://track/<fsId>?path=...`，播放复用 `CloudPlaybackDataSourceFactory`（`VideoLessonPlayer`
  已通过 `PlaybackEnvironment` 使用同一 DataSource），字幕通过同一授权范围读取（≤2MB）。
  视频文件不复制，也不上传学习后端；网盘视频 AI 字幕尚未支持。
- 后端契约：[`LEARNING_BACKEND_API.md`](LEARNING_BACKEND_API.md)；实现与验证状态：
  [`VIDEO_LEARNING.md`](VIDEO_LEARNING.md)。

## 使用时间限制

- 策略与状态：`usage/UsageLimit.kt`（纯 Kotlin `UsageLimitEngine`，可注入时钟、日期和状态存储），
  `usage/UsageLimitController.kt` 连接 `AppPreferences`、文件夹中英文分类与播放/视频页面；
  `AppPreferences` 保存设置、当日累计、单次计时、休息截止与轮换阶段，不修改 Room 表结构。
- 熏听：`PlaybackEnvironment.usageGate` 由 `MainApplication` 注入，`SongPlayerService` 在开始/恢复播放和
  进度回调中检查限额与中英文阶段；超限暂停并通过 `OnPlayerServiceCallback.onUsageLimitReached` 提示。
- 视频：`VideoLessonActivity` 播放中按秒累计，进入页和播放前检查「支持视频播放」开关与时长限制；
  `VideoLibraryActivity`、首页视频卡片与 TV 看动画入口在关闭时拦截/隐藏。
- 设置：`SettingsActivity` 的「家长守护」区域提供视频播放开关与「使用时间限制」入口，
  `UsageLimitActivity` 配置熏听/视频每日时长、单次时长、休息时长与中英文轮换，受家长锁保护。
