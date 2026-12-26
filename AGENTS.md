# 小猫听听

只做app的竖屏版，除了播放视频有专属的横屏和全屏模式
平板和电视只有横屏

## 开发与验证

- 使用 JDK 17 和项目自带的 Gradle Wrapper（如 `JAVA_HOME=/Users/Han/Library/Java/JavaVirtualMachines/corretto-17.0.13/Contents/Home`）。
- 构建 debug 包固定带上百度后端地址：
  `./gradlew -Pmeow.baiduApiBaseUrl="https://bazi.vencloud.cn/meow-baidu" assembleDebug`
  （不要省略，否则 `BuildConfig.BAIDU_BACKEND_BASE_URL` 为空，App 会把网盘/账号显示为「服务未配置」并看起来像掉登录；本地授权文件其实没有被清除。）
- 单元测试：`./gradlew test`
- 设备测试：`./gradlew connectedAndroidTest`

## 项目边界

- `app` 负责界面、业务、数据、依赖注入和资源。
- `player` 负责播放内核、前台服务、媒体会话和通知。
- 复用 ExoPlayerManager，避免在 Activity 中单独创建播放器。
- 播放服务由 SongPlayerService 管理，通知动作由 PlayerNotificationManager 管理。
- 主题切换沿用 ThemeManager。
- Room 表结构变更需提供迁移方案，保留已有用户数据。
- 保留 Android 13 及以上与旧版本的音频权限分流。

## 界面验收

- UI 改动在可用设备上检查实际渲染、导航、交互和深浅色主题。
- 涉及播放交互时，验证切歌、暂停恢复、后台播放及通知控制。
- 未完成的设备验证须明确标注。

## 按需参考

- 架构与目录职责：docs/ARCHITECTURE.md
- 维护与故障排查：docs/MAINTENANCE.md
- 测试策略：docs/TESTING.md
