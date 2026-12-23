## 测试策略

### 目标
- 覆盖核心业务：扫描/仓库/用例/播放控制/权限与导航
- 稳定播放器行为：播放/暂停/切歌/通知/前台服务
- 保证数据库正确性：DAO 查询、迁移与事务

### 层次与类型
- 单元测试（JUnit/Mockito/MockK）
  - UseCase：输入->Repository 调用->输出
  - Repository：Mock DAO/Scanner，验证数据转换与异常分支
  - ViewModel：使用 `runTest` 与 `Turbine`（可选）验证状态流
- 仪表化测试（AndroidTest/Espresso）
  - Activity/Fragment：权限流程、导航、列表展示与交互
  - 播放器 UI：按钮点击、手势控制、通知动作
  - Room：真实数据库（使用 `Room.inMemoryDatabaseBuilder` 或测试 DB）
- 集成测试
  - 播放服务 + ExoPlayerManager：基础播放流水线
  - 通知栏交互：上一首/下一首/暂停恢复

### 测试准备
- 依赖注入：测试中用 Koin 替换模块，注入 Fake/Mock
- 数据：准备内存数据库或测试 Asset；扫描器可注入假数据源
- 协程：使用 `Dispatchers.setMain` 与 `StandardTestDispatcher`

### 示例用例建议
- UseCase
  - GetSongsUseCase：无数据、正常返回、异常抛出
  - SaveSongDataUseCase：插入/更新路径、失败回滚
- Repository
  - FolderRepositoryImp：当扫描返回空/异常时的处理
  - PlaylistRepositoryImp：增删改查与关联表一致性
- ViewModel
  - PlaylistViewModel：添加/删除歌曲后状态正确
  - MainViewModel：切换 Tab 与恢复状态
- Player
  - ExoPlayerManager：播放->暂停->继续->停止的状态序列
  - SongPlayerService：前台通知是否创建与更新
  - PlayerNotificationManager：通知动作触发正确命令

### 运行命令

```bash
./gradlew test
./gradlew connectedAndroidTest
```

### CI 建议
- 拉起模拟器/使用 Firebase Test Lab（可选）
- 关键目录缓存 Gradle，分任务并行
- 产出报告归档（JUnit/XML 与 HTML）

### 覆盖率
- 可集成 Jacoco 生成覆盖率报告；重点关注 UseCase/Repository/Player Manager

### 非功能测试
- 性能：大列表滚动、快速切歌、封面加载
- 稳定性：权限拒绝/授予反复切换、横竖屏/多窗口、来电打断
- 资源：内存泄漏（LeakCanary）、文件句柄、播放器释放




---

## 当前自动化测试覆盖（2026-12）

- 后端：`cd backend && npm test`（Vitest，71 个用例）与 `npm run typecheck`。覆盖匿名会话、OAuth 回调/幂等、token 刷新轮换、D1 锁、AES-GCM、登出与错误码。
- App 单元测试：纯 JVM + Robolectric；重点覆盖：
  - `CloudPathPolicyTest`、`AudioFormatsTest`：授权边界与音频扩展名；
  - `BaiduAccountManagerTest`：登录、取消、拒绝、pending 恢复、刷新窗口/单飞/并发/429 重试、reauth、logout、存储失败；
  - `BaiduCloudApiClientTest`：百度请求参数、响应解析、errno/HTTP 错误映射；
  - `BaiduBackendClientTest`：Broker 协议、会话 secret 头、HTTPS 配置校验、错误码；
  - `CloudMusicRepositoryImplTest`：目录过滤/排序/分页、授权路径拒绝、dlink 签名/缓存/会话隔离、401/403 强制刷新重试、永久授权失败；
  - `CloudDownloadManagerTest`：真实 OkHttp + MockWebServer 的 200 下载、Range 续传、403 刷新、等待 Wi-Fi、暂停保留 `.part`、授权失败批量标记、取消与删除、前台服务被拒绝；
  - `MainActivitySmokeTest`（Robolectric）：Koin 启动、五个底部 Tab、未配置后端的登录页、离线页切换、下载通知深链；
  - `BaiduOAuthCallbackActivityTest`（Robolectric）：深链仅转发 status/reason 并打开云盘页；
  - `KoinModuleTest` 与原有仓库/播放器测试继续保留。
- Player：Mockito 5（兼容 JDK 17/21）下的原有 `ExoPlayerManagerTest`。
- 使用时间限制：`UsageLimitEngineTest`（纯 JVM：视频开关、每日上限与跨天重置、单次上限/休息/不限、中英文轮换、清除记录）；
  `UsageLimitSettingsTest`（Robolectric：设置读写、设置页视频开关持久化、使用限制页展示、关闭视频后拦截视频库与学习页）。

### 仍需真机/真实环境的验证

- 真实百度 OAuth（授权页展示、选择文件夹/全盘、拒绝/取消）、真实 `list`/`filemetas`/dlink；
- 真实音频流在 ExoPlayer 中的播放、切歌、缓冲、后台与系统通知；
- 真实文件系统在低存储、SD 卡、权限/通知被拒绝、Doze/厂商后台限制下的行为；
- Android 13+ 通知权限运行时流程、Android 15 dataSync 配额到点后的暂停与重试；
- 覆盖升级安装的 Room 7→8 迁移（保留所有本地数据）；
- 深浅色、字体放大、TalkBack 与多尺寸屏幕的 UI 人工验收。

在配置真实 AppKey/SecretKey、公网 HTTPS 回调与审核通过前，不应把上述链路标记为已验证。
