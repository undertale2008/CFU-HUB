# CFU-HUB 动画与流畅度改造方案

> 调研日期：2027-01-01
> 状态：调研结论与实施方案；2027-01-02 已完成构建与单测，真机效果待用户验证，见 §10。
> 配套文档：`docs/engineering/research-first.md`（研究先行/不重复造轮子的流程与清单）
> 现有设计约束：`docs/design/redesign.md`（尤其 §4“不照搬”）
> 说明：Compose 版本以 `gradle/libs.versions.toml` 和 Gradle 实际解析为准。本文给出的目标版本是“能同时使用 SharedTransitionLayout、LocalOverscrollFactory、MotionScheme 的最小组合”，不是强制直接跳到 NeriPlayer 的 2026.12 版本组合。

> 2027-01-02 实施记录：用户确认“自己看着做”。已按推荐默认推进并完成依赖升级、主 tab 平移、今日入口/服务卡片/学习通课程容器缩放、我的/关于平移式过度滚动；预测性返回保持关闭。Material 3 1.4.0 的 `MotionScheme` 在 Kotlin 侧是 internal，实际改用 Compose 官方缓动并集中到 `CampusMotion`。详见 §10。

## 0. 结论与待拍板事项

### 结论

1. **主 tab 先按 NeriPlayer 手机版行为实现：点击切换时整页水平平移，宽屏才加 0.94→1 缩放和透明度；第一阶段不用 HorizontalPager，不做内容跟随手指横滑。**
2. **容器变换使用官方 `SharedTransitionLayout` + `sharedElement`/`sharedBounds`**，不自己造共享元素。Navigation Compose 2.8.5 已满足官方对 Navigation 2 共享元素的最低要求，当前 Compose 1.7.6 也有这些 API（仍是实验 API，NeriPlayer 同样使用 `@OptIn(ExperimentalSharedTransitionApi::class)`）。建议包一层 `SharedTransitionLayout`，但只对有限页面启用。
3. **当前的整页缩放最可能来自 Compose 1.7 的默认 overscroll 行为**（代码里没有 `OverscrollFactory`/`LocalOverscrollFactory`/`overScrollMode`）。NeriPlayer 的做法是 `LocalOverscrollFactory` + `AdvancedGlassOverscrollFactory`：自定义阻尼 `translationY` 和边缘补背景，不缩放整页。该官方扩展点要到 Compose Foundation 1.8 才有，当前 1.7.6 不能直接用；是否为 OEM 窗口级回弹需真机确认。
4. **最小升级组合是 Compose BOM 2025.09.01（Compose 1.9.2、Material 3 1.4.0）**：它同时具备稳定的 `LocalOverscrollFactory` 和 `MotionScheme`，共享元素也继续可用。Kotlin 2.1.21、AGP 8.9.1、Navigation 2.8.5、Activity 1.10.0 先不动，做一次独立编译验证；如遇 Kotlin metadata/编译器兼容问题，再最小升 Kotlin/AGP，不要直接跳到 NeriPlayer 的 Kotlin 2.5.0/AGP 9.5.3。
5. **NeriPlayer 的完整 `MainTabLayerHost` 不建议整段移植**：它是 889 行的自定义宿主，包含页面保活、预热、预测性返回、玻璃场景等；可以借鉴它的方向、位移、宽屏缩放和点击切换节奏，先用官方 NavHost 过渡实现手机版效果。
6. **“我的/关于”的过度滚动**优先做官方 `OverscrollFactory` 的最小实现（平移+边缘留白），不要“整页缩放”；`PullToRefreshBox` 只在确实需要下拉刷新数据时使用，不是过度滚动的替代品。NeriPlayer 源码没有设置 `overScrollMode`；`overScrollMode=never` 只作为 OEM 窗口级回弹的备选兼容手段。

### 需要用户拍板

1. **四个 tab 是否需要手指左右滑动换页？** 推荐第一阶段只做“点击/底栏选择后的整页平移动画”，不做手指拖动。NeriPlayer 主 tab 本身也不是内容 `HorizontalPager`，页面不跟手；如果要做手指滑动，使用官方 `HorizontalPager` 会改变导航和手势结构，需要单独立项。
2. 是否同意先做依赖升级试验（Compose BOM 2025.09.01）？如果拒绝升级，可以继续做共享元素和主 tab 平移动画，但当前版本做不了官方 `LocalOverscrollFactory`/`MotionScheme`。
3. 是否重新开启预测性返回？当前 `AndroidManifest.xml` 明确 `enableOnBackInvokedCallback="false"`。共享元素的普通进入/返回不需要预测性返回；若要在返回手势拖动时预览共享元素，需要重新开启并回归。
4. 容器变换的范围：建议先覆盖今日顶部三个入口、服务页的部分原生服务卡片、学习通中的课程/通知入口；WebView、扫码、登录、相机等不做。
5. 过度滚动是全局统一，还是先只改“我的/关于”验证？建议先在这两页验证，再全局实施，避免所有滚动容器同时出现新问题。
6. 是否接受 Material 3 1.4.0 更新后组件默认动效/视觉的细微变化。

## 1. 当前基线（调研时）

| 项目 | 现状 |
|---|---|
| Compose BOM | 2024.12.01 → Compose 1.7.6、Material 3 1.3.1 |
| Navigation Compose | 2.8.5 |
| Activity Compose | 1.10.0 |
| Kotlin / AGP | 2.1.21 / 8.9.1；compileSdk 36 |
| 顶层导航 | 单个 `NavHost`，`today`/`timetable`/`services`/`me` 四个主路由；`CampusHubRoot.kt` |
| 页面过渡 | `enterTransition` = `fadeIn(tween(220))`，`exitTransition` = `fadeOut(tween(180))`；所有路由共用 |
| 主 tab 架构 | 路由 go through `openTab`，`popUpTo("today") { saveState = true }` + `restoreState`；没有 pager、没有保活层宿主 |
| 自定义动画/共享元素 | 源码中未发现 `SharedTransition*`、`MotionScheme`、`SharedCoverFlight` 一类实现 |
| Overscroll | 源码中未发现 `OverscrollFactory`、`OverscrollEffect`、`overScrollMode` 使用；`MeScreen`/`AboutScreen` 使用 `CampusPageScaffold` + `LazyColumn` |
| 预测性返回 | `AndroidManifest.xml` 中 `enableOnBackInvokedCallback="false"` |
| Release 优化 | 当前 `app/build.gradle.kts` 已设 `isMinifyEnabled = true`、`isShrinkResources = true`；`proguard-rules.pro` 使用 `-dontobfuscate`，保留测试日志/堆栈可读性。若这是刚开启、尚未完成运行验证，仍应按未验证处理 |
| Baseline Profile | `app/src/main/baseline-prof.txt` 已手动添加应用自身规则；尚无 Macrobenchmark 自动生成的 profile 模块 |
| 测试模式 | 测试模式会写日志/常驻前台服务；测性能时要关闭（或使用单独的诊断开关） |

当前四 tab 切换的“平铺式/滚动”观感来自页面淡入淡出，而不是横向位移。现有 220/180ms 是硬编码值，没有来源；本次改造应替换为有来源的 Motion/过渡参数。

### 1.1 与既有设计约束的关系

`docs/design/redesign.md` §4 把“整页横滑切 tab”列入“不照搬”。本次用户的更新要求是参考 NeriPlayer 的主 tab 切换。建议把两者区分为：

- **不做**：像某些竞品那样把四个 tab 做成整页可拖动横向翻页（手指左右滑动切 tab）。
- **要做**：点击底栏切 tab 时，旧页与新页做方向性整页水平位移；宽屏可加缩放/透明度。

这需要作为一次设计决定更新记录。如果原约束的本意是“连点击后的整页水平动画都不要”，需要用户重新确认；不能在不说明的情况下绕过既有设计决定。

## 2. NeriPlayer 实现核对

以下路径均相对于 `NeriPlayer` 仓库根；只引用路径/符号，不复制实现。

### 2.1 主 tab 切换

| 发现 | 依据 |
|---|---|
| 主 tab 不是 HorizontalPager，而是自定义层宿主 | `app/src/main/java/moe/ouom/neriplayer/ui/navigation/MainTabLayerHost.kt`：`MainTabLayerHost`、`MainTabLayerTransitionController`、`SubcomposeLayout` |
| **手机（动态取 `smallestScreenWidthDp < 600`）只做水平位移** | 同文件 `shouldUseMainTabScaleTransition` 只在 `smallestScreenWidthDp >= 600` 时返回 true；`resolveMainTabLayerSceneTransform` 才产生 scale/alpha |
| 宽屏（>=600dp）额外做 0.94→1 缩放 + 透明度 | 同文件 `MAIN_TAB_HIDDEN_SCALE = 0.94f`；`alpha = 1 - abs(offsetFraction)`；`scale = 0.94 + 0.06 * alpha` |
| 退出页和进入页偏移 = 整页宽度 | 同文件 `resolveMainTabLayerSceneOffsetFraction`；`mainTabSceneOffset` 将 `offsetFraction * width` 作为水平偏移 |
| 约 400ms、标准缓动 | `ui/effect/glass/AdvancedGlassNavigationTransition.kt` 定义总时长 400ms 的 `advancedGlassMainTabTransitionSpec`（文件里还有 70/330 的分段常量）；主 tab 层使用该 400ms spec；缓动 `CubicBezierEasing(0.4f, 0f, 0.2f, 1f)` |
| 页面是保活/预热的 | `MainTabLayerHost` 使用 `SubcomposeLayout`、场景池/预热 effect；切换时主要改变 `graphicsLayer`/offset，不重建页面 |
| 内容不跟随手指横滑 | 主 tab 导航目录中没有 `HorizontalPager` 或横向拖拽；底栏可按住滑动（`CleanFloatingTabBar.kt` + `CleanTabDrag.kt`），但**松手时才 `onSelect`**，内容随后才做页面过渡 |
| 还有其他复杂策略 | 预测性返回、暂停/恢复页面、玻璃场景、底部栏镜头形变等，都超出本次“点击切换”的最小需求 |

补充：`MainTabNavigationMotion.kt` 主要提供主 tab 与详情之间的路由方向/过渡判断；上面表格里主 tab 层的位移、缩放和 400ms 参数主要在 `MainTabLayerHost.kt` 与 `AdvancedGlassNavigationTransition.kt` 中。两者要一起看，但不要把详情页的导航过渡当成主 tab 的点击过渡。

### 2.2 共享元素/容器变换

- `ui/screen/nowplaying/NowPlayingScreen.kt`、`ui/screen/mod/create/ModCreateScreen.kt` 使用 `SharedTransitionLayout`。
- `ui/onboarding/StartupOnboardingScreen.kt` + `StartupOnboardingMotion.kt`：启动引导页使用 `SharedTransitionLayout`，`startupContainerTransform` 采用 `sharedBounds` + `ResizeMode.RemeasureToBounds`，容器立即不透明、内容淡入（约 90ms 进入、约 220ms 退出）；`startupSharedElement` 也使用 `sharedBounds`。
- `ui/animation/SharedCoverFlight.kt`：迷你播放器到播放页的封面飞行是一个**专用的连续位图飞行**（`SharedCoverFlightState`、`sharedCoverSource`/`sharedCoverTarget`、基于窗口坐标的 lerp），不是通用导航共享元素。CFU-HUB 的一次性入口展开不需要照搬这套专用实现。
- 这些文件都带 `@OptIn(ExperimentalSharedTransitionApi::class)`；共享元素在 NeriPlayer 的新版本中仍然是实验 API。

### 2.3 过度滚动、下拉刷新、overScrollMode

| 发现 | 依据 |
|---|---|
| NeriPlayer 用自定义 Compose overscroll | `activity/MainActivity.kt` 的 `setNeriContent` 中 `LocalOverscrollFactory provides AdvancedGlassOverscrollFactory` |
| 只做阻尼平移，不缩放整屏 | `ui/effect/glass/AdvancedGlassOverscroll.kt`：`AdvancedGlassOverscrollFactory` 创建 `AdvancedGlassOverscrollEffect`；节点在 `MeasureScope` 中通过 `placeWithLayer { translationY = ... }` 放置；没有对内容做 scale |
| 顶部留白由边缘填充实现 | 同文件 `drawAdvancedGlassOverscrollBackdrop`、`resolveAdvancedGlassOverscrollEdgeFill`；在手势偏移后画出背景色补上顶部空隙 |
| 场景可能临时切回父级 factory | `ui/effect/glass/AdvancedGlassHost.kt` 根据 `disableStretchOverscroll`/`sessionController.isEnabled` 选择 `AdvancedGlassOverscrollFactory` 或 `LocalOverscrollFactory.current` |
| **NeriPlayer 没有设置 overScrollMode** | 对全仓源码检索 `overScrollMode`、`OVER_SCROLL_NEVER` 无命中；没有 Android View 层的关闭逻辑 |
| PullToRefresh 是另一套东西 | `ui/component/control/PullToRefresh.kt` 包装 Material 3 `pullToRefresh`/`PullToRefreshState`；clean 风格用 `graphicsLayer.translationY` 让页面跟手移动，并叠一个圆环；各列表页使用 `moe.ouom.neriplayer.ui.component.control.PullToRefreshBox` 或 Material 3 API。它与 scroll 边界 overscroll 不是同一个效果 |
| 另一个项目处理过 OEM 窗口级回弹 | `greatgiki/NiuNiuAccounting` PR #17 描述了“整页会顺着方向挪一下再弹回”，并在 View 层限制 overScrollMode；这不是 NeriPlayer 的实现，但可作为 HyperOS 兼容参考 |

因此，**“参考 NeriPlayer”在 overscroll 上应指：官方 Compose overscroll 扩展点 + 自定义平移/留白效果，而不是 `overScrollMode`。** `overScrollMode` 是遇到 OEM 窗口级回弹时的兼容备选。

### 2.4 动效参数和构建

- `ui/theme/NeriDesign.kt` 的 `NeriMotion`：强调曲线使用 Material 经典 emphasized 值（如 `(0.2, 0, 0, 1)`、`(0.05, 0.7, 0.1, 1)` 等）；另定义了 `SmoothDamping = 0.88f`、`SmoothStiffness = 380f` 等弹簧参数和更小的 Float 停止阈值。它不是 Material 3 的新 `MotionScheme`；NeriPlayer 源码中也没有使用 `MotionScheme`。
- NeriPlayer 使用较新的构建组合：Compose BOM 2026.12.00、Navigation 2.10.2、Activity 1.13.1、Kotlin 2.5.0、AGP 9.5.3；release `isMinifyEnabled`/`isShrinkResources` 为 true，有 baseline profile 模块和多份生成 profile。
- 因此不能把“照 NeriPlayer 的全部依赖版本”当作完成标准；本项目的升级目标应围绕需要的能力选最小组合。

## 3. 依赖升级方案（重点）

### 3.1 能力与版本

| 能力 | 最低版本（官方） | 当前 CFU-HUB | 结论 |
|---|---|---|---|
| `SharedTransitionLayout` / `sharedElement` / `sharedBounds` | Compose 1.7.0 起（实验 API） | Compose 1.7.6 已有 | **不需要为它单独升级**；Nav 2.8.5 已支持入口；仍需 `@OptIn`/验证 API 变化 |
| `OverscrollFactory` / `LocalOverscrollFactory` | Compose Foundation 1.8.0-alpha05 | Foundation 1.7.6 没有 | 必须升级 Compose 到 1.8+ |
| `MotionScheme` / `MaterialTheme.motionScheme` | Material 3 1.4.0（1.4.0-alpha 系列已引入） | Material 3 1.3.1 没有 | 必须升级 Material 3 到 1.4.0+ |
| Navigation 2 + 共享元素 | Navigation Compose 2.8.0+（官方文档；预测性返回共享预览也要求 2.8+） | 2.8.5 满足 | 可先不升级 |

因此：

- 只想做共享元素或主 tab 平移：**当前版本已经可以开始**（共享元素是实验 API）。
- 要同时使用 `LocalOverscrollFactory` 和 `MotionScheme`：**必须升级 Compose BOM**。`MotionScheme` 随 Material 3 1.4.0 发布，而 `LocalOverscrollFactory` 从 Foundation 1.8 才有。

### 3.2 目标组合

**推荐先做的最小升级：**

| 组件 | 当前 | 目标最小 |
|---|---|---|
| Compose BOM | 2024.12.01（1.7.6 / M3 1.3.1） | **2025.09.01**（Compose 1.9.2 / Material 3 1.4.0） |
| Compose Foundation / UI / Animation | 1.7.6 | 由 BOM 管理，约 1.9.2 |
| Material 3 | 1.3.1 | 1.4.0 |
| Kotlin / Compose Compiler | 2.1.21 | **先保持 2.1.21** |
| AGP | 8.9.1 | **先保持 8.9.1** |
| compileSdk | 36 | 保持 36 |
| Navigation Compose | 2.8.5 | **可先保持**；如果与 Compose 1.9.2 不兼容或需要更新版共享/预测性返回行为，再升 2.9.0+ |
| Activity Compose | 1.10.0 | **可先保持**；如需新版预测性返回行为再升 1.11.0+ |

说明：

- Compose BOM 2025.09.01 映射到 Compose 1.9.2 + Material 3 1.4.0；Material 3 1.4.0 是官方在 2025-09-24 发布的稳定版本，1.9.2 是其同期 Compose 补丁版本。升级后以 `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` 的实际解析为准。
- NeriPlayer 当前用 2026.12.00 / Navigation 2.10.2 / Activity 1.13.1 / Kotlin 2.5.0 / AGP 9.5.3。这远大于本次三个 API 的最低要求；直接追平会把 Kotlin/AGP/R8/Lint/API 变更混入动画项目，风险不成比例。
- `MotionScheme` 的引入会改变 Material 3 组件的默认动效；Material 3 1.4.0 也不再默认向 `material-icons-core` 传递依赖。后者已检查：本项目多个模块都显式依赖 `androidx.compose.material:material-icons-core`，升级时保留这些显式依赖即可。

### 3.3 Kotlin / AGP / 其它兼容要求与风险

- **Kotlin 最低要求**：官方 Compose-Kotlin 兼容页的现行规则是使用 Compose Compiler Gradle 插件时需要 Kotlin 2.0+；Compose 1.9 的发布说明也写了“用 Kotlin 2.0 发布的项目需要 KGP 2.0.0 或更高”。Compose Compiler 插件的版本必须与 Kotlin 插件版本一致。当前 Kotlin 2.1.21 满足下限，**建议先直接验证，不要无理由升 Kotlin**。
- **AGP**：当前 AGP 8.9.1 已支持 compileSdk 36；本次组合没有“必须 AGP 9.5.3”的依据。升级 Compose 后先保持 AGP 8.9.1。
- **如果编译报 Kotlin metadata / Compose compiler / AAR metadata 错误**：按顺序升级 Kotlin 与 `org.jetbrains.kotlin.plugin.compose` 到最小可用版本，再升级到与该 Kotlin 匹配的 AGP；每次只动一组，重新编译 release、lint 和单测。不要把升级失败当作“必须上 NeriPlayer 版本”的理由。
- **Navigation 2.8.5 与 Compose 1.9.2**：官方要求共享元素需 Navigation 2.8+；当前满足。若升级后出现运行时/编译兼容问题，再升到 2.9.0+；2.10.2 是 NeriPlayer 的当前版本，可作为后续目标。
- **Activity 1.10.0**：不是三个目标 API 的前提。当前 manifest 还关闭预测性返回；如果后续要重新启用预测性返回预览，再评估 1.11+。
- **Material 3 1.4.0 的行为变化**：组件默认使用 `MotionScheme`；默认动效、旋转、容器变换、涟漪等可能出现观感差异。需要逐屏回归，特别是 4 个 tab、按钮、底部 sheet、课表网格、测试模式页面。
- **SharedTransition 仍是实验 API**：即使升级后也不能当作稳定 ABI；必须用 `@OptIn(ExperimentalSharedTransitionApi::class)`，升级 Compose 时要重新编译并回归共享元素页面。
- **R8 / 资源裁剪**：仓库当前已经开启 `isMinifyEnabled`/`isShrinkResources`（`-dontobfuscate`）。升级 Compose/Material 3 后必须跑 release，重点验证 kotlinx.serialization、Room、Koin 和测试日志栈，并检查 R8 是否改变 baseline profile 的合并/映射。不要把 release 失败归咎于动画代码。
- **Baseline Profile**：当前是手写宽泛规则；升级依赖和加入新动画后应重新生成并验证 APK 内 profile（原先覆盖的应用方法可能变化）。官方推荐用 `BaselineProfileRule` 在非混淆的 profile 变体上采集，NeriPlayer 使用 `nonMinifiedRelease`/`benchmarkRelease` 变体。
- **APK 大小/编译时间**：Material 3 1.4.0/Compose 1.9.2 会带来体积和构建时间变化；用 release 的 `FrameTimingMetric` 与 APK 体积记录。
- **预测性返回**：当前 manifest 关闭。普通共享元素可用；要“按住返回手势时预览”则必须重新开启并回归。开启与关闭是产品决定，不应在动画改动中悄悄改变。

### 3.4 最小升级路径（独立提交）

1. **冻结基线**：记录当前 release 的启动、tab 切换、今日入口、服务滚动、关于页 overscroll 的帧数据和 APK 大小；确认当前 R8、baseline profile 和单测通过。
2. **只改 BOM**：`composeBom` 从 `2024.12.01` 到 `2025.09.01`；其他依赖不动。检查 Gradle 解析出的 Compose 1.9.2、Material 3 1.4.0，以及是否仍有 `material-icons-core` 依赖。
3. **编译验证**：`:app:assembleDebug`、`:app:assembleRelease`、`:app:lintDebug`、现有单测。覆盖测试模式、缓存、天猫 Cookie 修复、课表、Koin 注入。
4. **按错误升级工具链**：只有出现 Kotlin/AGP/AAR 兼容错误时，再升 Kotlin+Compose 编译器，随后按兼容性升 AGP；记录具体错误和最低修复版本。
5. **可选升级**：确认主链路稳定后，再考虑 Navigation 2.9.0+、Activity 1.11.0+；NeriPlayer 的 2026.12 组合留到后续现代化时评估。
6. **再做动画**：升级 PR 通过后再改 tab/共享元素/overscroll。不要把“依赖升级 + 动画重做”塞进同一个可回滚单位。

升级试验的回滚点就是 BOM 一行；若编译/运行问题无法在可控时间解决，保留当前版本，先把共享元素和主 tab 平移做完，overscroll/MotionScheme 推迟到升级成功之后。

## 4. 主 tab 切换方案

### 4.1 选项

| 方案 | 结果 | 代价/风险 | 建议 |
|---|---|---|---|
| 当前 NavHost + 自定义顶层过渡 | 点击切换时整页水平平移；宽屏加缩放/淡入；保持现有路由/状态/返回 | 页面仍经过 NavHost 组合/销毁/状态恢复，不是 NeriPlayer 的保活层；需要按顶层 route 定制过渡 | **第一阶段选择** |
| 官方 HorizontalPager 包住四个页面 | 手指跟手滑动；点击也可用 | 需要重构顶层导航为 pager/每页导航状态，处理详情路由、底栏、返回栈、横滑与页面内横向手势冲突；与 NeriPlayer 行为不同 | 仅在用户明确要求“手指左右滑动换页”时考虑 |
| 仿 MainTabLayerHost 的自定义层宿主 | 页面保活、缩放/透明度、预测返回等最接近 NeriPlayer | 自研大段导航/生命周期/预热逻辑；NeriPlayer 还依赖 NavigationEvent、Compose 2026 API；维护成本高 | 不建议整段移植；如果第一阶段测量证明 NavHost 仍不够流畅，再单独评估 |
| Navigation 3 `NavDisplay`/scenes | 新导航模型、场景级共享元素等 | 需要迁移整个导航架构；当前项目没有此基础 | 本阶段不迁移 |

### 4.2 落地方式

- 保持单个 `NavHost`，只对 **top-level 路由之间** 的方向性切换定制过渡；二级页面的进出仍走各自规则（后续容器变换页面单独处理）。
- 由路由顺序（今日 → 课表 → 服务 → 我的）决定方向。进入页从右侧滑入、离开页向左滑出；反向切换反过来。宽屏（`smallestScreenWidthDp >= 600`）可以再叠加 `0.94→1` 缩放和透明度，手机只做平移，保持 NeriPlayer 的实际行为。
- 使用 Motion/过渡规范，而不是继续写页面级魔数。目标版本下优先从 `MotionScheme`/官方 spatial spec 取参数；当前版本下使用官方 Compose 缓动/弹簧，并在统一文件注明引用来源。NeriPlayer 的 400ms 与 (0.4,0,0.2,1) 可以作为参考基线，不要散落到各页面。
- 切换方向需要处理 `openTab` 里的 `popUpTo("today")`/`saveState`/`restoreState` 和重复点击当前 tab。状态恢复/不同 tab 之间有嵌套栈时，不能只看 `initialState.route` 和 `targetState.route` 的顺序，必须像 NeriPlayer 那样按主 tab 集合判断，并覆盖返回/预测性返回的路径。
- 第一阶段不做底栏按住拖动，也不做内容横滑；底栏继续是点击选择。后续可以把 NeriPlayer 的底栏拖动作为独立产品项（它松手才切换，不是内容跟手）。
- 保活/预热不作为第一阶段目标：NavHost 已有状态恢复，加上缓存、baseline profile/R8 后先测。若切换仍明显重建/卡顿，再评估自定义层宿主或 pager。

### 4.3 验收

- 依次点击 4 个 tab、来回切、快速连点、从二级页返回后切 tab、点击当前 tab、返回手势，方向与页面内容一致。
- 手机（当前设备 sw≈384dp）只平移，宽屏（>=600dp）才出现缩放/透明度。
- 页面内滚动位置/输入焦点/对话框等状态恢复正确；切换时不出现双底栏、重复页或白屏。
- 和现有 220/180ms 淡入淡出做 release 对比；记录 `FrameTimingMetric`，不能只看“动画看起来更酷”。

## 5. 共享元素与容器变换

### 5.1 官方能力与当前版本

- 官方文档明确：Navigation 2 下，需要先把 `NavHost` 包在 `SharedTransitionLayout` 中，再把 `SharedTransitionScope` 传给各页面的 composable；`composable` 内容自带的 `AnimatedContentScope` 可作为 `animatedVisibilityScope` 参数。
- `sharedElement` 用于视觉上相同的内容（如图片、图标）；`sharedBounds` 用于视觉不同但共享容器/边界的内容（卡片→全屏、图标→页面容器）。容器变换优先用 `sharedBounds`，并可配合 `ResizeMode.RemeasureToBounds`、`OverlayClip` 控制裁剪层叠。
- 官方限制：
  - **不支持 View 与 Compose 互操作**：`AndroidView` 包裹的 WebView、CameraX 预览、地图、原生视图不要使用共享元素。
  - `ContentScale` 不会自动动画；形状裁剪没有自动的 shape morph；这些情况使用 `sharedBounds`/`animateEnterExit` 或占位处理。
  - 共享元素期间要处理 overlay/clipping 和 z-index；来源被 LazyColumn 裁剪时要特别注意。
- 当前 Compose 1.7.6 已有这些 API，Navigation 2.8.5 满足入口要求。升级到 1.9.2 后仍需 `@OptIn`；NeriPlayer 也仍在用该 opt-in。
- 当前 manifest 关闭预测性返回：普通进入/返回共享元素可做；返回手势的实时预览需要重新开启 `enableOnBackInvokedCallback` 并回归。
- Navigation 3 官方文档已支持场景/共享元素，但它是新的导航模型（`NavDisplay`、场景等），与当前 Navigation 2 的 NavHost/路由结构不同；本阶段不迁移，只把 Navigation 2 的官方共享元素路径做稳。

### 5.2 实现建议（CFU-HUB）

1. 在根 `NavHost` 外包一层 `SharedTransitionLayout`；把 `SharedTransitionScope` 传给需要的页面。若只有少数页面需要，避免把整个 App 的所有节点都纳入共享匹配范围。
2. 从 `composable` 的 `AnimatedContentScope` 传 `animatedVisibilityScope`；源卡片与目标页面使用同一个 `rememberSharedContentState(key = ...)`。
3. 今日顶部三个入口（`TodayScreen.kt` 的 `CodeEntryRow`/`CodeEntry`，服务 id 为 `wanxiao`、`quzhi`、`tmall`）：
   - 入口卡片/图标作为源（`sharedBounds` 容器；图标可用 `sharedElement` 或渐变）；
   - 校园码/洗澡码在已登录时进入 `code/wanxiao`、`code/quzhi` 码页；未登录时进入服务登录页。饮水机入口进入 `tmall` 服务页，而不是码页。因此目标按实际分支匹配；
   - 目标页面有对应容器；动态二维码本身只淡入/轻缩放，不对二维码做大幅缩放和模糊；
   - 不同目标需要不同 key；没有对应源/目标时退回普通淡入/滑动。
4. 服务页的原生服务页面：只有源 tile 和目标页面有稳定的同一服务锚点时才做；`ServiceTarget.Web`、扫码、相机、权限页不参与。
5. 学习通二级界面：课程卡片→课程详情、通知→详情这类有稳定对象的页面可以先试点；登录、上传、晚点名定位/相机、WebView、签到等不参与。不要给每个二级页都加缩放。
6. 用 `SharedTransitionScope.isTransitionActive`/保持 key 生命周期避免重复匹配；目标内容尚未加载时不要从空页面开始放大，至少要有容器占位。

### 5.3 页面取舍原则

**适合：**

- 源和目标都存在、点击时源一定在屏幕上（不能靠滚动后可能已被回收的 item）。
- 两端有唯一、稳定的对象 ID（服务 ID、课程 ID、通知 ID），且用户能预期“这就是刚才那个东西”。
- 有清晰的主容器或主图；目标不是马上要输入/扫描/支付的页面。
- 返回时也能找到同样的源元素。
- 页面使用 Compose UI（不是 AndroidView），且目标页有占位或很快能出现。

**不适合：**

- WebView、CameraX 扫码/取景、系统权限/选择器、任何 `AndroidView` 内容。
- 目标页来源不唯一或可能多个（同一服务从首页、服务页、通知进入）且无法给每个来源唯一 key。
- 来源会被滚动裁剪、来源数据是懒加载/会刷新、目标内容首帧为空。
- 登录/表单/设置/搜索/错误状态页：没有连续对象，普通淡入或垂直滑动更清楚。
- 动态安全码的全屏 QR：可以变换容器，但不建议让 QR 主体参与大幅缩放。
- 用户需要立即操作的相机/上传/确认页；缩放会延迟可操作性。

**降级：** 无来源、来源滚出屏幕、进程重建、深链进入、WebView/扫码 → 使用普通进入过渡，不强行匹配。

### 5.4 动效参数

- 共享元素边界/容器变换使用 `boundsTransform` + 官方 MotionScheme/spring 参数；NeriPlayer 的 `StartupOnboardingMotion` 可以作为“`sharedBounds` + `RemeasureToBounds` + 内容淡入”的参考（约 90ms 内容淡入、约 220ms 退出）。
- 容器先稳定出现、内容再淡入，通常比整页放大更容易读；NeriPlayer 的 `startupContainerTransform` 就是这种思路。
- 不要给所有共享元素都用同一条 400ms 曲线；容器变换和点击 tab 是不同语义，按 Material 3 的 spatial/effects 分类选择。

## 6. 过度滚动

### 6.1 现在的行为与原因

- CFU-HUB 当前源码没有自定义 overscroll；`MeScreen`/`AboutScreen` 的 `LazyColumn` 使用 Compose 1.7.6 默认平台 overscroll。
- Android 12+ 的 Compose 默认 overscroll 会对滚动内容做拉伸/缩放；它作用在整页滚动容器上时，就会被看成“整个界面在缩放”。这最符合用户描述，但最终需真机对比确认。
- 如果实际是整个 Activity/窗口随手指移动，则可能是 OEM（HyperOS 等）窗口级回弹，需要另外的 View 层兼容处理；不要把两种现象混为一谈。

### 6.2 NeriPlayer 的参考实现

- 入口：`MainActivity` 在根 `setContent` 提供 `LocalOverscrollFactory = AdvancedGlassOverscrollFactory`。
- 效果：`AdvancedGlassOverscrollEffect` 在 `OverscrollEffect.applyToScroll` 中消费用户拖拽；根据阻尼/最大偏移计算 `offsetY`；`AdvancedGlassOverscrollNode` 通过 `placeWithLayer { translationY = ... }` 移动整块滚动内容；顶部空隙由 `drawAdvancedGlassOverscrollBackdrop` 画背景色填充，**没有对页面内容做缩放**。
- 场景控制：`AdvancedGlassHost` 根据高级玻璃状态在自定义 factory 和父级 `LocalOverscrollFactory` 之间切换；本项目不必引入玻璃模糊/背景图即可使用相同思路。
- `NeriPlayer` 全仓不设置 Android View 的 `overScrollMode`；不要误以为 `overScrollMode` 是它的 overscroll 方案。
- `PullToRefresh.kt` 是刷新交互的样式包装，不是 overscroll。Me/About 没有刷新需求，不应为了这个观感引入 `PullToRefreshBox`。

### 6.3 升级代价和实现方式

- **必须升级**：`LocalOverscrollFactory` 需要 Compose Foundation 1.8+；目标 BOM 2025.09.01 已包含。当前 1.7.6 无法直接使用这个扩展点。
- **实现成本**：最小实现需要掌握 `OverscrollFactory`/`OverscrollEffect`、`Modifier.Node` 的测量/放置、嵌套滚动与回弹动画；NeriPlayer 的实现约 400 行并包含玻璃背景同步。如果只需要“不平移/不缩放整页，而是内容被阻尼推开 + 顶部补背景”，可以做一个更小的版本，不移植玻璃/阴影/高级模糊。
- **建议顺序**：
  1. 升级 BOM 后，先在 `Me`/`About` 两页的根滚动容器上试验自定义 overscroll（或局部 `LocalOverscrollFactory` 覆盖），确认行为；
  2. 确认后再扩展到全局（或至少所有 `CampusPageScaffold` 的滚动页）。全局一致性更好，但回归面更大；
  3. 自定义效果只负责平移/留白/回弹；不要影响正常滚动、嵌套横向手势、弹窗和 BottomSheet。
- **风格**：CFU-HUB 有经典/玻璃两套视觉风格。先用中性边缘填充与平移；是否加玻璃/模糊是后续视觉决策，不应成为首次实现的前提。
- **测试**：快速甩动、慢拖、边界处反向拖动、松手回弹、滚动中切换 tab、深链进入、列表长短不同、嵌套滚动、有无测试模式日志下都测。

### 6.4 替代方案

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| 保留默认 stretch | 零改动、跟随系统 | 正是用户不喜欢的“整页缩放”观感 | 不采纳 |
| `LocalOverscrollFactory provides null` | 一行禁用、无回弹 | 没有留白/拉伸，体验变成硬边界；只适合临时关闭 | 临时兜底，不是目标 |
| 最小自定义 `OverscrollFactory` | 直接控制位移/留白；不缩放；仍走官方 API | 需要升级 Compose；实现/测试成本 | **推荐** |
| 完整移植 NeriPlayer `AdvancedGlassOverscroll` | 已实现的成熟效果 | 依赖玻璃/背景基础设施，代码量大，可能带入不需要的风格 | 仅借鉴，不直接搬 |
| `overScrollMode = NEVER` | 可抑制 OEM 窗口级整页位移 | 不改变 Compose 内部的 stretch；需要确认不会影响自定义 overscroll；NeriPlayer 没这么做 | 仅 OEM 回弹的兼容备选 |
| PullToRefresh | 有刷新反馈和官方组件 | 语义不同；Me/About 无刷新需求 | 只在新增刷新功能时用 |

### 6.5 `overScrollMode` 的具体定位

- NeriPlayer：无。
- 当前 CFU-HUB：无。
- 如果你观察到的是**整个窗口/Activity** 移动，而不是 LazyColumn 内容缩放，按 NiuNiuAccounting PR #17 的思路在 Android View 层处理 decor/content/AndroidComposeView 的 `overScrollMode`（`OVER_SCROLL_NEVER`）作为兼容措施；但在有自定义 Compose overscroll 后要确认不会把 Compose 自身的 overscroll 一并关掉，必须真机验证。
- 因为当前 manifest/theme 没有设置这条，所以“整页缩放”更可能是 Compose 默认 overscroll；先用版本升级 + 自定义 factory 解决。

## 7. 动效参数与 MotionScheme

- **不要继续使用页面级 220/180ms 魔法值。** 当前 `CampusHubRoot` 的淡入淡出只是临时节奏；新方案统一来源。
- 升级到 Material 3 1.4.0 后，使用 `MaterialTheme.motionScheme`/`MotionScheme.standard()`/`expressive()` 作为组件和自定义动画的 token 来源；标准工具界面可使用 standard，英雄式容器变换可考虑 expressive，但应以实际测量/设计确认为准。
- 升级前（如果先做共享元素/主 tab）：使用 Compose 官方 `spring`/`FastOutSlowInEasing`，把参数集中在一处并写明引用。不要为每个页面写新的 `CubicBezierEasing`。
- NeriPlayer 的 `NeriMotion` 是参考：它的 emphasized 曲线值来自 Material，另有自己的弹簧阻尼/刚度。借用数值时请注明 NeriPlayer 和 GPL-3.0；不要把它描述成 Material 3 官方新方案。
- 共享元素的 `boundsTransform`、主 tab 转场、overscroll 回弹是三个不同场景，使用不同语义的 spec，不要一个时长/曲线套所有。
- 动效验收包含：正常进入/返回、快速连点、取消、预测性返回（如开启）、无障碍/减少动画、120Hz 真机和低端设备。

## 8. 性能验证

### 8.1 当前已具备和还缺的

- 已有：release R8 + `isShrinkResources`（当前 `-dontobfuscate`）、应用自身的 baseline profile 手写规则、测试模式日志。
- 缺少/需补：Baseline Profile 自动生成、Macrobenchmark/JankStats 的用户路径基线、动画改动前后的同条件数据。
- 注意：测试模式会常驻前台服务并写日志；测性能时关闭。debug 构建的 JIT/未优化结果不能代表 release。

### 8.2 R8 和 baseline profile

- R8 继续启用；`-dontobfuscate` 是当前为了测试日志/堆栈可读性的决定。升级 Compose 后验证反射和序列化规则，并保留 release 崩溃验证。
- 当前手写 `app/src/main/baseline-prof.txt` 是过渡方案；按官方建议用 Macrobenchmark + `BaselineProfileRule` 在非混淆的 profile 构建变体上生成。NeriPlayer 的 `nonMinifiedRelease`/`benchmarkRelease` 和 `baselineprofile` 子模块可以作为工程组织参考。
- 每次换 Compose/Material 3 版本或大改页面后，重新打包/检查 APK 内的 `assets/dexopt/baseline.prof`，不要只检查中间文本文件。

### 8.3 测量计划

- 使用 release（R8+shrink+baseline profile）、同一台手机（特别是用户当前的 120Hz 设备）、同一数据状态。
- Macrobenchmark：
  - 冷启动/温启动；
  - 四个 tab 的点击切换（正反方向、从每个 tab 出发）；
  - 今日顶部三个入口打开/返回；
  - 服务页滚动；
  - 关于页快速拖到顶再拉。
- 指标：`FrameTimingMetric`（尤其是 p90/p95 frame overrun、掉帧）与启动时间；在测试模式关闭时采集。
- JankStats：在测试模式的诊断路径里挂 UI 状态标签（tab/route/滑动/过渡），用于定位慢帧；不要在性能计时时同时写大量日志。
- 回归标准：先记录改动前基线，再比较；至少不能出现用户路径上的新的长帧，再争取显著降低原问题。

### 8.4 不建议的做法

- 用 debug 构建的 JIT 编译日志判断 release 流畅度。
- 只测启动时间，不测 tab/入口/滚动/overscroll。
- 为追 NeriPlayer 版本号引入整套 Kotlin/AGP/Compose 升级，却不同时看 R8、baseline profile 和回归测试。
- 只看模拟器；当前模拟器与真机的性能/系统 overscroll 可能不同。

## 9. 针对 CFU-HUB 的具体落地顺序

### 阶段 0：基线与决定

- 用户确认：是否手指滑动换页；是否同意先升级 BOM；是否重新开启预测性返回；容器变换范围；overscroll 范围/风格。
- 记录当前 release 性能基线；确认当前 R8、baseline profile、测试模式、页面测试状态。

### 阶段 1：依赖升级试验（单独提交）

- 只把 Compose BOM 改到 2025.09.01；先保持 Kotlin 2.1.21、AGP 8.9.1、Navigation 2.8.5、Activity 1.10.0。
- 解析版本、编译 debug/release、lint、单测；如遇兼容错误，最小升 Kotlin/AGP，记录具体原因。
- 验收：版本解析符合预期；release 可安装；测试模式/缓存/天猫/课表等关键路径无回归。

### 阶段 2：Motion 基础 + 主 tab

- 建立统一 motion token（优先 `MotionScheme` 或官方 spring/easing 引用），替换 `CampusHubRoot` 的 220/180ms 页面级淡入淡出。
- 实现点击触发的主 tab 水平位移；手机仅平移，宽屏加缩放/透明；不引入 HorizontalPager/内容横滑。
- 验收：四 tab 方向、状态恢复、快速点击、返回；帧指标。

### 阶段 3：容器变换（有限范围）

- 先把 `NavHost` 包进 `SharedTransitionLayout`，只接通今日三个入口与少量原生服务页面；其余页面保持原有过渡。
- 如果共享元素在滚动列表/多来源/登录跳转/AndroidView 页面上无法稳定匹配，按 5.3 的原则降级，不要扩大范围。
- 验收：打开/返回路径、深链、来源滚出屏幕、状态恢复；性能指标。

### 阶段 4：Overscroll

- 先实现最小 `OverscrollFactory`（平移 + 边缘填充，不缩放），在 Me/About 的根滚动容器验证；再评估全局统一。
- 如有 OEM 窗口级位移，再做 `overScrollMode` 的兼容试验；不要把它当作主方案。
- 验收：拖拽/松手/反向/嵌套滚动；不能影响列表正常滚动和手势。

### 阶段 5：工具与后续

- 接入 Baseline Profile 生成、Macrobenchmark/JankStats；按数据决定是否继续优化。
- 可选后续：Navigation 2.9+/Activity 1.11+；Bottom bar 拖动；真正的 HorizontalPager；保活层宿主；Navigation 3 评估。每一项都需要独立的产品/性能决定。
- 完成后把实测结果补回本文件（日期、版本、设备、指标），让下一次改造有基线。

## 10. 需要拍板的点（汇总）

| 编号 | 问题 | 建议/影响 |
|---|---|---|
| D1 | 四 tab 是否支持手指左右滑动换页？ | 建议第一阶段不做；点击平移已满足参考效果。做手指滑动需 HorizontalPager/导航重构，与现有 design doc 的“不照搬整页横滑切 tab”也要对齐 |
| D2 | 是否同意先升级 Compose BOM 2025.09.01？ | 这是 `LocalOverscrollFactory` 和 `MotionScheme` 的前提；先只升级 BOM，工具链最小改动 |
| D3 | 是否重新开启预测性返回？ | 当前 manifest 关闭；开启是共享元素返回预览的前提，也会改变之前“关闭预测性返回”的决定 |
| D4 | 容器变换覆盖哪些页面？ | 建议先今日三个入口 + 少量学习通/服务原生页面；排除 WebView/扫码/登录/相机 |
| D5 | Overscroll 用哪种风格，范围？ | 建议最小平移/留白，不缩放；先 Me/About，再全局 |
| D6 | 是否接受升级 Material 3 后的默认组件动效变化？ | MotionScheme/组件行为会变；需回归确认 |

## 11. 来源与参考文件

### 官方/规范

- [Compose BOM 映射](https://developer.android.com/develop/ui/compose/bom/bom-mapping)
- [Compose Foundation 发布说明（OverscrollFactory/LocalOverscrollFactory）](https://developer.android.com/jetpack/androidx/releases/compose-foundation)
- [Compose Material 3 发布说明（1.4.0 / MotionScheme）](https://developer.android.com/jetpack/androidx/releases/compose-material3)
- [Compose 与 Kotlin 兼容性](https://developer.android.com/jetpack/androidx/releases/compose-kotlin)
- [Shared element transitions in Compose](https://developer.android.com/develop/ui/compose/animation/shared-elements)
- [Navigation with shared elements](https://developer.android.com/develop/ui/compose/animation/shared-elements/navigation)
- [Navigation 2.9 release notes（可选升级）](https://developer.android.com/jetpack/androidx/releases/navigation)
- [Activity release notes（可选升级）](https://developer.android.com/jetpack/androidx/releases/activity)
- [Navigation 3 guide](https://developer.android.com/guide/navigation/navigation-3)
- [Material 3 Motion](https://m3.material.io/styles/motion/overview/how-it-works)
- [Material 3 Expressive motion blog](https://m3.material.io/blog/m3-expressive-motion-theming)
- [Material 3 Pull to refresh](https://developer.android.com/develop/ui/compose/components/pull-to-refresh)
- [Baseline Profiles overview](https://developer.android.com/topic/performance/baselineprofiles/overview)
- [Create Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles/create-baselineprofile)
- [Shrink, obfuscate, and optimize with R8](https://developer.android.com/build/shrink-code)
- [Macrobenchmark overview](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview)
- [JankStats](https://developer.android.com/topic/performance/jankstats)
- [Jetpack Compose performance](https://developer.android.com/develop/ui/compose/performance)
- [Now in Android](https://github.com/android/nowinandroid)（baseline profile/performance 参考）
- [Compose samples](https://github.com/android/compose-samples)（共享元素/动画样例）

### 参考项目与具体实现

- [NeriPlayer](https://github.com/cwuom/NeriPlayer)；GPL-3.0；本项目同为 GPL-3.0，借鉴时需署名并遵守许可证。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/navigation/MainTabLayerHost.kt`：`MainTabLayerHost`、`MainTabLayerTransitionController`、`resolveMainTabLayerSceneOffsetFraction`、`resolveMainTabLayerSceneTransform`、`shouldUseMainTabScaleTransition`。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/navigation/MainTabNavigationMotion.kt`：主 tab 路由集合、方向/详情过渡判断。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/effect/glass/AdvancedGlassNavigationTransition.kt`：70/330/400ms、`advancedGlassMainTabTransitionSpec`、曲线 (0.4,0,0.2,1)。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/component/navigation/CleanFloatingTabBar.kt`、`CleanTabDrag.kt`：底栏按住拖动（松手选择）。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/effect/glass/AdvancedGlassOverscroll.kt`：自定义 `OverscrollFactory`、`translationY`、边缘填充。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/effect/glass/AdvancedGlassHost.kt`：按场景切换 `LocalOverscrollFactory`。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/activity/MainActivity.kt`：`LocalOverscrollFactory` 的根提供。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/component/control/PullToRefresh.kt`：Material 3 下拉刷新的样式包装。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/onboarding/StartupOnboardingMotion.kt`：`startupContainerTransform` 的 `sharedBounds`/`RemeasureToBounds` 容器变换。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/animation/SharedCoverFlight.kt`：专辑封面的专用连续飞行，不是通用共享元素。
- `NeriPlayer/app/src/main/java/moe/ouom/neriplayer/ui/theme/NeriDesign.kt`：`NeriMotion` 曲线/弹簧参数。
- [NiuNiuAccounting #17](https://github.com/greatgiki/NiuNiuAccounting/pull/17)：另一个项目中处理 OEM 窗口级回弹的案例（`overScrollMode`）。

### 本项目内的事实来源

- `app/src/main/java/com/campushub/app/CampusHubRoot.kt`：`NavHost`、`fadeIn(tween(220))`/`fadeOut(tween(180))`、`openTab`。
- `app/src/main/AndroidManifest.xml`：`enableOnBackInvokedCallback="false"`。
- `app/build.gradle.kts`、`app/proguard-rules.pro`、`app/src/main/baseline-prof.txt`：当前 R8/裁剪/手写 baseline profile。
- `feature/me/src/main/java/com/campushub/feature/me/AboutScreen.kt`、`MeScreen.kt`：`CampusPageScaffold` + `LazyColumn`。
- `docs/design/redesign.md`：现有设计决定及“不照搬”约束。

## 10. 实施记录（2027-01-02）

### 10.1 已采用的决定

- **D1**：主 tab 只做点击/底栏选择后的方向性整页水平平移，不做手指左右拖动分页，不做底栏拖拽切 tab。
- **D2**：Compose BOM 升到 2025.09.01（Compose 1.9.2 / Material 3 1.4.0），Kotlin 2.1.21、AGP 8.9.1、Navigation 2.8.5、Activity 1.10.0 保持不动。
- **D3**：预测性返回保持关闭（manifest 的 `enableOnBackInvokedCallback="false"`），普通共享元素进入/返回不需要它。
- **D4**：容器变换覆盖今日顶部三个入口、服务页原生目标卡片、学习通课程列表→课程详情；WebView、扫码、登录、相机、表单等不参与。
- **D5**：过度滚动先做成最小自定义工厂（阻尼平移+回弹，不缩放），先覆盖“我的/关于”。
- **D5 后续（2027-01-02 用户反馈）**：过度滚动已全局提供给四个主 tab 及子页面；`Me` 的二级页面也接入方向性水平切换。
- **D6**：接受 Material 3 1.4.0 带来的组件默认视觉/动效变化；先以编译和真机回归确认。

### 10.2 已完成

- `build: 升级 Compose BOM 到 2025.09.01`（a6b4a20）。
- `feat: 主 tab 点击切换改为方向性水平平移`（682f934）：新增 `CampusMotion`，手机只平移，最小宽度 >=600dp 才叠加 0.94→1 缩放/透明度；二级页使用 220/240ms 的集中淡入淡出。
- `feat: 今日入口和服务卡片接入共享容器缩放`（569adc2）：`SharedTransitionLayout` + `sharedBounds`，今日三个入口和服务页原生卡片作为来源；`route:`/`service:` key 与目标页匹配；Web/Map 不参与。
- `feat: 我的/关于使用平移式自定义过度滚动`（4afb9cf）：基于 Compose Foundation 的 `OverscrollFactory` 做阻尼平移和回弹；没有缩放整页，也没有引入玻璃/模糊。
- `feat: 学习通课程列表到详情接入共享容器过渡`（df4022d）：`ChaoxingFlow` 加内部 `AnimatedContent`，课程列表卡片 → 课程详情页共享容器；课程加载态等相同 stage key 不触发转场。
- 实验发现：Material 3 1.4.0 的 `MotionScheme` / `MaterialTheme.motionScheme` 在 Kotlin 侧为 internal，外部不可直接引用；因此实际使用 Compose 官方 `tween`/`spring`，参数仍集中管理。
- v11（帧时间分析后）：登录态只在启动/进入 Me 或 Services 时刷新，凭据加解密移到 IO，Tmall/Wanxiao/Quzhi 复用内存会话；过度滚动改为 `placeWithLayer` 并全局提供；Me 二级页接水平切换；帧采集按 intended vsync 去重并加入主线程看门狗。详见 `docs/engineering/frame-analysis.md`。

### 10.3 验证与待验证

- 已通过：各阶段 `:app:compileDebugKotlin`；升级 BOM 后的 `:app:assembleDebug`。
- 最终构建：`assembleRelease`（R8 + 资源裁剪 + baseline profile）成功，耗时 19m12s；APK 约 3.9MB；最终 baseline profile 仍包含 3664 条应用自身方法。
- 测试：`testDebugUnitTest` 13 个结果文件、96 个测试，0 失败、0 错误；`:app:lintDebug` 通过。
- 已知警告：R8 对 `androidx.compose.animation.SkipToLookaheadElement` 提示一条 “does not type check and will be assumed to be unreachable”；共享过渡相关类仍在最终 DEX 中，真机效果需确认。
- 真机交互（tab 方向、快速连点、共享元素返回、过度滚动回弹、学习通课程进出）在当前无 adb 的环境无法自动执行，交付 APK 由用户安装验证。
- 测试时关闭测试模式；性能对比使用 release、同一设备、同一路径。
