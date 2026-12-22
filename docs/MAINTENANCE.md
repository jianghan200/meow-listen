## 维护指南

### 开发环境
- Android Studio Ladybug+，Gradle 8.13+，AGP 8.13.0，JDK 17
- Kotlin 2.2.0，compileSdk 36，minSdk 23，targetSdk 35
- 运行前检查 `local.properties` 的 SDK 路径是否正确

### 模块说明
- app: UI、领域、数据、DI 和资源
- player: 播放内核（AndroidX Media3 ExoPlayer）、前台 Service、通知与工具

### 依赖与版本
- 根 `build.gradle` 中集中声明版本（kotlin_version、room_version、media3_version 等）
- 更新库前先阅读变更日志，特别是 Room/AndroidX Media3/AGP 的破坏性变更

### 依赖注入(Koin)
- 在 `di/module/AppModule.kt` 与 `DatabaseModule.kt` 添加/修改绑定
- 新增 ViewModel/UseCase/Repository 时，应提供 Koin 定义并在 `MainApplication` 中加载

### 数据库维护(Room)
- 修改实体或 DAO 时：
  1. 增加数据库版本
  2. 提供迁移策略（如需要）
  3. 回归测试涉及的查询/事务
- 大表查询建议分页与必要索引

### 播放内核(player)
- `ExoPlayerManager` 负责播放器构建与复用，尽量避免在 Activity 直接创建播放器
- 前台 `SongPlayerService` 统一管理媒体会话、音频焦点与通知
- 变更通知样式或媒体动作时在 `PlayerNotificationManager` 统一调整

### 权限与兼容
- Android 13+ 使用 `READ_MEDIA_AUDIO`
- Android 12 及以下使用 `READ_EXTERNAL_STORAGE`（`maxSdkVersion=32`）
- 动态权限在进入列表或扫描前请求；注意分支逻辑与空数据态

### 资源与主题
- 主题切换由 `ThemeManager` 统一控制
- 图片加载使用 Coil，注意占位符与缓存策略

### 日志与诊断
- Debug 构建集成 LeakCanary
- 对播放、数据库与权限关键路径添加适度日志（避免敏感信息）

### 代码风格
- Kotlin 官方建议 + 本仓库已有风格
- ViewModel 暴露 `StateFlow`/`LiveData`，UI 只观察状态与分发事件
- UseCase 一事一议，避免“上帝 UseCase”
- Repository 隔离数据源细节

### 提交流程
- 新功能：补充/更新文档、必要的单元/仪表化测试
- 提交信息：简洁说明目的、影响范围、风险与回滚
- 避免将生成文件与本地配置提交到版本库

### 常见维护操作
- 新增列表页：
  1. 定义实体/DAO（如需要）
  2. 定义 Repository 接口与实现
  3. 定义 UseCase
  4. 实现 Fragment/Adapter 与 ViewModel
  5. 在 `AppModule` 注入依赖并在导航/适配器中挂接
- 新增播放能力（如倍速/循环）：
  1. 在 `ExoPlayerManager` 增加 API
  2. 在 `SongPlayerViewModel` 暴露命令与状态
  3. 在 `SongPlayerActivity`/`BaseSongPlayerActivity` 添加 UI 操作
  4. 在 `PlayerNotificationManager` 同步能力（如需要）

### 故障排查清单
- 播放无声：检查 `AudioFocus`、音量、音轨/解码、资源 URI 与权限
- 通知不更新：检查通知渠道、前台服务是否存活、媒体会话回调
- 列表为空：检查权限是否授予、`MusicScanner` 是否执行、DAO 查询是否正确
- 崩溃：查看崩溃堆栈，优先定位到 player 服务/Exo 回调/Room 迁移


---

## 百度网盘 / 离线下载维护

### 配置项

- Android 构建：`meow.baiduApiBaseUrl` Gradle property 或 `MEOW_BAIDU_API_BASE_URL`
  环境变量 → `BuildConfig.BAIDU_BACKEND_BASE_URL`。release 只接受 HTTPS。
- Worker：`BAIDU_CLIENT_ID`、`BAIDU_REDIRECT_URI`、`PUBLIC_BASE_URL`、
  `APP_RESULT_DEEPLINK`（vars）；`BAIDU_CLIENT_SECRET`、`TOKEN_ENCRYPTION_KEY`（secrets）。
  详细部署顺序见 `backend/README.md`。
- 构建配置里不要写入 AppKey/SecretKey/refresh_token/Keystore 密码。`.dev.vars`、`keystore/`
  已在 `.gitignore` 中。

### 必须保持一致的配置

1. Android 清单里的 deep link scheme/host/path
   `meowlisten://baidu-oauth/complete` ↔ Worker 的 `APP_RESULT_DEEPLINK`。
2. Worker 的 `BAIDU_REDIRECT_URI` ↔ 百度开放平台后台登记的授权回调地址（精确匹配）。
3. Worker 的 `PUBLIC_BASE_URL` ↔ App 的 `BAIDU_BACKEND_BASE_URL` 主机部分（可带路径前缀时
   以 Worker 实际路由为准，当前路由根路径固定为 `/v1` 和 `/oauth`）。

### 后端运维与注意事项

- 运行 `npm run typecheck`、`npm test`；修改 D1 表结构时新增 migration，不要修改已应用
  的 `0001_init.sql`。
- `TOKEN_ENCRYPTION_KEY` 丢失将导致所有已有会话无法解密，需要用户重新授权；目前不支持
  在线轮换/多密钥。密钥应保存在可恢复的密码管理器中。
- 暂无内置限流与自动过期清理；上线前按 `backend/README.md` 配置 Cloudflare 限流，并
  定期清理长期 pending/needs_reauth 的会话。
- 不要打开会记录完整查询串的访问日志：`/oauth/baidu/callback?code=...` 可能包含一次性
  授权码。
- Koin 中 `BaiduAccountManager` 是单例，进程内状态与 session 缓存以此为准；不要创建多个
  实例。`CloudDownloadManager` 同理，前台服务与 ViewModel 通过同一个单例协作。

### 数据库迁移

- 当前 `AppDatabase` 版本 8，`MIGRATION_7_8` 新增 `cloud_downloads` 表及两个索引。
  发布前需用上一个正式版的数据库副本验证升级安装，确认本地歌曲、歌单、统计仍在。
- 数据库生成代码位于 `app/build/generated/source/kapt/.../AppDatabase_Impl.java`，可用于
  核对实际 schema 与迁移 SQL。
- 云下载记录与本地文件是两份状态：`reconcileOnAppOpen` 会删除文件缺失的 COMPLETED 记录、
  清理孤儿 `.part`、重置中断任务。删除数据库只会在下次启动时按规则修复，不会自动保留
  孤儿文件。

### 离线下载常见问题

- **下载停在排队/等待**：先解锁 Wi-Fi、确认仅 Wi-Fi 开关、确认通知渠道未被禁用；Android 15
  的 dataSync 每日配额用尽时会转为「系统暂时限制了后台下载」，需要等系统额度恢复或前
  台重试。
- **进度条/通知不更新**：确认 `CloudDownloadService` 是前台服务、通知权限已授予；
  下载调度器运行在应用进程内，系统杀进程后任务会在下次打开 App 时恢复。
- **暂停后恢复从头开始**：检查服务器是否支持 Range（百度 CDN 支持）；若 CDN 返回 200 或
  Content-Range 不匹配，安全策略是从头下载，不能拼接错误数据。
- **本地文件与记录不一致**：运行一次 App 即可触发 reconcile；不要手动只删文件不改数据库。
- **重新登录后旧任务仍显示授权失败**：重连时会把 `AUTH_REQUIRED`、`NOT_CONNECTED`、
  `NOT_CONFIGURED` 的 QUEUED 失败任务自动重新排队；其他失败需要在离线页手动重试。

### 播放常见问题

- 云盘歌曲无法播放/提示来源错误：查看 `BaiduCloudApiClient` 与网络请求；dlink 过期时
  应强制刷新。不要为了排查把 access_token 或 dlink 完整打印到 logcat。
- 队列被替换/小播放器展开后顺序错误：检查 `PlaybackQueueStore` 与
  `SongPlayerActivity.start`/`onNewIntent`；队列同步必须走 store，不要再把歌曲列表塞进
  Intent。
- 收藏按钮在云盘歌曲上隐藏、听歌统计不计入云盘歌曲属于 v1 的明确设计，不是故障。
- 播放失败 Toast 文案来自 `BaseSongPlayerActivity` 与 `PlaybackMessageException` 通道；
  新增错误类型时同步更新 `player` 模块的 `Strings` 与错误映射。
- 通知栏大/小布局的 `RelativeLayout` 引用必须使用本布局中存在的 ID；发布前运行
  `./gradlew :app:lintVitalRelease`，避免 `UnknownId` 导致布局预览与实际位置异常。
