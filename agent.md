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
