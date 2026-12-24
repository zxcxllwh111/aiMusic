# 爱音乐 · 优化 TODO

> 给「新开一个对话来做优化」用的清单。
> **动手前先读 `PROJECT-NOTES.md`**（技术栈版本、各音源接口现状、踩坑记录都在那边），这份文档只放「要做什么 + 验收标准」。
>
> 用法：挑一项 → 改代码 → 勾掉这里的复选框 → 把新踩的坑补进 `PROJECT-NOTES.md` 第 6 节。

---

## 0. 开工前 30 秒上下文

**项目**：原生 Android 本地音乐播放器，包名 `com.aimusic.player`，纯本地、无账号。Compose + Media3(1.11) + Room(v2→v3) + DataStore。

**编译 / 装机**

```powershell
cd <项目根目录>
.\gradlew.bat assembleDebug                              # 产物 app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat testDebugUnitTest
& "adb" install -r app\build\outputs\apk\debug\app-debug.apk
```

- `adb` 不在 PATH，用绝对路径 `adb`。
- 手机是 vivo/OriginOS：**首次安装要在手机上点「允许」**，否则报 `INSTALL_FAILED_ABORTED: User rejected permissions`；再执行一次即可。
- `testDebugUnitTest` **第一次跑要下 Robolectric 的 android-all（约 100MB，6 分钟左右）**，之后就 10 秒内；下载源已在 `app/build.gradle.kts` 里指到阿里云镜像（默认 Maven Central 到不了）。

**硬约束（踩过的坑，别再犯）**

- minSdk 26 → SQLite 3.18，**没有窗口函数**（`ROW_NUMBER()` 之类不能用）。分组取前 N 条要在内存里做。
- 给表加列必须配 `@ColumnInfo(defaultValue = ...)` + 手写 `Migration`，且与 `app/schemas/*.json` 一致。Room 当前版本 **v3**。
- 勿升级 core-ktx ≥1.19 / lifecycle ≥2.11 / Room 3.x（要求 compileSdk 37）。
- 深色底上不要用阴影表达层次：用「微亮表面色 / 极细描边 / 更黑的黑」。
- 播放页与歌词页**永远是深色**，不跟随主题。

**目录速查**

| 目录 | 内容 |
|---|---|
| `data/local` | MediaStoreScanner / Song / LocalArtwork（封面解码）/ MediaStoreObserver |
| `data/lyric` | LrcParser |
| `data/remote` | MusicProvider 抽象 + NeteaseProvider / QqProvider / KuwoProvider / KugouProvider；NcmApi(镜像)/NcmOfficialApi(官方)/NcmService(门面)；custom/ 自定义 LX 音源 |
| `data/repository` | Settings / Lyric / Cover / AutoMatch / SongMeta / MetadataMatch / CustomSource / Download / SourceIdStore / TitleOverrideStore / MetadataOverrideStore / PlayHistory / Liked / Backup / DownloadNotifier |
| `data/room` | Entities / MusicDao / MusicDatabase |
| `playback` | PlaybackService / PlayerConnection / PlaybackViewModel（含睡眠定时器）/ CarLyricUpdater / SkipAwarePlayer |
| `ui` | home / category / library / history / liked / download / queue / player / lyric / cover / meta / search / settings / onboarding / components / navigation / theme |

**代价标注**：〔小〕≈半小时内，〔中〕≈1~3 小时，〔大〕≈半天以上。

---

## 1. 建议先做（P0）

- [x] **播放队列（底部抽屉）**〔中〕
  - 做了什么：`ui/queue/QueueSheet.kt`，**从下往上拉起的独立抽屉**（`ModalBottomSheet`，不是整页路由）；从播放页右下角与迷你条右侧拉起；当前播放在高亮；长按行尾手柄拖动排序（Media3 `moveMediaItem`）；点击跳播；清空（二次确认）；整队列「存为分类」（复用 `CategoryViewModel.addSongsToCategories`）。
  - 关键实现：队列**直接读 MediaController**（`PlaybackViewModel.readQueue`，在 `onTimelineChanged` / 切歌时刷新），所以抽屉开着的时候后台自动切歌、顺序变化都能实时反映，不在 ViewModel 里另存一份。抽屉挂在 `AppNavHost` 的 `NavHost` **之外**（`ModalBottomSheet` 是独立窗口），所有入口只是把 `showQueue` 置 true，因此顺手删掉了 `Routes.QUEUE`。
  - 真机上验证到的坑（已修）：手柄的拖拽只 consume 了移动事件、没 consume 抬手，行的 `clickable` 会把抬手当成点击，而那时列表已重排 → 拖完会跳到被拖那行的**新位置**上那首歌。修法是拖拽期间写一个 350ms 点击冷却。
  - 验收：抽屉高度随队列长度伸缩（最多占屏 86%）；拖动后实际播放顺序同步、**且不会误切歌**；拖行时抽屉不会被一起拽下去；退出再进状态一致；空队列有明确空态。

- [x] **列表「正在播放」标识**〔小〕
  - 做了什么：`SongRow` 新增 `nowPlaying`（歌名标红）与 `playing`（波形徽标红/灰）；「全部」列表、分类详情、队列页、最近播放、我喜欢都用它。
  - 关键实现：`ui/components/NowPlaying.kt` 的 `rememberNowPlaying()` 只订阅「当前是哪首歌 + 是否在出声」，**不要直接 collect 整个播放状态**（`positionMs` 每 500ms 变一次会把整个列表带着重组）。
  - 验收：切歌立刻跟随；暂停后波形转灰、歌名保持红。

- [x] **音源自检页**〔中〕
  - 做了什么：设置 → 诊断 → 「音源自检」。对 4 个音源各跑一次「搜索/封面 + 歌词」，再验证自定义音源的「脚本加载 + 解析直链」，显示 ✅/⚠️/❌ + 耗时 + 失败原因，右上角一键复制诊断文本。
  - 备注：酷我歌词取不到标 ⚠️ 而非 ❌（无公开接口属预期）；关键词可改（默认「晴天」）。QQ 的 `client_search_cp` 那次事故就是靠这套请求定位的，现在点一下 5 秒出结论。

---

## 2. 视觉继续打磨（承接已完成的唱片机 / 分类封面网格）

- [x] **唱片机惯性 + 唱头抬起**〔小〕— `PlayerScreen.RotatingDisc`：转速按指数逼近目标值（加速 0.45s 常数、减速 1.6s 常数，暂停时惯性停下）；暂停时唱臂旋转抬高之外，整体再上移 2.5dp。
- [x] **转盘金属圈微染封面主色**〔小〕— 转盘 sweepGradient 向 `rememberAmbientColor` 的结果插值 38%。
- [x] **分类网格卡无障碍语义**〔小〕— `semantics(mergeDescendants = true) { contentDescription = "分类名，N 首" }`；行内的播放按钮与 `⋮` 是独立语义节点，不会被吞。
- [x] **空分类渐变色相优化**〔小〕— 改为按 id 在色相环上按黄金角（137.5°）取色 + `id % 3` 错开明度；只用 id，改名不改色。
- [x] **播放页进页动效**〔小〕— 整机 520ms 淡入 + 0.94→1 缩放；转速从 0 加速到额定 12°/s。
- [x] **唱片高光缓慢扫过**〔小〕— 一道极淡光带 36°/s（10 秒一圈）自转；纹路仍静止。
- [x] **分类详情页头图**〔中〕— 132dp 大封面 + 分类名 + N 首 + 「播放全部 / 随机 / 添加歌曲」；封面复用网格那份拼贴（抽到 `ui/category/CategoryCover.kt`，两处长得一样）。排序模式下不显示头图。
- [ ] **shared element 转场**〔大〕— 网格封面 → 详情头图。**本轮没做**：navigation-compose 2.9 没有内置 shared element 支持，要在 NavHost 外面套 `SharedTransitionLayout` 并自己接管每个路由的 `AnimatedContent` 进出场，属于会动到导航骨架的改动，风险明显大于收益；等有单独的整块时间再单独做，别和功能改动混在一个提交里。
- [x] **清理空目录**〔小〕— 已删除 `ui/comment/`、`ui/mine/`（确认过里面连隐藏文件都没有）。

---

## 3. 功能缺口

- [x] **播放历史 / 最近播放**〔中〕— Room **v3** 新增 `play_history(mediaId, playedAt)`（每首歌只留最后一条，反复播不会撑大表）；切歌时在 `PlaybackViewModel.recordHistory()` 写入（只记本地曲库的歌，在线试听那种负数 id 不记）；「分类」Tab 顶部「最近播放」入口 → `ui/history/RecentScreen.kt`（顶部「继续听」卡片 + 清空历史）；播放页没在播放时给一条「继续听《X》」。
- [x] **「我喜欢的音乐」（红心）**〔中〕— Room v3 新增 `liked_songs(mediaId, likedAt)`。入口三处：播放页顶栏红心、列表行尾红心、「全部」长按多选菜单；`ui/liked/LikedScreen.kt` 负责查看与取消。
- [x] **下载管理页**〔中〕— 设置 → 诊断 → 「下载管理」，也挂在「在线搜索」顶栏与下载完成通知上。进行中（可取消）/ 失败（可重试，任务里存了候选）/ 已完成（可移除记录）三段。状态仍然只活在 `DownloadRepository` 的内存 StateFlow 里（进程存活期间退出页面不丢），**没有做跨进程持久化**。
- [x] **音质选择 UI**〔小〕— 设置 →「自定义音源 → 下载音质」：自动（320k→128k）/ 320k / 128k；选具体档位就只试那一档，不再偷偷降级。
- [x] **睡眠定时器**〔小〕— 播放页左下角定时器入口：播完当前歌 / 15·30·60 分钟后，音量 25 步淡出（约 2.2s）再暂停；开启时按钮上直接显示剩余时间。
- [x] **首启引导**〔小〕— `ui/onboarding/OnboardingScreen.kt`，三步：扫描目录 → 默认音源 → 主题；复用 `SettingsViewModel`，走完或跳过写 `onboarding_done`。初次读取用同步值当初始态，避免老用户每次冷启动闪一下。
- [x] **空态 / 错误态统一组件**〔小〕— `AppComponents.EmptyState`（图标 + 一句话 + 说明 + 一个动作）；曲库空/搜索无结果/搜索失败/分类为空都已切换。**失败和"确实没有"必须给不同文案 + 重试入口。**
- [x] **MiniPlayer 手势**〔小〕— 上滑展开播放页、左右滑切歌（48dp 阈值，松手才判方向；拖动时有 0.28 倍跟手位移做反馈）。
- [x] **下载完成的通知可点**〔小〕— 新增 `DownloadNotifier`（channel `downloads`）；点通知带 `EXTRA_OPEN_DOWNLOADS` 回到 `MainActivity`（singleTask → `onNewIntent`）→ 直接落在下载管理页。
- [x] **候选层记住上次选的音源**〔小〕— 设置新增 `candidate_source`；歌词候选层与匹配封面页手动切过的音源会被记住（空串 = 跟随默认音源），改名不受影响。

---

## 4. 可靠性 / 数据安全

- [x] **匹配结果「锁定」**〔小~中〕— 歌词匹配命中后把「音源 + 音源侧 id」写进 `SourceIdStore`；下次取歌词先用这个 id **直接取**（省掉一次按歌名搜索），失败再回退搜索。匹配封面页还多一个「记住这个匹配结果」开关（默认开）。改名时 `SongMetaRepository` 会清映射，所以改名后仍会重新匹配。
- [x] **失败 ≠ 没有**〔小〕— 歌词接口报错时 `LyricUiState.error` 有值 → 歌词页显示「歌词加载失败 + 原因 + 重试」；候选层搜索失败显示「搜索失败 + 原因 + 重试」；在线搜索失败显示「搜索失败 + 原因 + 重试」。只有真的没有才说「暂无歌词 / 没有搜到结果」。
- [x] **数据导出 / 导入 JSON**〔中〕— 设置 →「备份」：分类（含顺序）、自定义显示名、歌手/专辑覆盖、匹配到的音源 id、设置、我喜欢，导出成一个 JSON（SAF 选位置）。导入是**合并**语义（同 id 覆盖、其余保留），不会清库；封面图片本体不打包（体积大且可重新匹配）。
- [~] **自定义音源换源向导**〔小~中〕— 曾做过：在线搜索页下载失败时多一个「换个音源再试」→ 弹出预置源列表，选一个就换源并立刻重试。**2026-10-22 按用户要求撤掉**：音源地址现在只在设置页维护一个，试听/下载失败只显示原因（重试用行尾的重试图标），不再引导换源。`SourceSwapDialog` / `swapCandidate` 已删。
- [x] **LazyColumn key 冲突闪退**〔小〕— 音源偶尔返回重复 id（同曲多版本共用 id），列表 key 只用 `音源_id` 会抛 `IllegalArgumentException: Key "QQ_0" was already used` 直接闪退（QQ 音源点搜索必现）。修法：`OnlineSearchViewModel` 首屏/翻页按 id 去重、`QqProvider.search` 按 songmid 去重并跳过空/"0"，UI 侧所有候选列表 key 追加行号（在线搜索 / 歌词候选 / 匹配封面 / 修改信息）。
- [x] **直链解析失败给出更明确原因**〔小〕— 解析失败会把「候选自身音源」和「QQ 回退」两次的原因拼在一起返回；无直链时明确提示「可能无版权、只提供试听或该曲目 VIP 限制」；下载下来的字节数远小于「时长×40KB」时沿用「可能只提供试听片段」的提示。

---

## 5. 工程质量

- [ ] **补单测**〔小~中〕— 还缺的：`sortSongs`（排序）+ 分类顺序（`MIN-1` 插入 + 分类详情页那份乐观列表的合并顺序，最近改过、最容易回归）。已有的：`LrcParserTest`、`MetadataMatchTest`（匹配打分）、`SongExtensionsTest`、`DtoSerializationTest`、`EnumFromKeyTest`、`MusicDatabaseMigrationTest`。
- [x] **迁移自测**〔小〕— 落地成 `app/src/test/.../MusicDatabaseMigrationTest.kt`（Robolectric，本地 JVM 跑，不用真机）：按 `app/schemas` 导出的 v1/v2 JSON 造出真实老库 → 用 **Room 本体**打开触发迁移 + `onValidateSchema` 校验 → 断言老数据还在、新表可用、并且「迁移出来的结构」与「全新安装的结构」逐表一致。三个用例：v2→v3、v1→v3 直升、全新安装对照组。
  - **不用 Room 的 `MigrationTestHelper`**：Room 2.8.5 + Robolectric 下它必然抛 `IllegalArgumentException`（驱动只认数据库名、不认绝对路径），改成手造老库反而更贴近真机路径。
  - 配套：`testImplementation` 加 Robolectric 4.17；`testOptions` 里传 `room.schemaLocation` 并把 Robolectric 的下载源指到阿里云镜像（默认 Maven Central 在这台机器不通）。**首次运行要下 android-all，约 6 分钟**，之后 10 秒内。
- [ ] **release 签名密码别再写在 `PROJECT-NOTES.md`**〔小〕— 现在明文写在文档里；挪到 `local.properties` / 环境变量，并轮换一次密码。
- [ ] **大字体 / 横屏 / 折叠屏**〔中〕— 唱片机已按可用高度自适应，但列表行、分类网格、底部控制条没验证过。
- [ ] **刷新 `PROJECT-NOTES.md` 的待办**〔小〕— 其中「歌词点击行 seek」已改成「标记 + 行尾播放按钮」；「深色主题跟随系统」仍未做。

> 第 5 节除「迁移自测」（已按要求单独做完）外**保持不动**。

---

## 6. 已知不做 / 保持现状

- 评论功能已整体移除（含接口、DTO、页面、测试），**别再引回来**。
- 播放页 / 歌词页保持永远深色，不跟随主题切换。
- 酷我歌词接口（需登录态 csrf）、酷狗评论接口（被 WAF 拦）：靠回退其它音源，不硬啃。
- 网易云镜像不稳定属预期，熔断 5 分钟后走官方接口是设计行为。

---

## 7. 每完成一项的收尾约定

1. 勾掉这里的复选框（没做完的保持未勾）。
2. 新踩的坑写进 `PROJECT-NOTES.md` 第 6 节「踩坑记录（改代码前先看）」。
3. 功能有变化就同步 `PROJECT-NOTES.md` 第 5 节「功能清单」。
4. 交付前 `assembleDebug` + `testDebugUnitTest` 都要过，然后 `install -r` 装到手机。
