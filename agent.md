# Agent Notes

## Product Direction

猫听听 is a local music and English audio player for children. The product goal is to turn an old phone into a simple learning player: local audio first, folder-based learning categories, listening-time tracking, and lightweight growth feedback.

Design source of truth: `design.md` at repo root. 

Core visual language:
- Warm cream background, soft white/yellow cards, orange/yellow primary actions.
- Cat character assets are the default identity for placeholders, empty states, folders, growth, and player artwork.
- Avoid cold adult-player styling, sharp rectangular inputs, pure black surfaces, dense settings screens, and high-contrast tech visuals.
- Keep touch targets large, copy short, and flows simple enough for children or parents.

## Architecture

This is an Android/Kotlin project with two Gradle modules:
- `app`: UI, DI, Room data layer, domain use cases, repositories, scanning, settings, growth, folders, playlists.
- `player`: AndroidX Media3 ExoPlayer wrapper, foreground playback service, notifications, playback ViewModel, shared player base activity.

Important stack:
- UI: AppCompat, Material Components, RecyclerView, ViewPager2, ViewBinding/DataBinding.
- DI: Koin.
- Data: Room.
- Async: Kotlin coroutines plus some legacy executor/handler code.
- Images: Coil.
- Playback: AndroidX Media3 ExoPlayer in the `player` module.

Key packages:
- `app/src/main/java/com/android/musicplayer/presentation/main`: main tabs, home/folders/growth/songs UI, mini player wiring.
- `app/src/main/java/com/android/musicplayer/presentation/settings`: settings and music-source management.
- `app/src/main/java/com/android/musicplayer/presentation/folder`: folder detail navigation and folder shortcuts.
- `app/src/main/java/com/android/musicplayer/presentation/songplayer`: full player screen.
- `app/src/main/java/com/android/musicplayer/utils`: scanning, album-art loading, theme management, listening-time formatting.
- `player/src/main/java/com/android/player`: playback base activity, service, ExoPlayer manager, notification manager.

## Current UI Conventions

Use and extend existing warm assets first:
- Cards/backgrounds: `bg_meow_card`, `bg_meow_card_yellow`, `bg_meow_stat_card`, `bg_settings_group`, `bg_settings_hero`.
- Icon containers: `bg_avatar_round`, `bg_toolbar_action`, `bg_folder_action`, `bg_section_toggle`, `bg_settings_icon`.
- Cat/vector assets: `ic_meow_cat`, `ic_meow_headphones`, `ic_meow_moon`, `ic_growth_tree`, `ic_meow_folder_cat`.
- Search assets: `ic_meow_search`, `bg_search_dialog`, `bg_search_field`.

Status bar handling:
- Main, folder detail, and settings pages apply `statusBars()` insets to `app_bar`. Keep new full-screen/top-level pages consistent with that pattern.

Folder UI:
- Folders are learning categories, not just file-system paths.
- Folder default artwork should use `ic_meow_folder_cat`; song default artwork still uses the regular cat/moon placeholders depending on context.

Search UI:
- `dialog_search.xml` is a custom rounded panel with its own title and close button. Avoid adding an AlertDialog system title for it.
- Main search and playlist add-song search both reuse this layout.

## Build Notes

The default shell Java can be Java 8 on this machine, which fails with the Android Gradle Plugin. Use JDK 17 explicitly:

```bash
JAVA_HOME=/Users/Han/Library/Java/JavaVirtualMachines/corretto-17.0.13/Contents/Home ./gradlew :app:assembleDebug
```

The repo may already have unrelated local changes. Do not revert them unless explicitly asked.

---

## 2026-01 更新：导航、令牌与真机验证

### 主导航（已重构）
- 底部 4 项：首页 / 文件夹 / 曲库 / 成长（`menu/bottom_nav_menu.xml`），设置入口是工具栏右上角齿轮（id 仍是 `more_options_button`）。
- 曲库是二级页：`LibraryFragment` 内部用 `TabLayout` 承载 歌曲 / 专辑 / 艺术家 / 流派 / 歌单。给子页推数据用 `MainActivity.libraryChild(LibraryFragment.Section.X)`。
- 小播放器与底部导航在 ViewPager **之外**，不要再把列表放在会被它们覆盖的位置；首页滚动容器已留 88dp 底部空间给 FAB。
- 曲库 5 个子页必须常驻（`viewPager.offscreenPageLimit = TabPosition.values().size - 1`），否则数据推送会因为懒加载丢页。

### 设计令牌（不要绕过）
- 颜色只用 `values/colors.xml` + `values-night/colors.xml` 的语义令牌；**drawable 和布局里禁止写死 hex**。
- 圆角 `radius_*`、间距 `space_1..space_8` + `screen_gutter`、字号 `text_*` 都在 `values/dimens.xml`。18dp 圆角已废弃。
- 设置行统一用 `@style/SettingsRowStyle` + `view_settings_row.xml` / `view_settings_toggle_row.xml`；空状态统一用 `view_empty_state.xml`。

### 设置页（已重写）
- 结构：状态卡 → 我的曲库（音乐文件夹 / 同步曲库）→ 听歌与成长（定时关闭 / 累计收听）→ 家长守护（家长锁 / 拔耳机暂停 / 记住进度）→ 外观 → 维护（清理失效条目 / 关于）。**不允许再加点了没反应的空壳入口。**
- 「同步曲库」是增量扫描；**禁止恢复 `clearAllSongs()` 式全量重扫**（会级联清空歌单内容）。
- 文件夹管理在 `FolderManageActivity`（添加 / 重命名 / 单文件夹扫描 / 移除 + 撤销）。
- 家长锁：密码是 SHA-256(前缀+pin) 存在 `app_prefs`；加锁时设置页只显示解锁页，内容整体隐藏；连续输错 5 次才允许「忘记密码」清除，防止孩子绕过。

### 真机调试验证链路（重要）
本机连接的 Redmi K20 Pro（Android 10 / MIUI）**禁止 adb 注入输入事件**（`adb shell input`、`sendevent`、`uiautomator runtest` 全部被 MIUI 拦掉），因此加了一个 debug-only 的遥控接收器：

```bash
dop() { adb shell am broadcast -n com.android.musicplayer/.debug.DebugDriverReceiver \
  -a com.android.musicplayer.DEBUG_CMD "$@"; }
dop --es op click --es id nav_library_item        # 按资源 id 点击
dop --es op clicktext --es text "歌曲"             # 按文案点击
dop --es op tap --ei x 300 --ei y 1063            # 坐标点击（弹窗用这个）
dop --es op inputtext --es value 1234             # 往当前 EditText 填内容
dop --es op back / finish                          # 返回 / 结束当前 Activity
dop --es op scroll --es id settings_scroll_container --ei dy 900
dop --es op dump                                   # logcat 打出整棵 View 树
dop --es op theme --es mode light|dark|system
dop --es op sleeptimer --ei minutes 15
dop --es op seed / seedreal / wipe / clearprefs    # 造数据 / 真实文件夹 / 清库 / 清偏好
adb exec-out screencap -p > shot.png               # 截图（正常可用）
```

- 实现在 `app/src/debug/java/.../DebugDriverReceiver.kt`，**只存在于 debug 构建**，release 里没有这个接收器。
- 注意：`am broadcast` 必须带 `-n` 显式组件，否则会被 MIUI 以「后台广播」丢弃。
- 屏幕休眠会打断自动化：先 `adb shell svc power stayon true` 且 `settings put system screen_off_timeout 3600000`。

### 构建环境注意
- `~/.gradle/gradle.properties` 里的本机代理（127.0.0.1:1087）默认没开，会直接卡住依赖解析；已备份为 `gradle.properties.bak-dsh` 并注释掉那 4 行 `systemProp.*proxy*`。
- 出包：`./gradlew :app:assembleRelease`（R8 + 仓库内 keystore 签名，约 5 分钟）；debug 包与 release 签名不同，覆盖安装需先 `adb uninstall`。
