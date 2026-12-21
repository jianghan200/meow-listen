# 百度网盘接入与离线下载

本文说明「小猫听听」的网盘登录、目录浏览、在线播放、离线下载和上线部署。
实现采用 **自建 Token Broker** 方案：App 不保存百度 AppKey/SecretKey，也不保存
百度 refresh_token；每个用户连接自己的百度网盘账号。

## 1. 能力边界

当前版本提供：

- 百度网盘**目录授权**登录。用户可以在百度授权页选择指定文件夹或全盘；App 只访问
  本次授权范围及其子目录。
- 浏览授权目录、返回上一级、面包屑跳转、按名称自然排序、分页加载（每页 200 项，
  自动跳过空页，最多连续 5 页）。
- 在线播放常见音频（MP3 / FLAC / M4A / AAC / WAV / OGG / OPUS 等，实际播放能力取决于
  设备媒体解码器）。不支持的扩展名不会被列出。
- 单曲下载当前文件夹全部歌曲。下载任务持久化、失败重试、暂停/继续、Range 续传、
  仅 Wi-Fi 开关、前台通知与通知栏暂停。
- 离线页播放已下载歌曲。即使退出网盘登录，本地已下载文件仍可播放。

当前版本**不做**：云端搜索、收藏、播放历史、云歌单、上传/删除/移动/分享、递归下载
子文件夹、云端标签页的封面和音频元数据解析。网盘页面只提供「读取」与用户显式触发的
「下载」能力。离线文件默认不进入系统媒体库，也不写入本地歌曲表。

## 2. 为什么采用 Token Broker

百度刷新令牌是一次性轮换的长期凭据。若把它放进 APK：

- 反编译或抓包即可获取长期访问能力，无法按设备吊销；
- 一旦泄露，泄露的是所有使用同一内置 `client_secret` 的安装；
- 百度开放平台审核和隐私合规也难以接受。

因此采用服务端持有密钥和 refresh_token 的结构：

```
Android App                      Cloudflare Worker + D1             百度网盘
-----------                      -------------------------            --------
生成 256-bit 会话 secret
POST /v1/sessions {secretHash}  ──▶ 创建匿名会话、state
打开 authorizeUrl               ──▶ GET /oauth/baidu/start ───────▶ 授权页
                                                              ─────▶ redirect_uri
                                 GET /oauth/baidu/callback
                                 用 code 换 token；AES-GCM 加密保存
                                 ──▶ 302 meowlisten://...?status=success
POST /sessions/{id}/token       ──▶ 返回短期 access_token
Bearer access_token 调 list/    ──▶ 百度开放平台
filemetas，再按 Range 下载
```

要点：

- **设备端**：只持有匿名 `sessionId`、设备生成的 256-bit 会话 secret、以及短期
  `access_token`。会话 secret 使用 Android Keystore 的 AES-256-GCM 加密后再写入
  `SharedPreferences`；明文 token 不写文件、不进日志、不进备份。
- **Token Broker**：使用 AES-256-GCM 加密保存 access/refresh token，密文带会话/字段
  AAD；refresh 在每会话的 D1 锁内单次轮换；会话 secret 只保存 SHA-256。
- **深链**：只传递 `status` 与固定 `reason`，不传递 code、token 或 state。
- **授权边界**：App 对每次目录列表与直链解析都检查 `authorized_paths`；包含 `.`/`..`
  段的路径直接视为非法。直链（dlink）只存在内存缓存中，切换账号即失效。
- 退出登录会调用 `DELETE /v1/sessions/{id}` 删除服务端会话；用户取消授权也会尽力删除
  匿名会话。已下载的本地文件不会因退出登录被删除。

## 3. 百度开放平台准备

1. 在 [百度网盘开放平台](https://pan.baidu.com/union/) 完成开发者实名认证并创建应用，
   取得 **AppKey (client_id)** 与 **SecretKey (client_secret)**。
2. 按最小必要原则申请读取/下载相关权限（只读即可）。不要为本功能申请上传、修改、
   删除、分享等权限。
3. 在应用后台填写回调地址，必须与后端环境变量 `BAIDU_REDIRECT_URI` **完全一致**：

   ```text
   https://<你的 Worker 域名>/oauth/baidu/callback
   ```

   百度开放平台通常要求公网 HTTPS 回调，不能使用 localhost 或手机本地地址。
4. 提交上线审核。未审核应用存在用户数和调用频率限制（按之前查阅的官方说明为
   10 个授权用户、10 次/小时，实际以控制台当前说明为准）。在通过审核前，分发范围
   应控制在测试用户内。
5. 用至少两个真实百度账号做验收，覆盖：指定文件夹授权、全盘授权、拒绝授权、
   取消授权、token 过期后的自动刷新。全盘授权还需要应用后台具备对应能力。
6. 若后续在百度网盘侧解除应用授权，App 下次调用会收到授权错误，任务会暂停/失败；
   重新在 App 内连接即可。

> 回调地址、AppKey、SecretKey 是线上配置，不进入 APK。`client_secret` 只配置在
> Cloudflare Worker 的 secret 中。

## 4. 部署 Token Broker（Cloudflare Workers + D1）

后端代码在 [`backend/`](../backend/)，完整命令、环境变量、API 约定和安全说明见
[`backend/README.md`](../backend/README.md)。最短部署路径：

```bash
cd backend
npm install
npx wrangler login

# 1) 创建 D1 数据库，把 database_id 填入 wrangler.toml（绑定名保持 DB）
npx wrangler d1 create meow-listen-oauth

# 2) 编辑 wrangler.toml 的 [vars]：BAIDU_CLIENT_ID、PUBLIC_BASE_URL、
#    BAIDU_REDIRECT_URI、APP_RESULT_DEEPLINK
#    其中 APP_RESULT_DEEPLINK 必须是 meowlisten://baidu-oauth/complete

# 3) 迁移远程 D1
npm run db:migrate:remote

# 4) 首次部署，让 Worker 存在（此时缺少 secret，业务接口会返回
#    503 server_misconfigured，/health 已可用）
npm run deploy

# 5) 写入两个密钥；TOKEN_ENCRYPTION_KEY 用 openssl rand -base64 32 生成并备份
npx wrangler secret put BAIDU_CLIENT_SECRET
npx wrangler secret put TOKEN_ENCRYPTION_KEY

# 6) 最终部署并检查健康接口
npm run deploy
curl https://<你的 Worker 域名>/health
```

上线前建议自行增加：

- Cloudflare Rate Limiting/WAF 规则（尤其是 `/v1/sessions` 与 `/oauth/*`）；项目本身
  不内置限流；
- 定期清理超过保留期的 pending/needs_reauth 会话（见后端 README 的 Operations）；
- Workers Logs 的查询串脱敏。回调 URL 中的 `code` 不应进入日志。

`TOKEN_ENCRYPTION_KEY` 丢失或更换后，已有加密会话将无法解密，用户需要重新授权；
当前没有自动密钥轮换。

## 5. 构建 Android App

在项目根目录设置后端地址后构建：

```bash
# 方式一：环境变量
MEOW_BAIDU_API_BASE_URL="https://<你的 Worker 域名>" \
  ./gradlew assembleDebug

# 方式二：命令行 Gradle property
./gradlew -Pmeow.baiduApiBaseUrl="https://<你的 Worker 域名>" assembleDebug
```

也可以把 `meow.baiduApiBaseUrl=...` 写入用户级 `~/.gradle/gradle.properties` 或项目
根 `gradle.properties`（不要提交真实生产域名/签名配置到不合适的仓库分支）。release
构建优先使用环境变量，避免把域名固化进仓库。

- 后端地址为空时，网盘页显示「服务未配置」，不显示连接按钮；这是预期行为。
- release 构建只接受 HTTPS 地址；debug 构建允许 `http://`（清单里通过 debug
  manifest 允许明文）以便对本地 `wrangler dev` 调试。
- 真机调试本地 Worker 时，把手机可访问的 HTTPS 隧道地址或局域网地址放入
  `meow.baiduApiBaseUrl`。模拟器访问宿主机通常用 `http://10.0.2.2:8787`。
- 百度深链由 `BaiduOAuthCallbackActivity` 接收，scheme/host/path 固定为
  `meowlisten://baidu-oauth/complete`。如果修改后端 `APP_RESULT_DEEPLINK`，必须同步
  修改 Android 清单。

## 6. 数据与文件位置

- Room 数据库版本 8，新增 `cloud_downloads` 表；保留 7→8 迁移，不清理已有本地曲库。
- 离线文件保存在 App 专属外部目录：

  ```text
  Android/data/com.android.musicplayer/files/Music/cloud_music/<fsId>.<ext>
  ```

  使用 `.part` 文件做断点续传，完成后原子重命名。卸载 App 时系统会清理该目录。
- `meow_cloud_auth.xml`（Keystore 密文）以及 `Music/cloud_music` 均从自动备份和
  设备迁移中排除。云下载记录会随数据库备份，但在新设备打开 App 时若文件不存在会被
  清理，不会出现「记录存在但文件是空的」。
- 下载任务只从前台「离线下载」通知中的暂停、离线页按钮、任务菜单或 App 前台时
  触发。不在用户播放时自动缓存，不下载未点击的曲目。

## 7. 离线下载可靠性

- 单一 Worker 按队列下载；断网/超时最多重试 3 次（1.5s/4s/8s），之后记为可重试失败。
- 暂停会取消当前 HTTP 连接、保留 `.part`；恢复时优先用 `Range` 续传。服务器返回
  200 或 Range 不匹配时会安全地从头下载。
- HTTP 401/403 会强制刷新 dlink 并重试一次；仍失败且是授权问题时，队列标记为
  `AUTH_REQUIRED`，重新连接后自动重新排队。
- 下载前检查剩余空间；不足时记为存储失败。文件写入完成后校验长度。
- 默认仅 Wi-Fi。等待网络时任务状态为「等待下载」并展示等待原因；前台通知会显示
  等待 Wi-Fi / 等待网络。
- 前台服务类型为 `dataSync`，带通知、通知栏暂停动作与点击进入离线页。Android 15
  对 dataSync 有累计时长限制；达到限制时 Service 会暂停任务并移除通知，下载队列
  转为可重试失败（文案「系统暂时限制了后台下载」）。
- 下载过程中 App 被系统杀进程：下次打开 App 会清理孤立的 `.part`、把中断任务重置为
  排队；用户主动「全部暂停」的状态不会被自动恢复。

## 8. 用户体验路径

1. 底部导航「网盘」→「网盘文件」。未配置后端时显示服务未配置；已配置时显示连接页。
2. 点击连接 → 系统浏览器/Custom Tab 打开百度官方授权页 → 选择目录或全盘 → 返回 App。
3. 授权成功后显示账号信息与授权范围；根页列出授权文件夹或「我的网盘」。点击目录
   进入，点击音频播放，右上角可选择「下载本文件夹歌曲」。
4. 单曲下载按钮在列表项右侧；下载中显示进度，下载完成后变为完成标记，点击进入离线页。
5. 「离线下载」子页分「下载任务」和「已下载」两段：可全部暂停/继续、单任务重试/取消、
   删除已完成文件、播放全部已下载歌曲；固定展示占用空间和仅 Wi-Fi 开关。
6. 退出登录时会先暂停未完成任务，再删除服务端会话并清空本地登录数据；已下载文件
   保留在设备上。

## 9. 自动化验证与上线前设备验收

自动化覆盖：

- App JVM 单元测试：路径授权边界、音频格式工具、账号状态机（登录/取消/换取/刷新/
  并发刷新/重新授权/退出）、Xpan API 客户端（请求签名、errno/HTTP 错误映射）、
  Token Broker 客户端（HTTPS 校验、请求头、错误码）、仓库（目录过滤/排序/分页/
  授权路径、dlink 缓存/刷新/重试）、下载管理器（真实 OkHttp + MockWebServer：
  200 下载、Range 续传、403 刷新重试、网络等待、暂停保活、授权失败、取消/删除、
  前台服务拒绝）。
- App Robolectric 快速验证：启动 MainActivity、五个底部 Tab、未配置后端时的登录页、
  切到离线页、通知深层链接回到离线页、百度深链中转页。
- 后端 Vitest：71 个用例覆盖会话、OAuth 回调、token/refresh、refresh 锁、登出、
  加密与 D1 SQL。

**没有覆盖、也无法在无百度凭据/无真机环境覆盖的内容**：真实百度 OAuth 授权页、
真实文件列表/dlink、真实 CDN 播放与下载、真实前台服务/通知/锁屏行为、Android
不同厂商后台上限制、MicroSD/低存储真实设备表现、无障碍 TalkBack 全程。

上线前必须在真机完成以下验收（两个账号、至少一台 Android 13+ 和一台旧版本）：

- [ ] 指定文件夹与全盘授权都能完成并返回 App；取消/拒绝授权有明确文案。
- [ ] 授权目录内能列目录、翻页、返回上一级、面包屑跳转；超范围目录不可进入。
- [ ] MP3/FLAC/M4A 等常见格式在线播放；切换到云盘队列后小播放器、全屏队列、切歌、
      暂停/继续、后台播放和系统通知都正常。
- [ ] 本地曲库仍可播放；云盘歌曲不会写入本地歌单/收藏/听歌统计。
- [ ] 单曲、整文件夹下载；Wi-Fi/移动网络切换；暂停后杀进程再恢复能续传。
- [ ] 通知进度、通知栏暂停、通知点击进入离线页、下载完成通知消失。
- [ ] 断网、断 Wi-Fi、百度授权被解除时错误提示与恢复路径正确。
- [ ] 离线飞行模式播放、删除文件、释放空间。
- [ ] 深色模式、字体放大、TalkBack 读屏、小屏设备布局。
- [ ] 正式签名包构建与覆盖升级安装（Room 7→8 迁移保留本地曲库）。
- [ ] 确认后端生产 HTTPS、D1 迁移、密钥、审核状态和限流规则到位。

当前仓库**未完成真机与真实百度/Worker 端到端验收**；在拿到 AppKey/SecretKey、
公共 HTTPS 回调域名和上线审核前，无法声称这些链路已经在线验证。

## 10. 常见问题

| 现象 | 排查 |
| --- | --- |
| 网盘页显示「服务未配置」 | 构建时 `meow.baiduApiBaseUrl` / `MEOW_BAIDU_API_BASE_URL` 为空，或 release 使用了 http。 |
| 连接后浏览器返回「exchange_failed」 | 检查 Worker 的 `BAIDU_CLIENT_SECRET`、回调地址是否与百度后台完全一致、`PUBLIC_BASE_URL` 是否公网可达。 |
| `/v1/sessions` 返回 503 | Worker 缺少 secret 或配置格式错误；先 `wrangler secret put`，再查看 `/health`。 |
| 刷新失败但旧歌缓存 | 缓存是正常行为；AuthRequired 时会要求重新连接。若 dlink 过期，App 会强制刷新一次。 |
| 下载一直等待 | 默认仅 Wi-Fi；关闭开关或连接 Wi-Fi。系统禁止后台 dataSync 时，可前台重新开始。 |
| 登录后仍提示授权失败 | 百度侧解除了授权或 token 被 revoke，退出后重新连接。 |
| 重装/换机后需要重新登录 | Keystore 密文不参与备份，这是预期；离线歌曲可在登录后重新下载。 |

## 参考（百度开放平台官方文档）

- [目录授权（原快速授权）](https://pan.baidu.com/union/doc/%E4%BD%BF%E7%94%A8%E5%85%A5%E9%97%A8/%E6%8E%A5%E5%85%A5%E6%8E%88%E6%9D%83/%E7%9B%AE%E5%BD%95%E6%8E%88%E6%9D%83)
- [获取文件列表](https://pan.baidu.com/union/doc/%E5%9F%BA%E7%A1%80%E7%BD%91%E7%9B%98%E6%9C%8D%E5%8A%A1/%E8%8E%B7%E5%8F%96%E6%96%87%E4%BB%B6%E4%BF%A1%E6%81%AF/%E8%8E%B7%E5%8F%96%E6%96%87%E4%BB%B6%E5%88%97%E8%A1%A8)
- [查询文件信息（filemetas / dlink）](https://pan.baidu.com/union/doc/%E5%9F%BA%E7%A1%80%E7%BD%91%E7%9B%98%E6%9C%8D%E5%8A%A1/%E8%8E%B7%E5%8F%96%E6%96%87%E4%BB%B6%E4%BF%A1%E6%81%AF/%E6%9F%A5%E8%AF%A2%E6%96%87%E4%BB%B6%E4%BF%A1%E6%81%AF)
- [下载文件](https://pan.baidu.com/union/doc/%E5%9F%BA%E7%A1%80%E7%BD%91%E7%9B%98%E6%9C%8D%E5%8A%A1/%E4%B8%8B%E8%BD%BD)
- [权限与配额](https://pan.baidu.com/union/doc/%E4%BD%BF%E7%94%A8%E5%85%A5%E9%97%A8/%E6%9D%83%E9%99%90%E4%B8%8E%E9%85%8D%E9%A2%9D)

开放平台文档会更新，本文所述的错误码、未审核配额和授权页行为请以控制台/最新官方
说明为准。本项目不内置任何百度应用的 AppKey/SecretKey。

## 11. 上线合规与运营清单

- **隐私政策/用户协议**：在上架渠道和 App 内提供可访问版本，明确说明会使用百度网盘目录
  授权、获取授权范围内的文件元数据与下载直链、保存账号昵称/头像（如有）、保存离线文件。
  说明退出登录会删除服务端会话和本地登录数据、卸载 App 会移除离线文件、通过百度网盘
  授权管理可撤销授权。隐私政策需与后端及 Cloudflare 的实际数据处理一致。
- **应用商店数据安全表单**：按渠道要求申报账号信息、文件信息、设备/网络诊断等处理情况；
  如把离线文件或云盘标题视为用户内容，应如实描述。
- **国内合规**：上线审核、App 备案、隐私合规检测、第三方 SDK/敏感权限说明等按目标渠道
  与所在地要求办理；本仓库不替代法律意见。若使用 Cloudflare 境外节点，请先评估适用
  的跨境/个人信息保护要求。
- **百度开放平台**：完成应用审核并遵守其品牌、用户协议、权限与配额规则；不要把同一
  AppKey/SecretKey 用于无关应用。
- **限流与成本**：给 Worker 增加 Cloudflare Rate Limiting/WAF，给 D1 设置保留期/清理策略，
  配置告警；在上线前做一次额度耗尽、上游 5xx、D1 不可用演练。
- **签名与发布**：在安全环境生成 keystore，备份机密；将 `MEOW_BAIDU_API_BASE_URL` 指向
  生产 Worker 后构建并签名 release。不要在构建机环境变量或 CI 日志中泄漏
  `BAIDU_CLIENT_SECRET`、`TOKEN_ENCRYPTION_KEY` 或签名密码。
- **客服路径**：提供退出登录、删除离线文件、清除服务端会话的操作说明与问题反馈入口。
