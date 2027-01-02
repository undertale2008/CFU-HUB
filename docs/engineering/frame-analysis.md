# CFU-HUB 帧时间分析记录

> 数据来源：2027-01-02 的 v10 测试模式导出日志（真机 Android 16，120Hz，动画倍率 1.0，省电模式关闭）。日志文件含账号/Cookie 等信息，不提交仓库。
> 采集方式：测试模式中的 `FrameMetricsLogger`。每 2 秒输出 `[fps]` 汇总；卡顿帧输出 `[jank]` 及 `total/input/anim/layout/draw/sync/gpu/swap/cmd` 分项；另记录当前路由、刷新率、省电模式等。
> 2027-01-02：v11 已按本记录修复并构建；v11 复测日志不再出现主线程阻塞和跳帧。v12 的松手立即回弹/高刷新率反馈仍不满意，v13 改为移植 Mochi/Cresto 的成熟过度滚动实现，过程见 `docs/design/overscroll-research.md`。

## 1. 结论摘要

1. **最严重的卡顿与页面路由切换强相关**。一次约 80 秒的测试会话里，页面切换/返回后反复出现 180～382ms 的单帧；这些帧里 UI 分项通常只有约 15～30ms，GPU 约 5～12ms，剩余大量时间不在 FrameMetrics 的 UI 分项内，符合“主线程在帧外被某段同步工作阻塞”的表现。
2. **每次路由变化都在重新读取登录态**。同一会话中 `[protocol] [tmall] restore` 出现 124 次；代码中 `LaunchedEffect(services, currentRoute) { reloadSessions() }` 会在每次路由变化时恢复 5 个服务，回到今日页的 `TodayPresenter` 还会恢复 3 个服务。`wanxiao` 一次恢复要读 9 个加密 key，`quzhi` 6 个；这些恢复此前跑在主线程协程里。这是大卡顿的首要嫌疑，v11 已修复（见 §3）。
3. **稳态帧也高于 120Hz 预算**。Me 页面滚动时常见 total 12～14ms、GPU 7～9ms，而 120Hz 的预算是 8.33ms；这解释了“有些时候顿一下、再回去”的持续顿挫感。自定义 overscroll 当时用重建 placement 翻译整块内容，改为硬件层 `placeWithLayer` 后再验证是否有改善。
4. **测量器本身的一次性误差**：v10 中部分 jank 回调成对出现，FPS 汇总出现 143/195/240 等超过 120 的值。下一次构建已按 `FrameMetrics.INTENDED_VSYNC_TIMESTAMP` 去重，并把 jank 明细日志门槛提高到 3 倍帧预算，减少测试模式自身开销。

## 2. 关键数据

### 2.1 页面切换后的长帧

会话里屏幕切换后紧跟着长帧，例如（同一会话）：

| 时间 | 当前路由 | total | anim | draw | gpu |
|---|---|---:|---:|---:|---:|
| 01:15:44.842 | today | 316.0ms | 13.2ms | 0.7ms | 4.8ms |
| 01:15:50.616 | today | 254.0ms | 12.3ms | 1.2ms | 8.4ms |
| 01:15:54.147 | code/{serviceId} | 295.4ms | 14.5ms | 0.5ms | 8.8ms |
| 01:15:57.324 | today | 371.6ms | 13.0ms | 2.1ms | 10.8ms |
| 01:16:01.837 | today | 382.5ms | 13.5ms | 0.8ms | 11.9ms |

路由日志显示同一时段发生大量 `today/me/services/code` 切换；`Choreographer: Skipped ...` 也对应这些长帧。UI 分项之和远小于 total，说明卡在动画/布局/绘制之外的同步主线程工作。

### 2.2 登录态恢复次数

- 同一会话中 Tmall 的会话恢复日志 124 次（另一次导出为 165 次），`tmall restore` 会读加密 Store 并解出 Cookie。
- 每个服务的 `sessionState()` 都会读取加密凭据；`WanxiaoClient.restore()` 最多做 9 次 `CredentialStore.get`，`QzxyClient.restore()` 最多 6 次。
- `CampusHubRoot` 此前用 `currentRoute` 作为刷新 key，导致打开/关闭每个二级页都触发整组登录态刷新。
- 测试模式日志中的 `[protocol]` 恢复记录紧跟在返回/切页后，与长帧时间对齐。

### 2.3 稳态帧和过度滚动

- 在 Me 页面、无省电且动画倍率为 1 的条件下，FrameMetrics 常见 total 12～14ms、GPU 7～9ms；120Hz 预算 8.33ms。
- 自定义 `CampusOverscroll` 的位移原先通过普通 `place` 翻译整个滚动内容；改为 `placeWithLayer { translationY = ... }`，并扩大到四个主 tab（实际为全局提供）以减少逐帧重绘。

### 2.4 v11 复测（09:52 会话）
- 19 秒会话，120Hz，无省电；`CFU-Block` 只有 start、没有主线程阻塞记录；`Choreographer: Skipped` 为 0；Tmall restore 为 0。
- `[fps]` 汇总：平均帧耗时 3.5～4.7ms，p95 4.7～8.4ms，个别窗口 max 13～16ms，每 2 秒 jank 0～1 次。v10 中 180～382ms 的路由切换长帧已不再出现。
- 因此“切页面卡”和“主线程登录态读取”这一层已明显改善；用户反馈的剩余问题集中在“拉到顶/底后稍顿再弹回”，它不再是长帧或主线程阻塞，而是过度滚动自身的释放/回弹时机与刷新率。

### 2.5 v12（仍不满意）
- 过度滚动释放时即使 `velocity.y == 0` 也立即启动回弹，不再等待 `performFling` 结束；反向 fling 仍走反向交接。
- `MainActivity.onResume` 请求屏幕支持的最高刷新率（`preferredRefreshRate = max`、`preferredDisplayModeId = 0`），与 NeriPlayer 默认的高刷新率取向一致；测试模式启动日志会记录 `preferred=xxHz`。
- v12 已构建并触达用户，但用户反馈仍有“拉到顶/底时顿一下再弹回”。10:48 的日志导出没有 v12 新会话（仍是 09:52 的 v11 日志），因此不能再靠已有帧数据归因。

### 2.6 v13 改用 Mochi/Cresto 实现
- 用户要求“看看别人怎么做的”。调研对比了 NeriPlayer、Mochi-compose/Cresto 和 RikkaHub 的做法，详见 `docs/design/overscroll-research.md`。
- v13 把过度滚动核心替换为 Mochi-compose/Cresto 的 `OffsetOverscrollEffect`：视口尺寸指数阻力、按可见位移回拉、弹簧/惯性交接、`isInProgress = false`。
- 解决了旧实现的两个具体手感问题：
  - 旧实现按累积 raw 位移回拉；raw 已经饱和时手指要先把多余部分还完，画面才会动，看起来像卡在边缘。
  - 回弹期间 `isInProgress` 保持 true；Mochi 的实现一直为 false，新的点按和滚动不被拦截。
- 保留 v12 的最高刷新率请求；帧采集启动行继续记录 `preferred=xxHz`。

## 3. v11 已做的修复

- 登录态恢复只发生在启动、进入「我的」或「服务」时；`loadSessionStates` 的子任务切换到 `Dispatchers.IO`。
- `EncryptedCredentialStore` 的加密/解密读写统一在 `Dispatchers.IO` 执行。
- Tmall / Wanxiao / Quzhi 的恢复函数优先复用内存会话，避免每次路由变化重新解密。
- `CampusOverscroll` 改为 `placeWithLayer`，并全局提供给四个主 tab 及其子页面。
- Me 的二级页面（外观/小组件/备份/关于/法律声明）接入方向性水平滑动，返回时反向滑动。
- `FrameMetricsLogger` 增加 vsync 去重、降低明细日志频率；新增 `MainThreadBlockLogger`，在测试模式下对超过 150ms 的主线程阻塞抓取主线程堆栈。
- 注意：上面的自定义过度滚动在 v13 已被 Mochi/Cresto 实现替换。

## 4. 下一轮验证标准

1. 测试模式打开，复现同样的“切 tab、进出 Me 二级页、打开/返回校园码和饮水机、学习通课程”路径。
2. 对比 `[fps]` 的 avg/p95/max：稳态应尽量落入 120Hz 预算；页面切换后的长帧应明显减少或消失。
3. 日志中 `tmall restore` 数量应从每路由一次降到每次进程首次（或明显减少）。
4. 若仍有 >150ms 帧，查看 `CFU-Block` 的主线程堆栈，确认剩余阻塞来源。
5. 需要单独关注 GPU：若主线程阻塞修掉后仍是 GPU 7～9ms，下一步优化背景的多个全屏径向渐变绘制（缓存为位图或减少渐变层）。
6. v13 后如果过度滚动仍顿，测试模式日志需要确认启动行出现 `preferred=120.00Hz`，并对比 `[fps]` / `CFU-Block`；再考虑为过度滚动的回弹加时间戳日志或调整 spring 参数。
