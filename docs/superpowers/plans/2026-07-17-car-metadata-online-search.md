# 车机元数据与在线搜索排序实施计划

> **For agentic workers:** 按下列复选步骤逐项执行；当前环境未提供 superpowers 执行子技能，使用本会话工具实施和检查，不假定不可用技能存在。

**Goal:** 移除车机及常规界面的专辑显示，保留匹配信息，并为在线搜索提供稳定的匹配、发布日期和原始顺序排序。

**Architecture:** 专辑继续作为内部数据保留，公开播放元数据与内部匹配数据分离。在线搜索保留音源原始结果，使用独立纯函数派生排序结果，以已提交的查询为准。

**Tech Stack:** Kotlin、Jetpack Compose、Media3、kotlinx.serialization、JUnit、Gradle。

---

## 执行约束

- 先读取目标文件及相关测试再编辑，不进行无关重构。
- 当前目录不是 Git 仓库，因此不创建 worktree、不执行提交、不初始化仓库。
- 不联网探测音源；仅对项目中可证实语义的日期字段做兼容解析。未提供日期的音源保留空日期。

## Task 1：公开播放元数据不携带专辑

**文件：**
- 修改 `app/src/main/java/com/aimusic/player/playback/PlaybackViewModel.kt`
- 修改 `app/src/main/java/com/aimusic/player/playback/CarLyricUpdater.kt`
- 检查 `app/src/main/java/com/aimusic/player/playback/` 下其他播放元数据构建入口
- 新增对应播放元数据回归测试；依照项目现有 JVM Android 测试支持选择纯函数测试或已有测试框架

- [ ] 读取完整构建、刷新、在线试听、歌曲重建及恢复标题路径，列出所有专辑标题回退。
- [ ] 编写回归用例：有效歌名不被专辑替代；未知歌名不回退专辑；内部专辑仍能用于歌词匹配。
- [ ] 执行 `./gradlew.bat :app:testDebugUnitTest`，记录新增用例的预期失败。
- [ ] 所有公开 metadata 使用空 albumTitle；内部 extras 使用统一键保存专辑；歌词和播放状态从内部值重建。
- [ ] 移除专辑兜底标题；保持车载歌词覆盖和恢复逻辑不变。
- [ ] 重跑单元测试；静态搜索确认没有遗留公开专辑写入和标题专辑回退。

## Task 2：常规 UI 隐藏专辑

**文件：**
- 检查并修改 `app/src/main/java/com/aimusic/player/ui/components/SongRow.kt`
- 检查并修改 `app/src/main/java/com/aimusic/player/ui/search/OnlineSearchScreen.kt`
- 检查 `app/src/main/java/com/aimusic/player/ui/player/` 下播放器界面及匹配信息界面

- [ ] 搜索 UI 中所有 album/asDisplayAlbum 展示点并读取上下文。
- [ ] 从常规列表、队列、在线结果及播放器副标题中去掉专辑，避免多余分隔符和空行。
- [ ] 保留匹配候选及匹配详情里的专辑文字、编辑能力和持久化数据。
- [ ] 构建后人工检查各显示点的代码，确认没有删掉底层专辑数据或改动本地曲库排序。

## Task 3：可测试的在线搜索排序

**文件：**
- 修改 `app/src/main/java/com/aimusic/player/data/remote/SongCandidate.kt`
- 新增 `app/src/main/java/com/aimusic/player/ui/search/OnlineSearchSort.kt`
- 新增 `app/src/test/java/com/aimusic/player/ui/search/OnlineSearchSortTest.kt`

- [ ] 新增测试数据：歌名完全等于 query、以前缀开始、包含 query、仅歌手包含、无匹配，各取一个候选并打乱输入。
- [ ] 断言匹配模式返回上述等级顺序，大小写不影响等级，同等级保留输入顺序，空查询保持输入顺序。
- [ ] 增加日期排序测试：新日期在旧日期之前，空日期在最后，同日期保持输入顺序；DEFAULT 返回输入顺序，不修改输入集合。
- [ ] 运行 `./gradlew.bat :app:testDebugUnitTest --tests "*OnlineSearchSortTest"`，确认失败后实现。
- [ ] 候选新增 `val publishedAtMs: Long? = null`，不破坏现有构造调用。
- [ ] 定义枚举 MATCH、LATEST、DEFAULT，标签为“关键字匹配”“最新发布”“音源默认”。
- [ ] 实现纯函数 `sortOnlineResults(items: List<SongCandidate>, query: String, sort: OnlineSearchSort): List<SongCandidate>`，通过稳定 sortedBy 排匹配等级，通过 null 标记及倒序时间排日期，DEFAULT 直接返回原序。
- [ ] 重跑排序测试确认通过。

## Task 4：日期解析与 provider 映射

**文件：**
- 检查 `app/src/main/java/com/aimusic/player/data/remote/{Netease,Qq,Kuwo,Kugou}Provider.kt` 及关联 DTO
- 新增小型日期解析工具及同目录对应测试，只有确实需要共享解析时才抽取

- [ ] 读取四个 provider 和 DTO，区分歌曲发行日期与专辑、接口更新时间，不使用含义不明的时间字段。
- [ ] 对已确认字段添加解析测试：合法日期、空值、非法日期、实际字段所用的时间戳单位；不为未确认格式增加猜测逻辑。
- [ ] 运行日期测试确认失败，随后实现严格日期转换并映射 publishedAtMs；所有异常返回 null，不能影响整页结果。
- [ ] 无确证日期的 provider 保持默认 null，文档注明其最新排序只能将有日期的候选置前，不能声称全站最新。
- [ ] 重跑日期测试及现有 provider 测试。

## Task 5：搜索状态与界面接入

**文件：**
- 修改 `app/src/main/java/com/aimusic/player/ui/search/OnlineSearchViewModel.kt`
- 修改 `app/src/main/java/com/aimusic/player/ui/search/OnlineSearchScreen.kt`

- [ ] 状态新增已提交查询与排序类型，默认 MATCH；保留原始 results，不在原始结果上原地排序。
- [ ] 提供排序后的派生列表；屏幕展示派生列表，但分页 hasMore、去重和请求页号仍依据原始响应。
- [ ] 搜索开始时快照 query/source；loadMore 使用已提交 query，修改输入框不改变上一轮请求参数及排序依据。
- [ ] 搜索和切源继续通过 generation 丢弃旧结果；切排序不发请求、不改变候选身份和下载任务键。
- [ ] 搜索框下增加三个排序选项和“仅排序已加载结果”说明；日期全部缺失时明确提示当前结果无发行日期，仍保留稳定顺序。
- [ ] 检查滚动加载使用当前显示列表的正确索引，不因新控件偏移过早触发分页。
- [ ] 回归：输入未提交、排序切换、切源、加载更多、试听、下载、失败重试。

## Task 6：验收与交付

- [ ] 运行 `./gradlew.bat :app:testDebugUnitTest`，调查所有非零退出。
- [ ] 运行 `./gradlew.bat :app:assembleDebug`，确认 APK 生成。
- [ ] 进行代码审查：无专辑标题回退、无元数据专辑泄漏、日期不伪造、默认顺序可恢复、分页与已提交关键字一致。
- [ ] 同步设计和实施记录，写明通过的测试、未验证部分和日期支持范围。
- [ ] 提供 APK 路径及安装后实车验证步骤：关闭车载歌词、播放、切歌、重连蓝牙；开启再关闭歌词验证标题恢复。明确未进行真实车机验证。
