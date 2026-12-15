# Dost M2 计划：守卫核心闭环（Step 3–4）+ 激进保活

> 状态：2026-12-16 整理，待开工。依据：[REQUIREMENTS.zh-CN.md](REQUIREMENTS.zh-CN.md)
> 需求定版（含 Neon 审查逐项拍板）、[REFACTOR-PLAN.zh-CN.md](REFACTOR-PLAN.zh-CN.md)
> 重构执行计划 Step 3–4 与守卫状态机、[UI-SPEC.zh-CN.md](UI-SPEC.zh-CN.md)
> §4/§5/§7/§8 的授权卡、急停、常驻通知与异常终态。
> 铁律不变：冻结 driver 内部逻辑，只做接口封装与安全拦截；M2 不新增业务
> 特性，Compose 壳是 M3，局域网 TLS 配对与 Manifest 审计是 M4（Step 6）。

## 0. 前置与基线（M1 已完成，真机已验）

- 6 模块骨架已落地并打 tag `v0.1-m1`：`:core-contract`（纯 Kotlin）、
  `:policy` / `:protocol` / `:app-ui`（仅依赖 contract）、`:driver`
  （fork 骨架 33 个 Java 文件整体迁入，包名 `com.dost.driver`，内部逻辑
  冻结）、`:app`（唯一组装层，`com.dost.app`）。
- contract 已冻结：8 个错误码（`ERR_PENDING_APPROVAL` / `ERR_USER_ABORTED` /
  `ERR_APPROVAL_TIMEOUT` / `ERR_APPROVAL_TIMEOUT_SCREEN_OFF` /
  `ERR_VDISPLAY_TERMINATED_BY_USER` / `ERR_SELF_TARGET_BLOCKED` /
  `ERR_GUARD_UNAVAILABLE` / `ERR_ESTOP_LOCKED`）、
  `ApprovalPolicy`（STRICT/BALANCED/AUTONOMOUS）、`RiskLevel`、`Tier`、
  `ToolRegistry` 17 工具风险+tier 矩阵与最低可用 tier 解析、
  `Driver` / `PolicyExecutor` 接口、`GuardState`、`LeaseState`、
  `ToolResult.Ok.activeSignals`。
- 现状缺口（M2 要绞杀的对象）：
  - `:policy` 只有骨架 `PolicyEngine`（急停锁定 + 透传 driver），3 个单测；
    真正的审批逻辑还在 driver 内的 `ApprovalGate`（206 行），
    `CLICK_WINDOW_MS=10_000`、`TOTAL_CAP_MS=20_000`，触碰后**无上限**
    ——与定版「触碰后 60 秒死线、每次点击卡片重置 60 秒（无总上限，靠点击续命）」不一致，M2 必须纠正。
  - `:protocol` 只有空壳 `McpProtocol(executor)`；真实 MCP 分发还在 driver
    内的 `RpcDispatcher`（1395 行，62 个 action 分支），协议与驱动直连，
    没有 Protocol→Policy→Driver 链路。
  - 工具名仍是 fork 的 `phone_*` 体系，未切 mobile-mcp 核心 +
    `dost_` 前缀（contract 的 `ToolRegistry` 已按新名定义，无人消费）。
- 2026-12-16 真机验证（M1 包覆盖安装）：28 工具、无障碍开、通知
  enabled+bound 双 true、Funnel 通、Shizuku root shell uid=0、虚拟屏
  建屏并在屏上打开计算器成功。**唯一问题是保活**（见 §5）：
  建屏后进程被 ColorOS 杀，Funnel 持续 503 直到手动打开 App，
  虚拟屏随进程死亡（`process_alive:false`）。用户定：保活做激进版，
  并入 M2。

## 1. M2 范围

做：

1. **Step 3**：`:policy` 完整守卫状态机 + 安全单测（§2、§3）。
2. **Step 4**：`:protocol` 抽离 MCP 分发、切断 protocol→driver 直连、
   `_meta` 租约注入与 `active_signals` 回填（§4）。
3. **激进保活**：前台服务与常驻通知绑定真实生命周期、电池白名单引导、
   看门狗自恢复、Funnel 掉线重注册（§5）。

不做（防范围蔓延）：

- Compose UI（M3 Step 5）：M2 授权卡继续用现有 `FloatingUi`，
  只把裁决权从 driver 的 `ApprovalGate` 移到 `:policy`，
  UI 经 contract 接口呈现（§2.6），M3 换 Compose 时接口不变。
- 局域网 TLS 配对、Manifest 权限审计、Actions 出包（M4 Step 6）。
- root 受控原语、摄像头/麦克风、Set-of-Mark、routine（v0.2）；
  E2EE relay、入口全家桶（v0.3）。
- driver 内部算法（截图、树、坐标、虚拟屏探针）一律不动；
  只允许在 adapter 层做名字映射与参数转译。

## 2. Step 3：:policy 守卫状态机

`:policy` 保持纯 JVM、仅依赖 `:core-contract`，毫秒级单测。
所有时间走注入的 `Clock`（contract 新增，见 §2.7），禁止直接读
`System.currentTimeMillis()`，否则超时类单测不可测。

### 2.1 状态与转移

```
IDLE ──写/敏感调用获执行锁──▶ ACTIVE_EXECUTION ──需审批──▶ AWAITING_APPROVAL
 ▲                                │                            │ 批准→执行→回 IDLE
 └──────────── 执行完成 ──────────┘                            │ 拒绝/超时→回 IDLE
任意状态 ──急停──▶ ESTOP_LOCKED ──手动恢复/新会话──▶ IDLE
```

- `IDLE`：无执行、无待审批。读类调用（`RiskLevel.READ` 且非敏感）
  不抢执行锁，可并发；写/敏感调用抢执行锁进 `ACTIVE_EXECUTION`。
- `ACTIVE_EXECUTION`：同一时刻至多一个写执行；后来写调用排队等待
  执行锁（不弹卡、不执行），等待本身受调用方超时约束，超时返回
  `ERR_PENDING_APPROVAL` 语义的排队超时错误，不静默丢弃。
- `AWAITING_APPROVAL`：审批期间**跨屏全局冻结**——主屏与虚拟屏的
  一切模型触摸、输入与延时操作调用直接拒绝（`ERR_PENDING_APPROVAL`），
  只放行只读状态查询（`dost_get_policy` / `dost_get_device_state`）
  与急停、释放租约。冻结在 policy 层判定，不依赖 UI 是否真的弹了卡。
- `ESTOP_LOCKED`：任意状态急停进入；清审批队列（全部以
  `ERR_USER_ABORTED` 终结）、销毁虚拟屏、熄跑马灯、拒绝一切新调用
  （`ERR_ESTOP_LOCKED`）。冷却期内不可恢复；恢复只能手动
  （悬浮球/通知/主界面）或新会话建立，模型无自恢复路径。

验收：状态转移表逐条有单测；非法转移（如 `ESTOP_LOCKED` 直接执行）
返回确定错误码且不触达 FakeDriver。测试：`PolicyEngineTest` 扩展，
FakeDriver 记录调用次数断言「未执行」。

### 2.2 硬不变量（前置拦截，先于档位判定）

无论 Strict/Balanced/Autonomous，以下恒拦截，不弹卡、不给破例
（敏感 App 名单的「完全禁止」破例走指纹/面容，属 UI 层流程，
不经此路径放行模型调用）：

1. 目标为 Dost 自身包名/自身窗口的操作（点击、输入、截图、打开）
   → `ERR_SELF_TARGET_BLOCKED`。虚拟屏内同样适用（审查 Critical C1）。
2. 高危 Intent 黑名单：无障碍设置、应用详情（清数据）、未知 APK
   安装、通知使用权设置等系统安全页的 `start_intent`
   → 走审批且卡面写明打开什么；指向 Dost 自身组件的 Intent 直接拦截。
3. 读自身密钥类：shell/文件类调用命中自身 prefs、配对码、relay key
   路径或组合（cat/cp/tar/base64/strings + 自身数据路径）
   → 拦截。通用 shell 开关默认关（§2.4），关时 shell 类调用整体拒绝。
4. 守卫信息不可用时 fail-closed：可见包列表取不到、驱动状态未知
   → `ERR_GUARD_UNAVAILABLE`，不放行截图/输入（审查 Critical C2）。

验收：每条不变量在三档下各测一遍（含 Autonomous），断言错误码与
FakeDriver 零调用。测试：参数化单测遍历 `ApprovalPolicy.entries`。

### 2.3 档位裁决（Strict / Balanced / Autonomous）

| 调用类别 | Strict | Balanced（默认） | Autonomous |
|---|---|---|---|
| READ 非敏感 | 放行 | 放行 | 放行 |
| WRITE 非敏感、非敏感 App | 弹卡 | 放行记日志 | 放行记日志 |
| SENSITIVE / 敏感 App / 高危 Intent | 弹卡 | 弹卡 | 放行记日志（硬不变量除外） |
| 敏感名单「强制每次授权」 | 弹卡 | 弹卡 | 弹卡 |
| 敏感名单「完全禁止」 | 拦截 | 拦截 | 拦截 |

- 档位切换规则（UI 侧确认，policy 侧只接受已确认结果）：
  从严切松须用户确认，Autonomous 红色常显，三级 root 下额外确认；
  从松切严即时生效。policy 记录档位变更审计事件。
- 能力解析：执行前按 `ToolRegistry.resolveTier` 取最低可用 tier，
  无可用 tier 返回确定错误（不降级偷走高级通道）；实际执行 tier
  写审计日志。
- `dost_get_policy` 返回：当前档位、可用 tier、弹卡规则摘要、
  敏感名单计数、shell 开关状态——agent 先读边界再动手。

验收：上表 5×3 全格单测；tier 解析覆盖「只有一级时虚拟屏工具被拒」
「一二级都有时点击走一级」。测试：FakeDriver 声明 `availableTiers`。

### 2.4 审批队列与超时双时钟

- **多卡堆叠 FIFO**：并发审批进队列，上限 5；超限的新审批直接以
  `ERR_PENDING_APPROVAL` 拒绝并说明队列已满，不无限堆积。
  卡面数据含：最终目的（`ToolCall.goal`，一连串动作的最终目的，
  队列内同批共享）、来源屏、目标 App、具体动作、后果标注、
  「第 N 个，共 M 个」。拒绝队头级联取消同批（同 goal）后续卡，
  各自以 `ERR_USER_ABORTED` 终结；不同批不受影响。
- **超时双时钟**（定版数值，不可配置掉）：
  - 未触碰：10 秒默认拒绝；敏感类总等待上限 20 秒（含排队时间）。
  - 触碰卡后：切 60 秒死线，每次点击卡片重置 60 秒（无总上限）；死线到仍无决定
    → 默认拒绝。纠正现 `ApprovalGate`「触碰后无上限」。
  - `dost_ask` 与授权解耦：60–300 秒（调用方指定，policy 钳制范围），
    超时返回确定终态，不套用 10/20 秒。
  - 息屏：弹卡时或等待中息屏 → 高优先通知提醒，到期返回
    `ERR_APPROVAL_TIMEOUT_SCREEN_OFF`，与普通超时区分。
  - 超时语义恒为拒绝，任何档位、任何设置不可改自动放行
    （UI-SPEC §10 评审 #3）。
- **批准瞬间复查**：用户点批准时校验 request_id 未被取消、
  非急停态、未超时、档位未被切严到需重新裁决；任一不满足，
  不执行并返回对应错误码（防审批挂死与批准后不复查，
  审查 High 项）。
- RPC/relay 超时与卡面超时对齐：policy 给出本次审批的绝对截止
  时间，protocol 层据此设等待上限，不出 unknown 终态。

验收：FakeClock 推进时间逐项测——9.9s 未触碰不超时、10s 拒绝、
敏感类排队+等待 20s 封顶、触碰后 59s 仍可批准、触碰刷新后
再延 60s、ask 60s 下限钳制、息屏错误码、队头拒绝级联、
第 6 张卡被拒、批准瞬间已急停不执行。
测试：全部纯 JVM 单测，FakeClock + FakePresenter 模拟触碰/决定。

### 2.5 状态租约（跑马灯 + 虚拟屏）

- 跑马灯租约：操控类调用自动点亮；模型调 `dost_release_control`
  主动熄灭（状态信号纪律：不等超时）；无调用 25 秒（定版 20–30 秒
  区间取 25）或客户端断连强制熄灭。亮 = 真在操控，熄 = 真停了。
- 虚拟屏租约：创建后 ttl 180 秒滑动续期（屏上每次成功调用续期）；
  客户端断连 15 秒后回收销毁；进程重启自清（启动时清理残留虚拟屏
  与僵尸屏，见 §5.4）；小窗关闭 = 真实销毁并使后续屏上调用返回
  `ERR_VDISPLAY_TERMINATED_BY_USER`；急停同步销毁。
- 每个 `ToolResult.Ok` 回填 `activeSignals`：跑马灯亮/灭、虚拟屏
  id 与 ttl 剩余、当前档位、守卫状态——UI 与返回值一致
  （`LeaseState` 已在 contract，M2 接线）。

验收：FakeClock 测 25s 熄灯、release 立即熄灯、180s 滑动续期
（179s 调用后 ttl 回满）、断连 14s 不回收/15s 回收、重启自清
调用 `destroyVirtualDisplay`。测试：单测 + FakeDriver 记录销毁调用。

### 2.6 审批呈现接口（policy 不碰 UI）

policy 只产出审批请求事件、消费决定，不 import 任何 Android/UI：

- contract 新增 `ApprovalPresenter` 接口：`present(request)` /
  `dismiss(requestId, reason)` / 触碰与决定回调
  （`onTouched` / `onDecision(approved: Boolean)`）。
- M2 实现方：`:app` 组装层把现有 `FloatingUi` 授权卡适配到该接口
  （卡面形态不变，裁决与计时全在 policy）；`ApprovalGate` 的计时/
  队列逻辑删除或降为纯呈现转发，不保留第二套裁决。
- M3 Compose 授权卡实现同一接口替换，policy 零改动。
- presenter 不可用（悬浮窗权限被收回、UI 进程异常）时 fail-closed：
  审批直接以 `ERR_GUARD_UNAVAILABLE` 拒绝，不静默放行。

验收：单测用 FakePresenter 全覆盖 §2.4；真机弹卡走新链路
（§6 真机清单）。依赖检查：`:policy` 无 Android 依赖
（`./gradlew :policy:dependencies` 输出核对 + CI grep）。

### 2.7 contract 增补清单（M2 唯一允许的 contract 变更）

M1 contract 已冻结，M2 只做加法，不改已有签名：

| 新增 | 用途 |
|---|---|
| `Clock` 接口（`nowMs()`） | policy 超时/租约可测 |
| `ApprovalRequest` 数据类 | 最终目的、来源屏、目标 App、动作、后果、队列位置、截止时间 |
| `ApprovalPresenter` 接口 | §2.6 呈现解耦 |
| `AuditSink` 接口 | 档位变更、实际 tier、放行/拒绝/超时事件落本地日志 |
| 客户端连接生命周期事件（connected/disconnected） | 断连 15 秒回收、跑马灯强制熄、急停后新会话恢复 |
| `PolicyExecutor` 增补：`leaseState()` / `onClientDisconnected()` | protocol 注入 `_meta` 与断连通知 |

验收：contract 变更单独 commit，`:core-contract` 仍零 Android 依赖；
旧单测不改而过。

## 3. Step 3 安全单测清单（:policy:test 全绿为门禁）

以下每项至少一个用例，命名即规格；全部纯 JVM、毫秒级：

1. 自点拦截：自身包名点击/截图/打开，三档全拦，错误码正确。
2. 跨屏冻结：审批等待中主屏与虚拟屏写调用全拒，读状态放行。
3. 触碰 60 秒死线：点击重置 60 秒、再点再重置、无总上限、死线到拒绝。
4. 未触碰 10 秒 / 敏感 20 秒封顶（含排队）。
5. 断连 15 秒回收虚拟屏；14 秒重连不回收。
6. 急停清队列：3 张待审批全以 `ERR_USER_ABORTED` 终结，
   虚拟屏被销毁，后续调用 `ERR_ESTOP_LOCKED`，手动恢复后可执行。
7. 多卡堆叠 FIFO：顺序呈现、队头拒绝级联同批、异批不受影响、
   第 6 张超限拒绝。
8. 批准瞬间复查：批准与急停竞态、批准与超时竞态，均不执行。
9. 档位裁决表 5×3（§2.3）+ 敏感名单三态。
10. 硬不变量：高危 Intent、读自身密钥、shell 关时整体拒绝、
    守卫信息不可用 fail-closed。
11. 租约：跑马灯 25 秒熄、release 熄、虚拟屏 180 秒滑动续期。
12. ask 超时解耦与 60–300 秒钳制；息屏错误码。
13. tier 解析与审计：最低可用 tier、实际 tier 入审计、无 tier 拒绝。

验收：`./gradlew :policy:test` 全绿且用例数覆盖上表；
CI 门禁（§6）破坏任一用例禁合并。

## 4. Step 4：:protocol 抽离与切断直连

### 4.1 分发链路

```
MCP 客户端 ─▶ :protocol（JSON-RPC/MCP 帧、工具路由、_meta 注入）
              └─▶ PolicyExecutor（唯一入口）─▶ :policy 裁决
                    └─▶ Driver 接口 ─▶ :driver adapter ─▶ 既有实现
```

- `:protocol` 只依赖 `:core-contract`（现状已满足），
  **严禁依赖 `:driver`**：Gradle 依赖图 + CI 检查双保险
  （`./gradlew :protocol:dependencies` 无 driver；
  源码 grep `com.dost.driver` 零命中）。
- 从 driver 的 `RpcDispatcher` 抽出：JSON-RPC 解析、MCP
  `initialize` / `tools/list` / `tools/call` 路由、错误码映射
  （`DostError` → MCP error，不透传内部异常文本）。
  传输层（Funnel/relay 的 socket 与 HTTP）暂留 driver 侧宿主，
  经 contract 回调把请求帧交给 protocol；M4 自编 tsnet 时再收。
- `:driver` 侧新增 adapter 实现 contract 的 `Driver` 接口：
  把新工具名与参数转译到既有 action 实现（内部逻辑不动）。
  工具名映射表（mobile-mcp 核心 + `dost_` 前缀 → 既有 `phone_*`）
  写在 adapter 一处，`tools/list` 只暴露新名；
  旧名是否保留别名见 §7 待决，默认不保留（定版：只用新体系）。
- `:app` 组装：`PolicyEngine(driverAdapter, presenter, clock, audit)`
  注入 `McpProtocol`，是全仓唯一同时认识三层的地方。

验收：依赖检查通过；真机 MCP 调用日志可见
Protocol→Policy→Driver 链路（审计日志含 tool、tier、裁决、耗时）；
`tools/list` 快照与 `ToolRegistry` 一致（单测比对）。

### 4.2 `_meta` 租约注入

- 入站：解析请求 `_meta` 中的 `goal`（最终目的，进审批卡与级联
  分批）、`lease_ttl_sec`（虚拟屏租约请求值，policy 钳制到
  ≤180 秒滑动上限）、客户端标识（连接生命周期与踢线用）。
  `_meta` 缺失/非法不报错，按默认值走，不让 agent 因元数据被拒。
- 出站：每个工具结果注入 `_meta.active_signals`
  （跑马灯、虚拟屏 id/ttl、档位、守卫状态，源自 §2.5 的
  `activeSignals`）与本次实际执行 tier。
- 审批等待的截止时间经 `_meta` 告知客户端，客户端等待上限
  与卡面超时对齐（§2.4），不出 unknown。

验收：protocol 单测覆盖 `_meta` 有/无/非法三路、ttl 钳制、
出站 active_signals 字段齐全；真机用现有 MCP 客户端跑一轮
`dost_get_policy` → 点击（弹卡批准）→ `dost_release_control`，
核对返回值 `_meta` 与悬浮球/跑马灯实际状态一致。

## 5. 激进保活（2026-12-16 真机问题并入 M2）

事故复盘：M1 真机验证中虚拟屏建屏、屏上打开计算器后，Dost 进程
被 ColorOS 杀，Funnel 持续 503，虚拟屏随进程死亡，手动打开 App
才恢复。现状已有：`BridgeService` 前台服务（`specialUse` 类型，
Manifest 已声明）、`BootReceiver`（开机/覆盖安装拉起）、
`MainActivity` 内电池优化豁免申请入口、`TsSupervisor.restartTsProcess`。
缺口是：通知与真实生命周期未绑定、被杀后无自恢复、Funnel 掉线
无健康探测与重注册、保活引导不在 onboarding 主路径。

### 5.1 前台服务 + 常驻通知绑定真实生命周期

- `BridgeService` 以 `START_STICKY` 运行（核对现状，缺则补），
  前台通知不可清除（`setOngoing(true)`），内容实时反映：
  连接方、虚拟屏运行中/租约、当前档位；按钮「停止」「踢线」
  （UI-SPEC §7）。通知消失 = 服务真停了，不做假常驻。
- 服务被系统回收后由系统按 sticky 语义重启，重启路径走 §5.4 自清
  与 §5.3 重注册，不依赖用户打开 App。

验收：真机划掉最近任务、设置里强停后（强停为用户意志，不自恢复，
见 §5.3 边界）分别验证；通知按钮停止后 Funnel 不可达、
踢线后客户端需重新配对。测试：真机清单 §6。

### 5.2 电池白名单与厂商保活引导

- onboarding（M3 壳，M2 先备检测与跳转逻辑）：检测电池优化豁免
  状态，未豁免时在完成页前给出引导卡，一键跳
  `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；ColorOS 等厂商
  额外引导自启动/后台运行管理页（能深链则深链，不能则图文说明），
  跳转返回自动检测状态（同 UI-SPEC §1.4 的自动检测纪律）。
- 设置页常显保活状态行：电池豁免、通知权限、无障碍绑定、
  通知使用权绑定，任一失效给修复入口（对应 UI-SPEC §8
  「无障碍被杀后台」横幅与保活教程入口）。

验收：真机撤销电池豁免后设置页状态行变红且引导可达；
重新豁免后自动变绿。测试：真机清单 §6。

### 5.3 看门狗自恢复

- 进程内健康循环（`BridgeService` 内，30 秒一轮）：ts 进程存活、
  Funnel 注册状态、无障碍服务绑定、通知使用权绑定、虚拟屏探针
  存活。任一失效按 §5.4 策略恢复并写审计日志；连续失败退避，
  不热循环耗电。
- 进程被杀后的拉起锚点（多路冗余，按可用性叠加）：
  `START_STICKY` 系统重启、`BootReceiver`（已有）、
  周期性 `WorkManager`/`AlarmManager` 巡检拉起（选型见 §7，
  注意精确闹钟权限与厂商限制）、无障碍服务重绑时拉起
  `BridgeService`。**边界**：用户强停（force-stop）是明确意志，
  不绕过、不自恢复；自恢复只针对系统回收与厂商清理。
- 恢复后状态一致性：审批队列不跨进程恢复（进程死 = 待审批全部
  终结，客户端收到断连）；虚拟屏不恢复（§5.4 自清）；
  档位/名单/shell 开关从持久化恢复。

验收：真机 `adb shell am kill` / 厂商清理模拟后，5 分钟内
Funnel 自行恢复可达且无需打开 App；审计日志有死亡/恢复记录。
测试：真机清单 §6，含一夜待机可达性抽查。

### 5.4 Funnel 掉线重注册 + 重启自清

- Funnel 健康探测：周期性自检注册状态（本地探测 ts 节点状态，
  不依赖外部请求）；掉线触发 `TsSupervisor` 重启 ts 进程并
  重新注册，指数退避（5s→30s→120s 封顶），恢复后状态写
  `dost_get_device_state` 与常驻通知。
- 进程启动自清：清理残留虚拟屏/僵尸屏（上次进程死亡遗留）、
  过期租约、未终结审批记录；自清结果入审计日志。
  对应 UI-SPEC §8「清理僵尸虚拟屏」的手动入口，M2 先做自动版。

验收：真机飞行模式开关、杀 ts 子进程后 Funnel 自动重注册恢复；
杀进程重启后无残留虚拟屏（`dumpsys display` 核对）。
测试：真机清单 §6。

## 6. 施工顺序、CI 门禁与真机验收

顺序（每步 main 可编译、真机可跑，绞杀者模式不变）：

1. contract 增补（§2.7）单独 commit。
2. `:policy` 状态机 + §3 单测全绿（FakeDriver/FakeClock/FakePresenter）。
3. driver adapter + `FloatingUi` presenter 适配，`ApprovalGate`
   裁决逻辑删除，旧链路切到 PolicyEngine（此步真机弹卡回归）。
4. `:protocol` 抽离分发与 `_meta` 注入，`RpcDispatcher` 瘦身为
   adapter 内部实现；依赖检查上线。
5. 保活四件（§5.1–5.4），与 3/4 可并行但单独 commit。
6. CI 门禁：`:policy:test` + `:app:assembleDebug` + protocol
   依赖检查，破坏守卫/跨层依赖禁合并（重构计划既定）。
7. 打 tag `v0.1-m2`；回归 24 小时定位不了回退 `v0.1-m1`。

真机验收清单（ColorOS 一加 Ace，M1 同机）：

- [ ] Balanced 下普通点击不弹卡、敏感 App 点击弹卡、批准执行、
      拒绝不执行、10 秒不碰自动拒绝、触碰后 60 秒内可批准。
- [ ] Strict 下写操作全弹卡；Autonomous 下敏感操作不弹卡但
      自点仍被拦截；切档确认流程符合 §2.3。
- [ ] 审批等待中模型再发点击被拒（跨屏冻结）；急停清卡 +
      虚拟屏销毁 + 锁定，手动恢复后可用。
- [ ] 虚拟屏 ttl 滑动续期、断连 15 秒回收、返回值
      `active_signals` 与悬浮球/跑马灯一致。
- [ ] 保活：`am kill` 后 5 分钟内 Funnel 自恢复；飞行模式恢复后
      重注册；电池豁免状态行与引导；一夜待机后仍可达。
- [ ] MCP 端到端：外部 agent 完成「读 policy → 虚拟屏打开 App →
      点击 → release」全流程，审计日志链路完整。

## 7. 待决（开工前拍板，不阻塞 Step 3）

1. 旧 `phone_*` 工具名是否保留别名过渡：默认不保留
   （定版只用 mobile-mcp + `dost_`），代价是现有连接 prompt
   与客户端配置需同步更新（prompt 文案改名已在 M1 品牌清理中
   提及，M2 一并落）。
2. 看门狗巡检选型：`WorkManager`（省电、周期下限 15 分钟）
   vs `AlarmManager`（更快、精确闹钟权限与厂商限制）——
   倾向 WorkManager 兜底 + sticky/无障碍锚点为主，
   真机测恢复时延后定。
3. ColorOS 自启动管理页深链可用性：真机实测 Intent，
   不可用则只做图文引导。

## 8. 风险与回退

- 审批链路切换（顺序 3）是 M2 最高风险点：新旧裁决并存期
  只允许一套生效，切换 commit 单独真机回归弹卡全路径。
- driver 冻结纪律：adapter 转译发现既有 action 语义与新工具名
  不对齐时，改映射表不改实现；确需改实现先停下评估，
  不在 M2 顺手重构。
- 保活激进化的反噬：看门狗频率与退避写死上限，审计日志可查
  恢复次数；耗电异常以一夜待机抽查兜底，超标先降频不删功能。
- 每步可回退：tag `v0.1-m1` 为 M2 起点，`v0.1-m2` 为终点，
  中间 commit 均可独立 revert。
