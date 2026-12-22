# 平板布局与交互适配说明

适用版本：`baidu-netdisj-local`（1.2）  
适配阈值：`sw600dp`（`values-sw600dp/`）

## 1. 本次修复的缺陷

| 问题 | 原因 | 修复 |
| --- | --- | --- |
| 旋转屏幕后播放页跳回启动时点的歌并从头播放 | `SongPlayerActivity.onCreate()` 无条件调用 `onNewIntent(intent)`，把 Intent 里的原始 `Song` 传给 `setData()`；旋转重建时当前曲目已不同，触发 `play()` | `handleIntent(intent, fromRecreation)`：重建时只恢复队列快照与来源，不消费启动 Intent 里的歌曲；仅首次创建或进程死亡后 ViewModel 为空时才按 Intent 起播；真正的新 Intent 仍通过 `onNewIntent()` 处理 |
| 播放结束后点播放按钮无法重播 | ExoPlayer 自然播完进入 `STATE_ENDED`，`playWhenReady` 仍为 true，`ExoPlayer.play()` 不会自动从头播 | `ExoPlayerManager.play()` 检测 `STATE_ENDED` 时先 `seekTo(0)` |
| LeakCanary 报 `SongPlayerActivity` 泄漏 | `BaseSongPlayerActivity.onDestroy()` 解绑前未 `removeListener()`，单例 `SongPlayerService.mCallback` 仍持有已销毁 Activity；`mHandler` 也仍有待处理消息 | `unbindService()` 前 `mService?.removeListener()`，并在 `onDestroy()` 移除 Handler 消息 |
| 网盘页横屏两个 Tab 挤在一起/重叠 | Material `TabLayout` 默认 `tabMaxWidth=264dp`，平板单 Tab 超过上限后退化为内容宽度并居中；网盘页只有 2 个 Tab，视觉上贴在一起 | 网盘页与曲库页 `TabLayout` 显式设置 `app:tabMaxWidth="0dp"`，保留 `tabGravity="fill"`，Tab 按可用宽度等分 |
| 播放队列在平板上横跨整屏，信息分散两端 | 队列底部卡片固定 `match_parent` | 平板（`sw600dp`）由 `SongPlayerActivity` 将队列卡片设为 `min(屏宽, 720dp)` 并 `bottom|center_horizontal` 居中 |
| 弹窗/底部弹层在平板上过宽 | 歌单添加歌曲搜索框与歌曲详情底部弹层无最大宽度 | `search_dialog_max_width=560dp`、`song_detail_sheet_max_width=640dp`，在代码中对 Window 设置宽度与居中 |

## 2. 平板专属布局策略

- **主框架**（`activity_main.xml` + `MainActivity`）
  - `sw600dp` 下隐藏底部导航，启用左侧 `NavigationRailView`（复用同一 `bottom_nav_menu` 与选中态色）。
  - 主内容区（`main_pager_container`、`mini_player_host`、`toolbar_content`）限制最大宽度 `content_max_width=920dp` 并水平居中。
  - 手机保持原底部导航与全宽内容，不受影响。
- **内容宽度**
  - 主 Tab（首页/文件夹/曲库/网盘/成长）位于限宽后的 ViewPager 内，自动获得 920dp 内容宽度。
  - 二级页通过 `MaxWidthFrameLayout`（`app:contentMaxWidth`）或 ConstraintLayout `layout_constraintWidth_max` 限宽居中：
    - 设置页 `settings_max_width=680dp`
    - 文件夹详情/歌单/专辑/艺术家/流派/文件夹管理/收听历史/文件夹统计 `content_max_width=920dp`
    - 搜索页 `search_max_width=760dp`
- **尺寸与字号档位**（`values-sw600dp/dimens.xml`）
  - `screen_gutter=32dp`、`row_min_height=76dp`、`list_thumb_size=60dp`、`touch_target_min=52dp`、`space_8=40dp`。
  - 字号档位整体上调约一级：`text_display 34sp`、`text_page_title 26sp`、`text_section_title 21sp`、`text_list_title 18sp`、`text_body 15sp` 等。
  - 首页 Hero 最小高度 `300dp`；成长场景高度 `300dp`；空状态图标 `140dp`；云盘登录 Hero `156dp`。
- **播放器**
  - 横竖屏均限制标题/歌手最大宽度 `760dp`、进度条 `700dp`、控制按钮组 `560dp` 并居中。
  - 播放按钮/触控尺寸在平板放大：切换按钮 `80dp`、普通控制 `56dp`。
  - 队列卡片限制 720dp 居中悬浮。
- **弹层**
  - `PlaylistDetailActivity` 的添加歌曲搜索弹窗最大 560dp。
  - `SongPlayerDetailBottomSheet` 的歌曲详情底部弹层最大 640dp、底部居中。

## 3. 新增/修改文件索引

- 平板资源：`app/src/main/res/values-sw600dp/dimens.xml`、`values-sw600dp/bools.xml`
- 基础 token：`app/src/main/res/values/dimens.xml`、`values/bools.xml`、`values/attrs.xml`
- 通用容器：`app/src/main/java/com/android/musicplayer/widget/MaxWidthFrameLayout.kt`
- 主框架：`activity_main.xml`、`MainActivity.kt`
- 主要页面：`fragment_home.xml`、`fragment_growth.xml`、`fragment_cloud.xml`、`fragment_library.xml`、`activity_settings.xml`、`activity_search.xml`、`content_folder.xml`、`content_main.xml`、`content_album.xml`、`content_artist.xml`、`content_genre.xml`、`activity_folder_manage.xml`、`activity_listening_history.xml`、`activity_folder_listening_stats.xml`、`view_empty_state.xml`、`view_cloud_login.xml`
- 播放器：`activity_song_player.xml`、`SongPlayerActivity.kt`、`SongPlayerDetailBottomSheet.kt`、`ExoPlayerManager.kt`、`BaseSongPlayerActivity.kt`
- 弹窗/伴奏：`PlaylistDetailActivity.kt`、`PlaylistActivity.kt`

## 4. 测试记录

- 设备：Pixel C 平板模拟器（2560×1800，320dpi，约 1280×900dp，Android 8.1 / API 27），横屏 + 竖屏。
- 已验证：
  - 左侧 NavigationRail、内容限宽居中、首页 Hero 与字号放大；底部导航在平板隐藏、手机仍显示。
  - 文件夹/曲库/网盘/成长/设置页布局；设置页 680dp 居中；搜索页 760dp。
  - 网盘页与曲库页 Tab 等分铺满，不再重叠。
  - 播放器进度条/控制区限宽居中；队列卡片 720dp 居中悬浮并支持展开。
  - 播放中切换曲目后旋转屏幕：当前曲目与进度保持，不再跳回启动曲目；LeakCanary 不再报告 `SongPlayerActivity` 泄漏。
  - 自然播放结束后点击播放：从 0 重新开始播放（修复 `STATE_ENDED`）。
  - 手机（默认布局）构建通过；实体手机断连后未完成最终真机回归，需恢复连接后补测底部导航与全宽内容。
- 尚未覆盖：Android 13+ 系统通知权限与 dataSync 限制、折叠屏/多窗口、超大字体、TalkBack、横竖屏动画过渡。

## 5. 图片资源

现有布局仍使用原插画文件，未在代码中引用缺失资源。两张低分辨率 PNG 在平板放大后清晰度不足，需求见：

- [`docs/TABLET_IMAGE_REQUIREMENTS.md`](TABLET_IMAGE_REQUIREMENTS.md)
