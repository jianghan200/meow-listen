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


