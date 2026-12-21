# 平板测试截图（Pixel C 模拟器，2560×1800，Android 8.1）

- `01`~`06`：修复前基线。
- `10`~`20`：修复后与回归验证截图。

| 文件 | 内容 |
| --- | --- |
| `01_before_home_land.png` | 修复前横屏首页：无侧边导航，内容全宽拉伸 |
| `02_before_library_tabs_clustered.png` | 修复前曲库 Tab 挤在中间 |
| `03_before_cloud_tabs_overlap.png` | 修复前网盘页两个 Tab 挤在一起 |
| `03b_before_cloud_tabs_overlap_zoom.png` | 修复前网盘 Tab 重叠放大 |
| `04_before_player_land.png` | 修复前横屏播放器：进度条/控件铺满整屏 |
| `05_before_queue_fullwidth.png` | 修复前播放队列全屏铺满，当前指示在极右侧 |
| `06_before_rotation_restart.png` | 修复前旋转后重播启动曲目（实测切歌后旋转回到 Baa Baa Black Sheep 00:02） |
| `10_after_home_rail_land.png` | 修复后横屏首页：左侧 NavigationRail + 920dp 限宽居中 + 大字号 |
| `11_after_folders_land.png` | 修复后文件夹列表 |
| `12_after_library_tabs_fill.png` | 修复后曲库 5 个 Tab 等分铺满 |
| `13_after_cloud_tabs_fill.png` | 修复后网盘/离线下载两个 Tab 等分铺满，不重叠 |
| `14_after_growth_land.png` | 修复后成长页：300dp 场景 + 居中内容 |
| `15_after_settings_land.png` | 修复后设置页：680dp 居中线框 |
| `16_after_player_land.png` | 修复后横屏播放器：进度条 700dp / 控件 560dp 居中 |
| `17_after_queue_centered_land.png` | 修复后播放队列 720dp 居中悬浮展开 |
| `18_after_rotation_portrait.png` | 修复后竖屏播放页：旋转后保持当前曲目与播放进度 |
| `19_after_ended_replay_portrait.png` | 修复后播完重播验证（播放结束后重新开始计时） |
| `20_phone_default_layout.png` | 默认手机布局回归（Nexus 5X 模拟器，底部导航保持） |

说明：`20` 为 Android 8.1 手机 AVD 回归；实体手机测试期间断开连接，尚未补拍实体手机回归截图。
