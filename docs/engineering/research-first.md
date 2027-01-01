# 研究先行与不重复造轮子

> 适用范围：CFU-HUB 的界面、动画、导航、性能、构建和新功能开发。
> 目的：先把官方能力、成熟实现和版本限制查清楚，再决定使用现成方案、复用开源实现还是自己写；同时保证每个决定有来源、有测量、可回退。
> 修订日期：2027-01-01。配套文档：`docs/design/animation-redesign.md`。
>
> 2027-01-02 实施勘误：Material 3 1.4.0 的 `MotionScheme` / `MaterialTheme.motionScheme` 在 Kotlin 侧为 internal，外部模块不能直接引用；本项目最终改用 Compose 官方 `tween`/`spring` 并把参数集中在 `CampusMotion` 一处。升级 BOM 后 `LocalOverscrollFactory` 可以正常使用。

## 1. 基本规则

1. **先查再写**：新功能、异常观感、卡顿、动画和系统行为问题，先查本地代码/文档，再查官方资料和公开实现。默认给调研留一个 20～30 分钟的时间盒。
2. **官方 API 优先**：能用 Compose、Material 3、Navigation、AndroidX 的正式 API 或官方样例，就不自己造一套。
3. **不把“看到的效果”直接等同于实现**：先核对版本、平台条件、设备尺寸和真实触发路径。例如 NeriPlayer 的 0.94 缩放只在宽屏生效，手机端实际只有水平位移。
4. **版本先于结论**：在写方案前确认目标版本是否真的有这个 API。升级依赖是一个独立工程；不要在没有编译验证的情况下假设 API 存在。
5. **复用要有边界**：可以使用研究思路、设计参数或小范围代码，但复制大段实现前必须确认许可证、维护成本和回归风险；能复用设计就不复制实现。
6. **性能结论必须测量**：体验问题不用“看起来更快”下结论。用 release 构建、同一台设备、同一使用路径做前后对比。

## 2. 去哪里找

推荐按下面的顺序查，前三步通常已经能回答大部分问题。

### 2.1 本地

- `docs/design/`：既有设计决定和“不照搬”的限制，避免新改动与旧决定冲突。
- 相关源码：先确认当前实现，不要把“看到了某个 API 的名字”当成“项目已经用了它”。
- 构建配置：`gradle/libs.versions.toml`、`app/build.gradle.kts`、`proguard-rules.pro`、`baseline-prof` 文件。

### 2.2 官方资料

- [Android Developers · Jetpack Compose](https://developer.android.com/develop/ui/compose)
- [Compose BOM 映射](https://developer.android.com/develop/ui/compose/bom/bom-mapping)
- [Compose 性能](https://developer.android.com/develop/ui/compose/performance)、[Compose 的阶段](https://developer.android.com/develop/ui/compose/performance/phases)
- [Compose 动画](https://developer.android.com/develop/ui/compose/animation)、[共享元素过渡](https://developer.android.com/develop/ui/compose/animation/shared-elements)、[Navigation with shared elements](https://developer.android.com/develop/ui/compose/animation/shared-elements/navigation)
- [Navigation 3 指南](https://developer.android.com/guide/navigation/navigation-3)；如果项目还停在 Navigation 2，先确认迁移成本，不要把它当成动画类库的替代品
- [AndroidX 发布说明](https://developer.android.com/jetpack/androidx/releases)：Compose Foundation、Compose Material 3、Navigation 每次新增 API 都会写在这里
- [Baseline Profiles 概览](https://developer.android.com/topic/performance/baselineprofiles/overview)、[生成 Baseline Profile](https://developer.android.com/topic/performance/baselineprofiles/create-baselineprofile)
- [R8 / 裁减与优化](https://developer.android.com/build/shrink-code)
- [Macrobenchmark](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview)、[JankStats](https://developer.android.com/topic/performance/jankstats)
- [Material 3 Motion](https://m3.material.io/styles/motion/overview/how-it-works)、[Material 3 MotionScheme 公告](https://m3.material.io/blog/m3-expressive-motion-theming)
- [Material 3 Pull to refresh](https://developer.android.com/develop/ui/compose/components/pull-to-refresh)

### 2.3 官方样例与公开实现

- [Now in Android](https://github.com/android/nowinandroid)：架构、Baseline Profile、基准测试和性能实践的完整参考。
- [Compose samples](https://github.com/android/compose-samples)：例如 Jetsnack 的共享元素、动效和图片列表场景。
- [NeriPlayer](https://github.com/cwuom/NeriPlayer)：本项目可参考的 GPL-3.0 项目，动效、底部栏拖拽、共享元素和大列表切换做得较完整。
- GitHub 搜索 / Issues：查“同一个 API 在指定版本是否存在”“同一问题的已知限制”。Issue 和第三方文章是线索，不是最终依据；要回到官方 API 或源码确认。

### 2.4 查 API 是否真的可用

以本项目当前版本为例（`gradle/libs.versions.toml`）：

| 能力 | 需要的版本 | 本项目 2024.12.01 BOM 的情况 |
|---|---|---|
| `SharedTransitionLayout` / `sharedElement` / `sharedBounds` | Compose 1.7 起（当时为实验 API） | Compose 1.7.6 有；需要 `@OptIn` 并验证 |
| Navigation 2 的共享元素入口 | Navigation 2.8+（官方文档要求） | 当前 Navigation Compose 2.8.5 满足 |
| `OverscrollFactory` / `LocalOverscrollFactory` | Compose Foundation 1.8.0-alpha05 起 | 当前 1.7.6 没有；不能直接编译 |
| `MotionScheme` | Material 3 1.4.0+ | 当前 Material 3 1.3.1 没有；1.4.0 中该 API 在 Kotlin 侧仍为 internal，外部不能直接引用，实际改用 Compose `tween`/`spring` |

结论：**先查版本，再决定方案**。如果能力不存在，方案要么等待/单独升级依赖，要么使用当前版本可用的替代实现；不要先写代码再发现 API 不存在。

当前建议的最小升级目标是 **Compose BOM 2025.09.01（Compose 1.9.2 / Material 3 1.4.0）**，先保持 Kotlin 2.1.21、AGP 8.9.1、Navigation 2.8.5、Activity 1.10.0 做一次独立编译验证；具体依据、Kotlin/AGP 兼容风险和回滚顺序见 `docs/design/animation-redesign.md` §3。2027-01-02 已按此完成升级并通过 debug 编译。

## 3. 实现方式的选择顺序

按以下顺序选，越靠前越优先：

1. **官方 API / 官方指南**
   - 动画：`AnimatedContent`、`SharedTransitionLayout`、`SharedTransitionScope`、`Modifier.sharedElement`/`sharedBounds`。
   - 过量滚动：`OverscrollEffect`/`OverscrollFactory`、`LocalOverscrollFactory`（需要 Compose Foundation 1.8+）。
   - 下拉刷新：Material 3 的 `PullToRefreshBox` / `pullToRefresh` 系列。
   - 动效参数：Material 3 `MotionScheme.expressive()`/`standard()`（需要 Material 3 1.4+）；当前版本没有时，使用 Compose 官方 `spring`/`CubicBezierEasing` 并引用来源。
2. **官方样例 / Now in Android 的已验证做法**
   - 例如：Navigation 2 + `SharedTransitionLayout` 的官方示例；Now in Android 的 Baseline Profile 生成方式。
3. **许可证兼容的公开参考实现**
   - NeriPlayer 与 CFU-HUB 都是 GPL-3.0，复用代码原则可行，但必须保留许可证、注明来源并遵守 GPL 的源码提供义务。优先借鉴结构、参数和取舍，避免整段复制复杂宿主实现。
4. **新增依赖**
   - 只有前面都不够时才考虑。不要为了一个底栏动画或一个过渡效果引入整套 UI 框架。
5. **自研**
   - 最后选择。自研必须写明为什么现成方案不可用、验证方式、性能基线和回退路径。

### 3.1 接受新依赖的判断

建议至少过一遍下面的清单：

- 官方 API 或当前依赖无法解决，且不是只差“一点小样式”。
- 库近期有维护、兼容目标 Compose/Kotlin/AGP 版本、有 release notes。
- 许可证和隐私/安全可接受；没有不必要的新权限或数据上传。
- 解决的是长期能力，而不是一个页面的局部效果。
- 体积、方法数、启动开销、R8 keep 规则和测试成本可接受。
- 有明确的升级与退出方案；如果库失效，业务代码不会大面积绑定它。
- 记录选择理由和被否决的替代方案。

## 4. 动效参数：不要自创曲线和时长

### 4.1 优先来源

- Material 3 的 `MotionScheme`（`expressive` / `standard`）及其 spatial/effects 两类 spec。
- 没有 `MotionScheme` 时，使用 Compose 的官方 `spring`、`FastOutSlowInEasing` 或 Material 3 已公布的曲线值：
  - emphasized 系：`(0.2, 0, 0, 1)` 等；
  - 标准系：`(0.4, 0, 0.2, 1)`；
  - 需要具体数值时，以 Material 3 官方页面/发布版本的 token 为准，并在代码旁给出处。
- NeriPlayer 的 `NeriMotion` 可以作为参数实现参考；它使用的是 Material 经典强调曲线加自定义弹簧阻尼/刚度，不是新的“自创曲线”。如果借用，标明来源与 GPL 许可，并保持一个集中的运动 token 文件，避免页面里散落魔法数字。

### 4.2 禁止的做法

- 在页面里随手写 `tween(220)`、`tween(180)` 而没有来源、场景和对比数据。
- 为了“看起来非线性”自己拼 cubic-bezier。
- 把“整页缩放”当作通用 overscroll 的默认效果；先确认平台默认行为和组件层级。
- 把 `PullToRefresh` 当作 overflow/overscroll 使用，或者反过来用 overscroll 代替刷新状态。
- 让共享元素参与 AndroidView 内容（WebView、CameraX 等）。官方明确说明不支持 Views 与 Compose 的共享元素互操作；这类页面用普通淡入/滑动。

### 4.3 动效验收清单

- 进入、返回（含系统返回）、取消、快速连点都验证。
- 来源元素滚出屏幕、进程重建、深链进入时都有降级路径。
- 目标内容已经准备好或至少有明确的占位；不要从空页面缩放。
- 动态二维码、安全码、表单输入、相机和 WebView 不被过度缩放。
- 无障碍/系统动画时长缩放和“减少动画”设置下仍然可用。
- 在目标真机（尤其 120Hz）和低端设备上验证，不只看模拟器。

## 5. 性能怎么验证

### 5.1 基准条件

- 使用 release 构建，开启 R8/资源裁剪，并确认 baseline profile 已打包；不要用 debug 构建判断流畅度。
- 关闭测试模式日志（测试模式的前台服务和日志 IO 本身会影响测量）；需要诊断时再单独开。
- 同一台设备、同一刷新率、同一数据状态；记录冷启动、温启动和页面切换。
- 记录基线（改动前）和结果（改动后）；若只测一次，结论不可靠。

### 5.2 工具

| 工具 | 用途 |
|---|---|
| Baseline Profile | 预编译启动和关键路径，减少首次 JIT；用 `BaselineProfileRule` 在非混淆的 profile 变体上生成，再交给 release |
| R8 + `isShrinkResources` | 删除未使用代码/资源并优化；本项目当前已开启 R8（`-dontobfuscate`）和资源裁剪，仍需验证反射/序列化/日志栈 |
| Macrobenchmark | 启动、滚动、页面切换等用户路径的帧时间和启动时间；用 `FrameTimingMetric` 等 |
| JankStats | 在真机/线上诊断中定位慢帧，并带 UI 状态上下文；测试模式可以挂接，但测性能时关闭 |

本项目当前已手动维护 `app/src/main/baseline-prof.txt`，这是过渡措施；后续应按官方文档增加 Macrobenchmark/BaselineProfileRule 的 profile 生成变体（NeriPlayer 使用 `nonMinifiedRelease` / `benchmarkRelease` 的 baseline profile 模块），再根据生成结果收敛该文件。生成 profile 的变体按官方建议不要和启用混淆/优化的 release 变体混用。

### 5.3 记录格式

每次动效/性能改动在 PR 或设计文档中记录：

- 参考来源（URL、文档标题、查阅日期、适用版本）；
- 改动前/后的用户路径和指标；
- 使用的设备型号、系统版本、刷新率、构建变体；
- 是否有功能回退/崩溃风险，以及如何验证；
- 许可证与署名（如果借鉴了 NeriPlayer 等 GPL 实现）。

## 6. 提交前检查

- [ ] 本地源码和既有设计约束已检查。
- [ ] 官方文档/API 版本已核对，不是凭记忆假设。
- [ ] 至少查了一个官方样例或可参考实现。
- [ ] 有明确的选择理由，并记录了被否决的替代方案。
- [ ] 动效参数有来源，没有页面级魔法时长/自创曲线。
- [ ] 共享元素/过度滚动/手势与返回、深链、旋转、进程重建和 AndroidView 的边界已验证。
- [ ] 用 release + R8 + baseline profile 做了前后性能测量。
- [ ] 没有整段复制受限代码；GPL 来源已署名并保留许可证。
- [ ] 有性能回归时的回退开关或恢复路径。

## 7. 最小记录模板

```text
问题/目标：
适用版本：
查过的来源（标题 + URL + 日期）：
候选方案：
选择：
为什么不用其他方案：
性能/功能验证：
许可证与署名：
风险与回退：
```

这份文档本身也是约定：以后遇到“该不该用某个现成动画/组件/库”的问题，先给出这样的记录，再写实现。
