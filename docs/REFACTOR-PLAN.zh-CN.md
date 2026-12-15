# Dost 重构执行计划（2026-12-15 定版）

路线：fork 骨架为底 + 四层重构，不从 0 写。铁律：冻结驱动内部逻辑，
只做接口封装与安全拦截；四层解耦完成前禁止新增业务特性。
绞杀者模式：每步 main 可编译、真机可跑，严禁长分支大改。

## 模块切分（Gradle 多模块硬隔离，非包名约定）

- :core-contract（com.dost.contract，纯 Kotlin 零 Android）：工具定义、
  错误码、策略枚举、Driver/PolicyExecutor 接口、状态流数据类
- :policy（com.dost.policy，仅依赖 contract，纯 JVM）：守卫状态机、
  审批队列、防自点、Intent 黑名单、滑动租约、急停；毫秒级单测
- :driver（com.dost.driver，仅依赖 contract）：无障碍/Shizuku/虚拟屏/
  中文输入/截图轮询；不感知协议、不弹 UI、不做裁决
- :protocol（com.dost.protocol，仅依赖 contract）：MCP Server、工具路由、
  局域网 TLS/配对、_meta 租约注入；严禁依赖 :driver，只能交 PolicyExecutor
- :app-ui（com.dost.ui，仅依赖 contract）：Compose 悬浮球/授权卡/小窗/向导；
  只消费 StateFlow 回传动作
- :app（com.dost.app，依赖全部）：唯一组装层，DI 与 Service 宿主壳

## 迁移顺序（6 步，每步验收）

1. 多模块骨架 + 固化 contract（错误码/接口定死）。验收：assembleDebug
   通过，原 fork 功能不受影响。
2. 原样抽离 :driver，Adapter 包接口；AccessibilityService 入口留在 :app
   薄壳转发（防改包名失效）。验收：真机虚拟屏/树/node 点击/中文输入全过。
3. 新写 :policy + 安全单测（FakeDriver）。验收：:policy:test 全绿，覆盖
   自点拦截、跨屏冻结、触碰 60 秒上限、断连 15 秒回收、急停清队列。
4. 抽离 :protocol 切断直连。验收：依赖检查无 protocol->driver；真实 MCP
   调用日志见 Protocol->Policy->Driver 链路。
5. :app-ui 渐进 Compose 化：向导 -> 授权卡 -> 悬浮球/跑马灯/急停 -> 小窗。
   验收：旧 View 清空；小窗关闭销毁虚拟屏；急停锁定。
6. 安全传输与 Manifest 审计：Wi-Fi 配对+TLS、清权限死代码、Actions 出包。
   验收：Manifest 无 CAMERA/RECORD_AUDIO/REQUEST_INSTALL_PACKAGES。

## 守卫状态机

IDLE -> ACTIVE_EXECUTION -> AWAITING_APPROVAL -> 回 ACTIVE/IDLE；
任意状态急停 -> ESTOP_LOCKED，手动恢复/新会话才回 IDLE。
- 写操作抢执行锁；审批期间跨屏冻结；并发审批多卡堆叠（上限 5），
  拒绝队头级联取消同批，卡面写明最终目的
- 硬不变量前置拦截：自身包名、自身组件/高危设置 Intent
- 超时双时钟：10 秒（敏感 20、ask 60-300）；触碰切 60 秒上限、每次
  触碰刷新；批准瞬间校验 request_id 未取消且非急停态
- 双租约：跑马灯 25 秒无调用熄灭；虚拟屏 180 秒滑动、断连 15 秒销毁
- 息屏分流：高优先通知 + ERR_APPROVAL_TIMEOUT_SCREEN_OFF

## 里程碑（约 3-4 周）

- M1 骨架与驱动隔离（Step1-2）：真机虚拟屏/点击/中文输入 10/10 零崩溃
- M2 守卫核心闭环（Step3-4）：policy 单测全绿、无越权依赖、MCP 端到端
- M3 Compose 交互壳（Step5）：防遮挡、小窗关闭 1 秒销毁、急停锁定、
  挂机 2 小时无泄漏
- M4 v0.1 发版（Step6）：无敏感权限、外部 agent 完整任务、Actions 出包

## 风险与回退

- Compose Overlay 需自备 Lifecycle 容器（OverlayComposeHost）
- 改包名丢无障碍/Shizuku 绑定：Service 组件名不动、薄壳转发
- 小窗截图轮询：后台协程+复用 Bitmap，5-10 FPS 节流推送
- 驱动回归：M1-M2 禁改 driver 内部算法
- 每里程碑打 Tag v0.1-m1..m4，回归 24 小时定位不了回退上一 Tag
- M3 保留 USE_COMPOSE_OVERLAY 双轨开关，验收后删旧 View
- M2 起 CI 门禁：:policy:test + assembleDebug，破坏守卫/跨层依赖禁合并
