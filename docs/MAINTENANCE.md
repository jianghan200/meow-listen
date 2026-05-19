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

