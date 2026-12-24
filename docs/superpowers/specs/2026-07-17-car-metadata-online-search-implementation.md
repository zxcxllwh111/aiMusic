# 车机歌曲信息与在线搜索排序 — 实施记录

日期：2026-07-17
设计依据：[2026-07-17-car-metadata-online-search-design.md](specs/2026-07-17-car-metadata-online-search-design.md)

## 已完成改动

### 1. 车机不再显示专辑名（`playback/`）

- `PlaybackViewModel.Song.toMediaItem()`：`setAlbumTitle(null)`、`setDescription(null)`，
  公开给车机/通知栏/锁屏的元数据里不再有专辑；专辑改从私有 extras 里的
  `internalAlbum` 传递（应用内部仍可读到，用于歌词匹配）。
- `mediaTitle()`：删除「脏标题 → 专辑名」的兜底，只保留「有效标题 → `未知歌曲`」。
  这是之前车机把专辑名显示成歌名的直接原因。
- `refreshCurrentMediaMetadata()`：比对条件同步改为看 `internalAlbum`，
  避免专辑字段变化时不刷新。
- `updateCurrentSong()` / `queueSongOf()`：专辑改从 `internalAlbum` 读取
  （不再从 `meta.albumTitle`），保证播放页/队列页显示值和库内一致。
- `CarLyricUpdater`：
  - 歌词匹配用的专辑改从 `internalAlbum` 取；
  - 关闭车载歌词的 `restoreTitle()` 删除专辑兜底，只走
    「原歌名 → 当前 title → `未知歌曲`」。

### 2. 常规界面不再显示专辑名

- `ui/components/SongRow.kt`：列表副标题从「歌手 · 专辑」改为只显示歌手。
- `ui/search/OnlineSearchScreen.kt`：在线结果副标题同样只显示歌手。

专辑仍可在**匹配信息**里查看和修改，未做任何删除：
`ui/meta/MetaMatchScreen.kt`（专辑名输入框、候选专辑）、
`ui/cover/CoverMatchScreen.kt`、`data/repository/MetadataMatchRepository.kt`
（专辑仍参与匹配打分与写库）。

### 3. 在线搜索排序

新增 `ui/search/OnlineSearchSort.kt`：

| 档位 | 行为 |
|---|---|
| `MATCH` 关键字匹配（默认） | 歌名全等 → 前缀 → 包含 → 歌手包含 → 其余；同等级保持音源原始顺序（稳定排序），忽略大小写 |
| `LATEST` 最新发布 | 按 `publishedAtMs` 新→旧；无日期的排最后；同日期保持原顺序 |
| `DEFAULT` 音源默认 | 原样返回，用于还原平台顺序 |

- 排序是纯函数 `sortOnlineResults(items, query, sort)`，**不改动入参**，
  所以切回「音源默认」能准确还原。
- `OnlineSearchUiState` 新增 `submittedQuery`、`sort`，并派生 `visibleResults`
  （lazy，只在状态变化时算一次）。
- `OnlineSearchViewModel`：
  - `search()` 记录已提交的关键字；
  - `setSort()` 只改展示顺序，**不重新发网络请求**，不动 `results`；
  - `loadMore()` 用 `submittedQuery` 分页，改输入框不会让上一轮搜索串页；
    分页守卫也不再被未提交的输入拦下。
- `OnlineSearchScreen`：搜索框下新增排序 chip 一行，列表改用 `visibleResults`；
  结果非空时提示「排序只作用于已加载的结果」，若该音源完全没有发行日期
  则提示「当前音源没有提供发行日期，顺序保持不变」。

### 4. 发行日期来源

`SongCandidate` 新增 `val publishedAtMs: Long? = null`。
解析工具 `data/remote/PublishedTime.kt` 按任意 JSON 接收原始值
（字段类型在音源之间不一致，硬声明成 Long/String 会让整页结果解码失败）：

- 纯数字：≤ 1e11 按秒、否则按毫秒；
- 字符串：`yyyy-MM-dd`、`yyyy/MM/dd`、`yyyy.MM.dd`、`yyyyMMdd`
  及带 `HH:mm:ss` 的变体；
- 解析不出来一律 `null`。

各音源现状：

| 音源 | 发行日期 | 说明 |
|---|---|---|
| 网易云 | ✅ `publishTime` | 已接入 |
| QQ 音乐 | ⚠️ 尝试 `pubtime` | 字段在部分接口不存在，缺失即 null |
| 酷我 | ⚠️ 尝试 `RELEASEDATE` | 解析失败即 null |
| 酷狗 | ❌ 无 | 搜索响应里没有发行时间字段，恒为 null |

因此「最新发布」在酷狗上是稳定但无意义的顺序；界面会在全为 null 时给出提示。
**没有**用当前时间、下载时间或结果下标伪造任何时间。

## 验证情况

- `:app:compileDebugKotlin` 通过。
- `:app:assembleDebug` 通过，产物：
  `app/build/outputs/apk/debug/app-debug.apk`。
- `:app:compileReleaseKotlin` 通过（release 变体代码没问题）。
- `:app:testDebugUnitTest`（既有用例）通过。
- 按你的要求，**没有**新增/保留自动化测试（原先写的排序单测已删除）。

## 与本次改动无关的既有问题

`:app:assembleRelease` 失败在 `validateSigningRelease`：

```
Keystore file '<项目根目录>\app\app\release.keystore' not found
```

`local.properties` 里 `RELEASE_STORE_FILE=app/release.keystore`，
但 `app/build.gradle.kts` 用 `file(it)` 解析时基准是 `app` 模块目录，
于是拼成了 `app/app/release.keystore`；真实文件在 `app/release.keystore`。
这是本地签名配置问题，和本次功能改动无关，我没有擅自修改你的签名配置。
要出 release 包，把该值改成 `release.keystore`（或相对仓库根的路径）即可。

## 尚未验证 / 已知限制

- 未在真实车机上验证 AVRCP 显示，需要安装后重连蓝牙确认。
- 「最新发布」只排已加载的结果，不做跨页全量排序；
  切换音源后需要重新搜索。
- 酷我/QQ 的发行时间字段解析未经真机联网验证——如果字段名或格式与预期不符，
  只会退化成 null（不会报错、不会显示错数据）。

## 自测建议（车机）

1. 关闭车载歌词，播放一首歌：车机应显示歌名，不再是专辑名。
2. 切歌、暂停/继续、断开重连蓝牙后重复确认。
3. 打开车载歌词再关闭：标题应恢复成歌名（而不是专辑名）。
4. 播放页/本地列表/在线结果：副标题只有歌手。
5. 匹配信息页：专辑名仍然可看可改。
6. 在线搜索：三个排序档位切换，切回「音源默认」应与初始顺序一致；
   切换排序不产生新的网络请求。
