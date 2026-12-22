# 小猫听听

面向家庭与儿童场景的 Android 音乐播放器：播放本机曲库，也可以让每个用户连接
**自己的百度网盘**，浏览授权文件夹并播放；喜欢的歌曲可以显式下载到本机，离线也能听。
同一款 App 还提供「看动画学英语」：用家长自己的视频和字幕（可从本机或已授权的百度网盘
选择）连续看完整集，按字幕切上一句/下一句，点词、跟读和选做答题，并可用家长账号同步
进度、开通会员使用 AI 字幕/单词讲解/发音评测。

## 功能

- **本地曲库**：扫描本机音频，按歌曲 / 专辑 / 歌手 / 文件夹 / 播放列表浏览，支持搜索、
  听歌统计、睡眠定时、深色模式和家长锁。
- **百度网盘**：底部「网盘」Tab；通过百度官方目录授权连接自己的账号，在授权范围内
  浏览目录、在线播放和下载。每个用户使用自己的账号，不共享账号或 Cookie。
- **离线下载**：单曲或当前文件夹歌曲下载；队列、暂停/继续、断点续传、仅 Wi-Fi、
  前台进度通知（含暂停动作）、失败重试；离线页播放已下载歌曲。
- **播放体验**：复用 Media3/ExoPlayer 与现有 `SongPlayerService`；云盘队列与本地队列
  一样支持小播放器、全屏队列、切歌、后台播放和系统通知。
- **看动画学英语**：从本机或已授权的百度网盘选择视频 + SRT/VTT 字幕（网盘视频不复制，
  直接在线播放）；整集连续播放、按字幕上一句/下一句、单句循环、点词、生词本间隔复习、
  选做片段答题与整集挑战；家长账号、会员兑换码、生词/奖励云同步；本机视频 AI 字幕
  （仅上传音频）、AI 单词讲解、AI 发音评测；星星/徽章、家长学习报告与游戏平台绑定。
  视频画面不上传，AI 和云同步需要配置后端。

## 工程结构

| 目录 | 职责 |
| --- | --- |
| `app/` | 界面、业务、数据、依赖注入与资源、离线下载、Robolectric/单元测试 |
| `player/` | 播放内核封装、前台播放服务、媒体会话、播放通知 |
| `backend/` | Cloudflare Workers + D1 + TypeScript：百度 OAuth Token Broker、家长账号/会员、云同步、AI 代理与游戏奖励联动 |
| `docs/` | 架构、维护、测试、百度网盘接入、视频学习、隐私说明与后端 API 文档 |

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

## 看动画学英语

功能范围与实现说明见 **[docs/VIDEO_LEARNING.md](docs/VIDEO_LEARNING.md)**，后端接口契约见
**[docs/LEARNING_BACKEND_API.md](docs/LEARNING_BACKEND_API.md)**，隐私说明草稿见
**[docs/PRIVACY.md](docs/PRIVACY.md)**。

- 运行目录：首页「看动画学英语」卡片，或首页 → 底部导航保持原 5 个 Tab 不变；导入后进入
  「看动画」列表。本机导入的 P0 离线学习（导入、播放、点词、生词本、测验、解锁）不依赖
  网络；百度网盘视频直接在线播放，需要百度网盘连接和网络。
- 家长账号/AI/同步复用上面的 Worker 地址（`meow.baiduApiBaseUrl`）。地址为空时这些功能
  显示「服务未配置」，离线学习照常可用。后端需要配置管理员 key、AI provider 密钥和可选
  的游戏 webhook，见 `backend/README.md`。
- 会员目前通过兑换码或后端管理员发放开通，客户端不接入 IAP/支付 SDK。AI 接口在服务端
  强制检查有效会员；家长同意在客户端先行检查，注册时也会把同意版本写入账号记录。
- AI 字幕只上传本机视频的音频轨（重新封装为 M4A），不上传画面；发音评测只上传当次
  WAV 录音。网盘视频不复制到本机，播放/读取字幕时通过已有百度授权直接向百度网盘请求；
  网盘视频目前不参与 AI 字幕上传。视频学习数据使用独立 Room 数据库，不改动原有音乐数据。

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

- 后端：175 个 Vitest，覆盖会话、百度 OAuth、token/refresh、刷新锁、登出、AES-GCM、D1 SQL，
  以及学习账号、会员兑换、同步冲突、AI 上游归一化/鉴权、游戏配对与奖励 webhook。
- App：原有账号/百度/下载/曲库测试；新增字幕解析、分段、关键词/句型、测验生成、SRS、
  词表查询、学习仓库（Robolectric）、学习后端客户端（MockWebServer）和新增页面
  Robolectric 冒烟测试。
- **真机、真实百度账号、真实 Worker 与 AI provider 的端到端验证尚未完成**（需要百度
  AppKey/SecretKey、公共 HTTPS 回调、上线审核、设备/模拟器和后端密钥）。上线前请按
  [docs/CLOUD_NETDISK.md](docs/CLOUD_NETDISK.md) 第 9 节和 [docs/VIDEO_LEARNING.md](docs/VIDEO_LEARNING.md)
  的「验证状态」逐项验收。

## 隐私与数据

- 本地曲库、播放列表、听歌统计保存在本机 Room 数据库；离线歌曲保存在 App 专属外部
  目录 `Android/data/com.android.musicplayer/files/Music/cloud_music/`，不写入系统媒体库。
- 百度登录数据使用 Android Keystore 加密后保存，明文 token 不落盘、不进日志；
  云盘登录与离线文件不参与自动备份/设备迁移。
- 云盘歌曲不写入本地歌曲表和听歌统计；已下载歌曲可离线播放，退出网盘登录不会删除
  已下载文件，删除记录/文件由用户在离线页操作。
- 后端只接收匿名会话、设备密钥哈希与百度 OAuth 所需信息；不记录请求日志。部署时请
  自行配置 Cloudflare Rate Limiting/WAF，并妥善保管 `TOKEN_ENCRYPTION_KEY`。
- 视频学习：本机动画、字幕、跟读录音默认只在本机；从百度网盘导入的动画只保存文件引用，
  播放/读取字幕时直接向百度网盘请求，不经过学习后端；AI 字幕仅上传本机视频音频轨，AI 发音
  评测上传当次录音，AI 小老师发送单词和例句文本。家长账号的会话 token 用 Keystore 加密；
  密码只在后端以 PBKDF2 哈希保存。家长同意记录在注册时写入账号；注销账号删除云端同步/
  奖励/配对数据，本机数据保留。详见 [docs/PRIVACY.md](docs/PRIVACY.md)。

## 更多文档

- [架构与模块职责](docs/ARCHITECTURE.md)
- [维护与故障排查](docs/MAINTENANCE.md)
- [测试策略](docs/TESTING.md)
- [百度网盘接入与离线下载](docs/CLOUD_NETDISK.md)
- [看动画学英语（P0–P2 实现说明）](docs/VIDEO_LEARNING.md)
- [家长同意与隐私说明（草稿）](docs/PRIVACY.md)
- [视频学习后端 API 契约](docs/LEARNING_BACKEND_API.md)
- [变更记录](CHANGELOG.md)
- [后端 API 与部署](backend/README.md)

## License 与致谢

本项目基于 [ZahraHeydari/MusicPlayer](https://github.com/ZahraHeydari/MusicPlayer)
（Apache License 2.0）演进，保留原有版权与许可声明。新增的百度网盘接入、离线下载、
Token Broker、视频学习与相关文档同样以 Apache License 2.0 提供；使用百度网盘开放平台时还须
遵守百度开放平台的协议与审核要求。视频学习词表派生自 ECDICT（MIT License），许可文本
见 `app/src/main/assets/lexicon/ECDICT_LICENSE.txt`。
