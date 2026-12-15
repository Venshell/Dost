# Dost 需求定版（2026-12-15）

Dost = 朋友（印地语/乌尔都语）+ do sth.（do something）。开源 MIT，MCP 格式，所有 personal agent 复用。不做又一个 Agent，做所有 personal agent 的手机身体/朋友。fork 切 Dost 时整个重构，不继续堆补丁；审查 Critical/High 在重构中架构消解。

## 架构三层
- 底座：三级权限（无障碍=原版 / Shizuku ADB / root uid0）、虚拟屏（双屏预留 display_id）、悬浮球（通用可自定义、agent 传形象图、三层兜底）、MIUI 式预览小窗（双击球展开、缩放、顶部关闭收回贴边）、底部授权卡、守卫 fail-closed
- 入口：默认助手 + 快捷磁贴 + 常驻通知按钮 + 悬浮球 + Widget + App 快捷方式 + 语音唤醒（可选默认关、离线热词、状态常显），统一通道
- 感知：摄像头/麦克风/传感器 + 硬件工具面（手电/音量/亮度/振动/剪贴板/TTS 静音守卫/后台音频）；摄像头开启必须弹卡+状态常显
- 大脑：外部接入，底座中立不内置模型

## 权限与授权
- 开屏配置页选三级；授权走各自官方通道（系统设置 / Shizuku.requestPermission() / SukiSU 管理器），底座不保管授权状态
- 功能按最低够用级别实现，不许低级偷走高级通道；三级运行时真生效（非装饰）
- 授权卡三档设置：敏感询问（默认）/ 替我审批（低风险自动放行记日志）/ 完全放行（二次确认、红色提示）；全局一套，三级下完全放行额外确认；从严切松要确认
- 授权卡规则：10 秒未触碰默认拒绝，敏感类总等待上限 20 秒，触碰后 60 秒死线、每次点击卡片重置 60 秒（无总上限，靠点击续命）；RPC/relay 超时对齐不出 unknown
- 授权卡终局必消失：超时、拒绝、批准、急停、级联取消任一终局，卡片必须立即从屏幕移除，不得留僵尸卡（其点击会串到下一张卡）；policy 裁决终局统一通知 presenter 收卡，不靠 UI 自行收尾
- ask 复用授权卡底部形态与超时规则
- Stop：三击悬浮球 / 双击音量键（与上游音量键暂停对齐语义）
- get_execution_policy 可查询：档位/级别/弹卡规则/敏感名单，agent 先读边界
- 守卫：虚拟屏禁开/截图/点击自身；visible 不可用 fail-closed；shell 防读自身 prefs/配对码/relay key；敏感 App 弹卡放行
- relay 注册门禁+限额，防抢注冒充；token 每设备独立可撤销（已有）

## 状态信号纪律
- 操控跑马灯：模型确认接下来不会主动调用时自己调用方法关闭，不等超时；超时仅兜底。状态信号必须与真实操控同步
- 虚拟屏：模型用完自己调用 stop 关闭，不等空闲超时；stop 幂等

## 工具面
- 工具名只用 mobile-mcp 命名体系，独有工具同风格
- @refs 持久引用 + 增量快照；Set-of-Mark 截图可选参数默认关
- start_intent 直达（过授权档位）
- routine 无 AI 回放（失效检测+重录）；定时任务；Profile 多配置
- 不做：批量动作、委托 App 额度、Dashboard、Device Owner、内置 adb（二级=adb shell、三级=root，adb 无独占能力）

## 连接与分发
- 连接：Tailscale Funnel / 自托管 relay（Docker，境外 VPS）/ 同 Wi-Fi 直连（默认关、鉴权）；不做 Vercel/Render 一键部署
- 分发双通道：GitHub Release 预编译 APK（SHA256+签名指纹）+ 一句话自签名自构建
- App 内更新；兼容矩阵实测口径
- SECURITY.md 明说局限 + 系统限制清单写 README 前部；致谢 DroidPod 上游与参考项目；一级功能回馈上游 PR

## 小窗与推流
- 二级截图轮询 + 三级 SurfaceControl 镜像两套都做，分期先二级
- 息屏挂机：黑 overlay / root 真关屏
- 坐标：树节点点击为主，纯坐标三级 root 输入直达，校准兜底

## 待定
- UI 层 Compose vs Flutter（Flutter 可复用 grokbot_widget）
- 首版范围：M1.5 悬浮窗为 v0.1 还是等助手入口+摄像头
- 上游同步：rebase 为主（待确认）

## Neon 审查定版（2026-12-15 逐项拍板）
- 四层架构：接入协议/策略守卫（唯一拦截）/能力驱动/宿主交互壳，单向依赖
- 防自点：禁操作自身窗口、授权卡防遮挡、弹卡后模型触摸与延时操作全拒绝；跨屏全局冻结
- 通用 shell：可控开关默认关、开启明确风险；高频用法按 issue 抽受控工具
- Intent 高危拦截表，走审批
- 能力解析矩阵：动作声明 Tier 集与优先级，审计实际 Tier
- 三档改名 Strict/Balanced/Autonomous + 硬不变量（禁自身/禁密钥/摄像头麦克风 macOS 式可见指示、语音助手热词除外/急停）；语音热词状态单独常显
- 授权超时：10 秒未触碰拒绝；触碰后 60 秒死线、每次点击卡片重置 60 秒（无总上限，靠点击续命）
- 并发审批多卡堆叠、写明一连串最终目的；息屏错误码；ask 超时 60-300 秒解耦；急停锁定冷却
- 状态租约：跑马灯自动点亮、释放工具熄灭、无调用 20-30 秒强制熄；虚拟屏 ttl 180 秒、断连 15 秒回收、重启自清；返回值带 active_signals
- 小窗关闭=真实销毁虚拟屏；急停同步销毁虚拟屏+清卡+锁定
- 虚拟屏授权卡弹主屏标来源屏与目标 App；常驻不可清除通知+状态灯绑定真实生命周期
- 工具补齐：中文输入兜底链、wait_for_node、get_device_state、通知读取、风险分级；命名 mobile-mcp 核心 + dost_ 前缀
- 连接：E2EE/mTLS、配对物理确认、连接方通知踢线、局域网 TLS 指纹、自更新签名校验+渠道隔离（商店版剔除）
- UI 原生 Kotlin+Compose；上游一次性 Hard Fork+cherry-pick，不长期 rebase
- v0.1：四层+Tier1/2+虚拟屏+授权卡堆叠+悬浮球+租约+中文输入+wait+policy/state+局域网配对直连；5 条发布硬门槛（防自点跨屏冻结/租约回收/小窗关闭真销毁/跨屏卡上下文/常驻可见性）
- v0.2：root 受控原语+SurfaceControl、摄像头麦克风感知、Set-of-Mark、routine；v0.3：E2EE relay、入口全家桶
- UI 设计语言（2026-12-15 用户定）：参考 Google Material（Material You）与 MIUIX（小米 HyperOS 设计语言），Compose 实现；悬浮球/小窗/授权卡走 MIUIX 式圆角与动效，设置与向导走 Material 规范。
