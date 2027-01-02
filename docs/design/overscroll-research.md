# 过度滚动实现调研（2027-01-02）

## 问题

v11 把路由切换的 180～382ms 主线程长帧和登录态恢复压掉后，帧时间已经正常（v11 复测平均 3.5～4.7ms、p95 4.7～8.4ms，没有 `CFU-Block` 主线程阻塞，没有 `Choreographer` 跳帧）。但用户仍反馈“我的”拉到顶部/底部时弹簧回弹有一下停顿再弹回去。

v12 加了“松手即使速度 0 也立即开始回弹”和窗口最高刷新率请求；用户反馈仍然不对。10:48 的导出里没有 v12 新会话（仍是 09:52 的 v11 会话），所以这一轮不再只靠帧日志猜，转而对比成熟实现。

## 对比的实现

### 1. NeriPlayer 的 AdvancedGlassOverscroll

- GPL-3.0，v11 的基础实现。
- 自定义 `OverscrollEffect`：固定 108dp 阻力、最大位移约 71dp、按位移选 0.44～0.62s 的临界阻尼弹簧。
- `isInProgress` 在回弹期间保持 true。
- 松手速度为 0 时，旧逻辑会先 `performFling` 再启动回弹（v12 改了这一点）。
- 链接：<https://github.com/cwuom/NeriPlayer>（`ui/effect/glass/AdvancedGlassOverscroll.kt`）

### 2. Mochi-compose / Cresto 的 OffsetOverscrollEffect

- Mochi-compose 0.8.8，Apache-2.0；其 core 的 `effect/overscroll/cresto/OffsetOverscrollEffect.kt` 改编自 Cresto。
- 面向“列表边缘拖不动”的成熟做法：
  - 阻力用**测量到的视口尺寸**做指数饱和，而不是固定 108dp 上限。
  - 回拉时按“看到的位移”1:1 收回；Cresto 原始版本按原始位移收回时会在边缘攒下很大的 raw offset，手指要先把这一截还完内容才动，看起来像卡在边上。
  - `isInProgress = false`，回弹期间的新点按直接交给列表。
  - 松手时在“回弹弹簧”和“列表惯性滚动”之间交接剩余位移与速度，惯性撞边后按剩余速度拉起弹簧。
  - 通过 `LocalOverscrollFactory` 全局提供。
- 链接：
  - <https://github.com/feice11/mochi-compose>（`mochi-compose/src/commonMain/kotlin/ui/feice/mochi/effect/overscroll/cresto/OffsetOverscrollEffect.kt`）
  - <https://github.com/Nevodev/Cresto>（固定提交 `74564563a686106d76d7d9a403dd994a4fbcb6a7`）
  - 文档：<https://github.com/feice11/mochi-compose/blob/6fdd78d3ee126877b8bc672161ad2e8737ac10d1/docs/zh_CN/guide/overscroll.md>
- 许可证：Apache-2.0，与 CFU-HUB 的 GPL-3.0 兼容；署名和许可证放在根目录 `THIRD_PARTY_NOTICES.md`、`LICENSES/Apache-2.0.txt`。

### 3. RikkaHub 的 bounce overscroll

- <https://github.com/wuyhong715/rikkahub-agent-pure/pull/246>
- 简单方案：`NestedScrollConnection` + `Animatable` + `graphicsLayer`，最大位移 25% 容器高度，`LocalOverscrollFactory` 设为 null 后给每个列表挂 `Modifier.bounceOverscroll`。
- 每次需要单独挂列表，不适合当前全局工厂的接入方式；未采用。

### 4. 高刷新率

- NeriPlayer 的 `preferHighRefreshRate` 默认 true，在窗口层请求最高刷新率；我们在 v12 的 `MainActivity.onResume` 已加入同样的窗口偏好请求，并保留。

## v13 采用方案

把 Mochi/Cresto 的 `OffsetOverscrollEffect` 核心移植到 `core/designsystem/Overscroll.kt`：

- 保留全局 `CampusOverscrollHost` / `LocalOverscrollFactory` 接入方式。
- 视口尺寸、指数阻力、可见位移反向收回、弹簧/惯性交接。
- `isInProgress = false`。
- 弹簧 `spring(dampingRatio = 1, stiffness = 150, visibilityThreshold = 0.5f)`。
- 去掉了桌面滚轮和指针手势门控（手机不需要），加上了 Android 版本所需的 placement 手动失效，避免 `shouldAutoInvalidate = false` 时画面不刷新。
- 没有新增 Maven 依赖；直接携带并署名 Apache-2.0 代码。

## 验证状态

v13 release 已构建（`CFU-HUB-beta1.1-v13-overscroll.apk`），`testDebugUnitTest` / `:app:lintDebug` 通过；待用户真机复测。

## 下一步

安装 v13 后复测“我的”顶部/底部过度滚动；如果仍有停顿，开启测试模式并导出包含 `preferred=...Hz` 的启动行，以及 `CFU-Frames` / `CFU-Block`，区分是刷新率没生效、spring 曲线，还是其他滚动容器行为。
