# 小猫听听

面向家庭与儿童场景的 Android 音乐播放器：播放本机曲库，也可以让每个用户连接
**自己的百度网盘**，浏览授权文件夹并播放；喜欢的歌曲可以显式下载到本机，离线也能听。

## 功能

- **本地曲库**：扫描本机音频，按歌曲 / 专辑 / 歌手 / 文件夹 / 播放列表浏览，支持搜索、
  听歌统计、睡眠定时、深色模式和家长锁。
- **百度网盘**：底部「网盘」Tab；通过百度官方目录授权连接自己的账号，在授权范围内
  浏览目录、在线播放和下载。每个用户使用自己的账号，不共享账号或 Cookie。
- **离线下载**：单曲或当前文件夹歌曲下载；队列、暂停/继续、断点续传、仅 Wi-Fi、
  前台进度通知（含暂停动作）、失败重试；离线页播放已下载歌曲。
- **播放体验**：复用 Media3/ExoPlayer 与现有 `SongPlayerService`；云盘队列与本地队列
  一样支持小播放器、全屏队列、切歌、后台播放和系统通知。

## 工程结构

| 目录 | 职责 |
| --- | --- |
| `app/` | 界面、业务、数据、依赖注入与资源、离线下载、Robolectric/单元测试 |
| `player/` | 播放内核封装、前台播放服务、媒体会话、播放通知 |
| `backend/` | 自建百度 OAuth Token Broker（Cloudflare Workers + D1 + TypeScript） |
| `docs/` | 架构、维护、测试、百度网盘接入与部署文档 |

## 百度网盘接入（上线必读）

完整说明见 **[docs/CLOUD_NETDISK.md](docs/CLOUD_NETDISK.md)**，后端命令见
**[backend/README.md](backend/README.md)**。

为保护长期凭据，采用服务端 Token Broker：

- APK **不包含**百度 AppKey/SecretKey，也**不保存**百度 refresh_token；
- 每个安装生成匿名会话密钥，服务端加密保存百度 token；
- App 只拿短期 access_token；退出登录会删除服务端会话；
- 流式播放使用目录授权 + `list` / `filemetas` + HTTP Range；下载只由用户显式触发。

接入前需要：

1. 百度开放平台应用（完成实名认证、申请只读/下载所需最小权限、配置公网 HTTPS 回调
   地址、提交上线审核）；
2. 部署 `backend/` 到 Cloudflare Workers + D1，并配置 secrets；
3. 构建 App 时设置后端地址：

   ```bash
   MEOW_BAIDU_API_BASE_URL="https://<你的 Worker 域名>" ./gradlew assembleDebug
   # 或
   ./gradlew -Pmeow.baiduApiBaseUrl="https://<你的 Worker 域名>" assembleDebug
   ```

   地址为空时 App 的网盘页会显示「服务未配置」。release 只接受 HTTPS。
   `BAIDU_CLIENT_ID`、`BAIDU_CLIENT_SECRET`、`TOKEN_ENCRYPTION_KEY` 均不进入 Android 工程。

## 构建

环境：JDK 17、Android SDK 36（compileSdk 36 / targetSdk 35 / minSdk 23）、项目自带
Gradle Wrapper 8.13。本地 SDK 路径可用 `ANDROID_HOME` 或 `local.properties` 指定。

```bash
./gradlew assembleDebug
./gradlew assembleRelease   # 发布版需配置 keystore/keystore.properties（不提交）
```

需要后端地址的构建可参考上一节。首次构建会下载 Android/AndroidX 依赖。

## 测试

```bash
./gradlew test                       # app + player 单元测试（含 Robolectric）
cd backend && npm test && npm run typecheck
```

- 后端：Vitest 覆盖会话、百度 OAuth、token/refresh、刷新锁、登出、AES-GCM 与 D1 SQL。
- App：账号状态机、Token Broker/百度 API 客户端、仓库授权/分页/缓存/重试、下载管理器
  （真实 OkHttp + MockWebServer：200/Range/403 刷新/暂停/取消/网络等待/授权失败）、
  Robolectric 启动、五个 Tab、未配置文案、通知深链与授权回调中转页。
- **真机、真实百度账号与真实 Worker 的端到端验证尚未完成**（需要百度 AppKey/SecretKey、
  公共 HTTPS 回调、上线审核和 Android 设备）。上线前请按
  [docs/CLOUD_NETDISK.md](docs/CLOUD_NETDISK.md) 第 9 节逐项验收。

## 隐私与数据

- 本地曲库、播放列表、听歌统计保存在本机 Room 数据库；离线歌曲保存在 App 专属外部
  目录 `Android/data/com.android.musicplayer/files/Music/cloud_music/`，不写入系统媒体库。
- 百度登录数据使用 Android Keystore 加密后保存，明文 token 不落盘、不进日志；
  云盘登录与离线文件不参与自动备份/设备迁移。
- 云盘歌曲不写入本地歌曲表和听歌统计；已下载歌曲可离线播放，退出网盘登录不会删除
  已下载文件，删除记录/文件由用户在离线页操作。
- 后端只接收匿名会话、设备密钥哈希与百度 OAuth 所需信息；不记录请求日志。部署时请
  自行配置 Cloudflare Rate Limiting/WAF，并妥善保管 `TOKEN_ENCRYPTION_KEY`。

## 更多文档

- [架构与模块职责](docs/ARCHITECTURE.md)
- [维护与故障排查](docs/MAINTENANCE.md)
- [测试策略](docs/TESTING.md)
- [百度网盘接入与离线下载](docs/CLOUD_NETDISK.md)
- [变更记录](CHANGELOG.md)
- [后端 API 与部署](backend/README.md)

## License 与致谢

本项目基于 [ZahraHeydari/MusicPlayer](https://github.com/ZahraHeydari/MusicPlayer)
（Apache License 2.0）演进，保留原有版权与许可声明。新增的百度网盘接入、离线下载、
Token Broker 与相关文档同样以 Apache License 2.0 提供；使用百度网盘开放平台时还须
遵守百度开放平台的协议与审核要求。
