# 旧版 View 界面清除计划

> 状态：计划（2026-12-16）。只写计划，未删任何代码。
> 前提：M3 Compose 壳已落地（onboarding / 主界面 / 设置 / 授权卡预览），
> 旧 View 界面以双轨形式保留作回退。清除的时机由验收条件决定，不由版本号决定。

## 1. 现状盘点

### 1.1 旧 View 界面清单（driver 模块）

| 文件 | 行数 | 职责 | Compose 对应物 | 可删性 |
|---|---|---|---|---|
| `driver/MainActivity.java` | 2241 | 旧设置/状态主界面（上游壳）：权限清单、配对码、连接 prompt、档位/级别设置 | `app-ui` Onboarding + Home + Settings | 验收后整删 |
| `driver/MainUi.java` | 494 | 旧界面控件工厂（行、开关、按钮的程序化 View 构建） | Compose 组件（Components.kt） | 随 MainActivity 删 |
| `driver/SetupExtras.java` | 36 | 旧 setup 流程的 intent extras 常量 | onboarding 状态机 | 随 MainActivity 删 |
| `driver/UiStrings.java` | 315 | 旧界面文案表 | app-ui 文案 / strings 资源 | 部分保留：被 Alerts/TsEvents/BridgeService 引用的通知文案先迁出再删 |
| `driver/FloatingUi.java` | 1543 | 悬浮球、预览小窗、授权卡的 **View 实现**，同时是 policy 的 `ApprovalPresenter` | app-ui ApprovalCard.kt 目前仅预览组件，**尚无 Compose overlay 实现** | 最后删：Compose overlay 落地并验收后 |
| `driver/AgentOverlay.java` | 1585 | 跑马灯边框、操控指示 overlay（View 实现） | 无 Compose 对应物 | 与 FloatingUi 同批或保留为驱动层 overlay（见 §4 决策点） |

注意区分：`FloatingUi` / `AgentOverlay` 不是「旧界面」而是**当前唯一实现**——
悬浮球、授权卡、小窗、跑马灯今天全部跑在 View 上。清除计划对它们是
「先有 Compose 替代实现，再删 View」，不是直接删。

### 1.2 双轨开关现状

- `Prefs.KEY_USE_COMPOSE_OVERLAY`（`use_compose_overlay`，默认 `false`）：
  设置页有开关（Settings.kt），状态经 `DostHost.Snapshot.useComposeOverlay` 透传。
- **开关目前只存状态、不切实现**：`DostHost` 注释明说
  "state only until the Compose overlay lands"。overlay 仍恒为 View 实现。
- 旧界面入口：设置页「打开旧版界面」→ `onOpenLegacyUi` →
  `com.dost.driver.MainActivity`（manifest 中 `exported=false`，非 launcher 入口）。
  Compose 入口 `com.dost.app.MainActivity` 是唯一 LAUNCHER。

### 1.3 旧界面仍在承担、Compose 尚未覆盖的功能

删之前必须逐项确认 Compose 侧已有等价物（M3 已知缺口）：

- 配对页 QR 码绘制（Compose 侧未画，只有配对码文本）。
- 悬浮球选图后接球渲染（Compose 侧只存 URI）。
- 活动日志页（Compose 侧占位）。
- Hero 连接判据（Compose 侧暂以 hostname 配置代替，文案「等待连接」）。
- BridgeService 启动路径：旧 MainActivity 在 onCreate/onResume 拉起服务；
  Compose 入口必须等价承担（m3.2 修复项），否则删旧界面 = 服务起不来。

## 2. 清除条件（全部满足才进入删除阶段）

### 2.1 Compose 验收项（真机，覆盖安装后逐项过）

- [ ] **授权卡防遮挡**：弹卡后模型一切触摸/延时操作被拒；卡被其他窗口遮挡时不可点穿；
      两键、终局必消失、10 秒未触碰拒绝、触碰后 60 秒死线点击重置，行为与 View 版一致。
- [ ] **预览小窗**：双击球展开、缩放跟手、顶部关闭钮收回；**关闭小窗 = 真实销毁虚拟屏**
      并返回 `ERR_VDISPLAY_TERMINATED_BY_USER`，1 秒内完成。
- [ ] **急停**：三击悬浮球、双击音量键（不拦截正常调音量）在 ColorOS 上均可触发；
      急停清卡 + 锁定 + 销毁虚拟屏；3 秒冷却后手动恢复路径可用。
- [ ] **onboarding 门控**：无障碍 / 通知访问 / 悬浮窗 / Shizuku / root / Tailscale 配对
      均为真实可点授权步骤；**检测到对应档位权限前，下一步不可达**；
      从系统设置返回后状态自动刷新打勾；断点恢复正常。
- [ ] **真机挂机**：挂机 2 小时无内存泄漏、无 overlay 窗口残留；
      `am kill` 后秒级自恢复；覆盖安装后授权卡可直接弹出（presenter 自愈不回归）。
- [ ] **通知三态**：未授权 / 已授权未连接 / 已连接在状态页正确呈现，
      已授权未连接不画健康（琥珀警告 + issues 条目）。
- [ ] **敏感名单三态**真机弹卡：ALWAYS_ASK 恒弹、FORBIDDEN 直拒。
- [ ] 深浅主题、最大字号、小屏/横屏截帧自查通过（UI-SPEC 未验项清零）。

### 2.2 功能等价项

- [ ] §1.3 五项缺口全部补齐或明确决定放弃（放弃需在本文记录理由）。
- [ ] Compose overlay 实现落地，`use_compose_overlay=true` 时球/卡/小窗走 Compose，
      且真机连续使用无回归（建议至少一个完整版本周期默认开）。
- [ ] 提示文案清理完成：界面自明，不靠说明文字（2026-12-16 定版原则）。

### 2.3 不满足时的纪律

任一验收项未过，旧界面保留、双轨开关保留、设置页旧版入口保留。
不因「看起来能用」提前删；删除不可逆性高于保留成本（旧界面约 2800 行，
不参与运行时热路径）。

## 3. 分步删除顺序

每步独立 commit、可单独回退；每步后跑 §3.6 回归集。

### Step 1：断入口（风险最低，先做）

- 设置页删「打开旧版界面」行，删 `onOpenLegacyUi` 回调链
  （Settings.kt → DostApp.kt → app MainActivity.kt）。
- manifest 保留 `driver.MainActivity` 声明一版（防已装版本快捷方式/深链残留），
  下一版再删声明。
- 回退点：revert 本 commit 即恢复入口。

### Step 2：删旧主界面

- 删 `driver/MainActivity.java`、`MainUi.java`、`SetupExtras.java`；
  manifest 删 `driver.MainActivity` 声明。
- `UiStrings.java`：先把 Alerts / TsEvents / BridgeService / AndroidStrings
  引用的通知与状态文案迁到 strings 资源或 driver 内部常量，再删文件；
  迁移动作单独 commit，与删除分开。
- 检查 `DostHost` 中为旧界面保留的兼容方法（如服务启动兜底注释所指路径），
  确认 Compose 入口已等价承担后删除。
- 回退点：Step 1 的 commit；旧界面代码可从 git 历史整文件恢复。

### Step 3：Compose overlay 转正

- `use_compose_overlay` 默认改 `true`，发一版观察；
  无回归后删开关：Prefs key、DostHost snapshot 字段、Settings 开关行。
- 此步不删 View overlay 实现，只断选择权。
- 回退点：开关默认值 commit；出问题改回 `false` 即回 View overlay（实现还在）。

### Step 4：删 View overlay 实现

- 删 `FloatingUi.java` 的 View 渲染部分；`ApprovalPresenter` 接口实现
  切换为 Compose overlay 的 presenter（接口在 core-contract，不动）。
- `AgentOverlay.java` 按 §4 决策：或 Compose 化后删，或降级为驱动层
  纯 overlay 工具保留（跑马灯不承载交互，Compose 化收益低）。
- 删 GrokBotData 中仅 View 球使用的渲染数据（若 Compose 球不用）；
  BSD-3 署名随数据去留同步处理。
- 回退点：Step 3 完成时的 tag；此步是全计划风险最高一步，
  单独发版、真机全量回归后再继续。

### Step 5：清尾

- 删双轨相关注释、文档（UI-SPEC/REFACTOR-PLAN 中 dual-track 段落标注已完成）。
- 全仓 grep `legacy` / `use_compose_overlay` / `MainUi` 确认零残留。
- 打 tag（如 `v0.1-legacy-ui-removed`）标记清除完成。

### 3.6 每步回归集

- 单测：`:policy:test`、`:protocol:test` 全绿；
  构建：`gradle-fixed.sh ./gradlew :app:assembleDebug`，CI 绿。
- 真机冒烟（每步必跑）：覆盖安装 → 打开 App 服务自启 → Funnel 重连 →
  触发授权卡批准执行 → 虚拟屏建/停 → 急停与恢复。
- Step 4 额外：§2.1 全部验收项重跑一遍。

## 4. 待决策点（删除前拍板）

1. **AgentOverlay 去留**：跑马灯/操控指示无交互，Compose 化纯为统一技术栈；
   保留 View 实现则 driver 仍带 overlay View 代码，但风险为零。建议保留，
   在 Step 4 时改名为驱动层 overlay 工具并注明非旧界面。
2. **活动日志页**：Compose 占位页是补实还是连占位一起删（底座不越界原则下，
   活动记录只保留 App 本地日志——补实需先定日志范围）。
3. **配对 QR**：补画 QR 还是只留配对码文本（局域网配对进 v0.1 范围时再定）。

## 5. 风险与回退总则

- 每步一个 commit、每步可 revert；Step 3 前任何问题都可切回 View overlay，
  Step 4 后回退靠 tag 整版回滚。
- 删除与功能改动不混 commit；文案迁移、开关删除、文件删除分开。
- 真机验收不过不进下一步；验收记录（截图/日志）附在对应 commit 或 PR 描述。
