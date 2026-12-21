# Changelog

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
   
