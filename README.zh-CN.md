<p align="center">
  <img src="assets/logo.svg" width="220" alt="Dost logo">
</p>

<h1 align="center">Dost</h1>

<p align="center">
  <strong>你手机里的 agent 朋友。它真的会做事。</strong><br>
  一个开源、底座中立的 personal agent 手机身体，通过 MCP 接入。
</p>

<p align="center">
  <a href="https://github.com/Venshell/Dost/actions/workflows/ci.yml"><img src="https://github.com/Venshell/Dost/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Android-9%2B%20%C2%B7%20arm64-3DDC84" alt="Android 9+ · arm64">
  <img src="https://img.shields.io/badge/MCP-Streamable%20HTTP-8A2BE2" alt="MCP Streamable HTTP">
  <img src="https://img.shields.io/badge/status-v0.1%20MVP%20candidate-orange" alt="状态：v0.1 MVP 候选">
</p>

<p align="center">
  <a href="#快速开始"><strong>快速开始</strong></a> ·
  <a href="#它能做什么">它能做什么</a> ·
  <a href="#权限模型">权限模型</a> ·
  <a href="#架构">架构</a> ·
  <a href="#安全">安全</a> ·
  <a href="#路线图">路线图</a> ·
  <a href="README.md">English</a>
</p>

Dost（दोस्त，印地语/乌尔都语的“朋友”）给 personal agent 一副能在真实
Android 手机上工作的手、眼睛和护栏。把名字换一种读法，它也是一条指令：
**do sth.**——去做点什么。

Dost **不是又一个 agent，也不内置模型**。它是可供 MCP agent 复用的手机侧
身体：读屏、操作 App、回复通知、在隔离的虚拟屏上干活；同时用户能看见它
在做什么、批准敏感动作，或者随时叫停。

> [!WARNING]
> **v0.1 目前是 MVP 候选，仍在积极开发，不是稳定版。** 现在还没有稳定的
> 预编译 APK，请从源码构建；把 agent 配对到装有重要账号的手机前，先读
> [SECURITY.md](SECURITY.md)。最稳妥的试用方式是使用备用机或专用机。

## 它能做什么

配对完成后，直接用自然语言给 agent 下任务。最终能完成到什么程度，取决于
手机上的 App、账号、权限级别和授权档位。

| 你可以这样说 | Dost 提供什么 |
| --- | --- |
| “我不在的时候错过了什么？” | 读取并汇总最近的通知。 |
| “回复他，我晚十分钟到。” | App 支持时，通过通知的快捷回复直接发送。 |
| “打开计算器算一下。” | 启动 App、读取无障碍树、精准点击节点、输入、滑动并核对结果。 |
| “别占用我的屏幕，检查一下这个 App。” | 在独立虚拟屏上运行，拥有自己的树、输入、截图和预览小窗。 |
| “发送或付款前先给我看。” | 按你选择的档位，把敏感动作送到手机上的授权卡。 |
| “我开车时把你自己的权限收紧。” | agent 可以自主降级授权档位；放宽只能由你在 App 里完成。 |

## 为什么做 Dost

多数手机操控方案都要二选一：要么 agent 抢占你正在用的屏幕，要么电脑必须
一直通过 ADB 连着。Dost 选择另一组默认条件。

- **身体，不是大脑**——Muse、Gemini、Claude、OpenCode 或其他 MCP 客户端
  都可以接入。Dost 不绑定由哪个模型思考。
- **虚拟屏隔离**——启用 Shizuku 后，App 可以运行在隐藏的虚拟屏上，不碰
  主屏。你可以通过悬浮预览查看、接管、交回，或直接销毁会话。
- **最小权限优先**——无障碍、Shizuku、root 是三档独立能力。工具声明自己
  可用的级别，运行时选择最低够用的一档。
- **风险出现在哪里，批准就出现在哪里**——Strict / Balanced / Autonomous
  三档决定何时弹卡；卡片无人触碰时默认拒绝，弹卡期间所有屏幕的自动化
  输入都被冻结。
- **状态可见，不靠感觉**——悬浮球、操控跑马灯、预览小窗和常驻通知都绑定
  真实生命周期。agent 完成、沉默或断连后，租约会释放操控状态。
- **认真处理手机细节**——优先读紧凑的无障碍树、节点级点击、中文/Unicode
  输入兜底、通知回复、敏感 App 守卫，以及针对国产 ROM 后台策略的自愈保活。

## 快速开始

### 要求

- 一台 **arm64、Android 9+** 手机。主屏截图需要 Android 11+。
- 一个 [Tailscale](https://tailscale.com) 账号，用于当前支持的远程连接；
  tailnet 需要开启 MagicDNS、HTTPS 证书和 Funnel。
- 一个支持远程 **Streamable HTTP** MCP 的客户端，可使用 OAuth 或 Bearer
  token。
- 可选：[Shizuku](https://shizuku.rikka.app/)，用于虚拟屏和二、三级能力。
  开始使用并不要求 root。

### 从源码构建

需要 JDK 17、[`tsfunnel/go.mod`](tsfunnel/go.mod) 声明的 Go 版本，以及带
platform/build-tools 36 的 Android SDK。通过 `ANDROID_HOME` 或
`local.properties` 告诉 Gradle SDK 的位置。

```bash
git clone https://github.com/Venshell/Dost.git
cd Dost

# 构建 Android/arm64 的内嵌 Go 隧道。
mkdir -p driver/src/main/jniLibs/arm64-v8a
(
  cd tsfunnel
  CGO_ENABLED=0 GOOS=android GOARCH=arm64 \
    go build -trimpath -ldflags="-s -w" \
    -o ../driver/src/main/jniLibs/arm64-v8a/libtsfunnel.so .
)

# 构建 debug APK。
./gradlew :app:assembleDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。安装到手机后，按 App
内 onboarding 完成设置。

### 配对 agent

1. 选择权限级别，只授予该级别需要的权限。
2. 在 Dost 中登录 Tailscale，等待 Funnel 入口就绪。
3. 复制 Dost 生成的**连接提示词**并交给 agent。其中包含一次性配对链接，
   15 分钟内有效。
4. 在手机上批准配对卡。agent 会拿到 MCP URL 和自己的 access token；
   不要把 token 粘贴到公开 issue 或日志里。
5. 先让 agent 调用 `dost_get_device_state` 和 `dost_get_policy` 核对连接与
   边界，再让它真正操控手机。

第一个任务不妨无聊一点：

> 打开我手机上的计算器，计算 123 × 456，并把结果读回来。

## 权限模型

Dost 把**手机允许什么**和**什么时候必须由用户批准**分开。两者都重要，
也不能交给模型靠自觉遵守。

### 能力级别

| 级别 | 后端 | 解锁什么 |
| --- | --- | --- |
| **一级 · 无障碍** | Android 无障碍 + 通知使用权 | 主屏读树/截图/输入、启动 App、通知读取与快捷回复。不需要 Shizuku 或 root。 |
| **二级 · Shizuku** | Shizuku 以 shell 身份运行（uid 2000） | 一级全部能力，加上虚拟屏、UI dump、Unicode 输入兜底和可选 shell 工具。 |
| **三级 · Root** | Shizuku 以 root 身份运行（uid 0） | 真正需要 uid 0 的最高风险能力，以及更强的保活。普通工作不会悄悄走 root。 |

### 授权档位

| 档位 | 行为 |
| --- | --- |
| **Strict（严格）** | 写操作先询问。 |
| **Balanced（均衡，默认）** | 普通工作直接执行，敏感动作询问。 |
| **Autonomous（全自动）** | 不弹授权卡，但仍受下方硬不变量约束。 |

授权卡 10 秒无人触碰就默认拒绝；触碰后以 60 秒为单位续命。卡片除了显示
agent 写的目的，还会显示不可变的工具名和目标包名——一句好听的标题不能
当作证据。

agent 可以调用 `dost_downgrade_policy` 收紧自己的档位，但不能放宽；
放宽只能由用户在 Dost 中完成。

## MCP 工具面

当前契约公开 **35 个工具**。已有共同概念时沿用 mobile-mcp 命名核心；
虚拟屏工具使用 `vdisplay_*`，Dost 特有的操控与安全操作使用 `dost_*`。

| 分组 | 工具 |
| --- | --- |
| 设备与策略 | `dost_get_device_state`、`dost_get_policy`、`dost_downgrade_policy`、`dost_release_control`、`dost_ask` |
| 主屏 | `mobile_snapshot`、`mobile_screenshot`、`mobile_click`、`mobile_type`、`mobile_swipe`、`mobile_pinch`、`dost_clipboard`、`wait_for_node`、`mobile_press_button`、`mobile_list_apps`、`mobile_open_app`、`dost_open_url`、`start_intent` |
| 通知 | `dost_get_notifications`、`dost_reply_notification` |
| 虚拟屏 | `vdisplay_create`、`vdisplay_status`、`vdisplay_open_app`、`vdisplay_tree`、`vdisplay_screenshot`、`vdisplay_click`、`vdisplay_swipe`、`vdisplay_type`、`vdisplay_key`、`vdisplay_wait`、`vdisplay_stop` |
| 可选 Shizuku 工具 | `dost_shell`、`dost_ui_dump`、`dost_input_text` |
| 形象与存在感 | `dost_set_floating_icon` |

客户端契约记录在 [`contract/`](contract/README.md)。工具、事件或 schema
发生变化时，契约与两端实现必须一起修改；CI 会把漂移视为失败。

## 架构

```mermaid
flowchart LR
    Agent["Personal agent<br/>任意 MCP 客户端"]
    Tunnel["tsfunnel (Go)<br/>Tailscale Funnel · 配对 · MCP 入口"]
    Protocol["protocol<br/>路由 · 会话 · 租约"]
    Policy["policy<br/>级别 · 授权 · 守卫"]
    Driver["driver<br/>无障碍 · Shizuku · 虚拟屏"]
    Phone["Android Apps<br/>主屏 + 虚拟屏"]
    Shell["app-ui (Compose)<br/>向导 · 悬浮球 · 预览 · 授权卡"]

    Agent -->|"HTTPS · Streamable HTTP"| Tunnel
    Tunnel -->|"密封本地链路"| Protocol
    Protocol --> Policy
    Policy --> Driver
    Driver --> Phone
    Shell -. "状态 + 用户决定" .-> Policy
```

Android 侧是单向依赖的 Gradle 多模块工程：

| 模块 | 职责 |
| --- | --- |
| `:core-contract` | 纯 Kotlin 的工具定义、级别、风险等级、错误码与接口。 |
| `:policy` | 唯一守卫拦截点：授权状态机、租约、急停和硬不变量。纯 JVM，可快速单测。 |
| `:protocol` | MCP 路由、会话与租约处理；禁止依赖 `:driver`。 |
| `:driver` | 无障碍、Shizuku、虚拟屏、截图、输入、通知和保活。 |
| `:app-ui` | Kotlin/Compose onboarding、设置、悬浮球、预览和授权界面。 |
| `:app` | 唯一组装层：依赖接线和 Android Service 宿主。 |
| `tsfunnel/` | Go 实现的 Tailscale Funnel、配对、OAuth/token 与 MCP 入口，CI 从源码重建。 |

这种切分是有意的。新工具不能因为找到一个顺手的 driver 调用，就绕过
policy 层。

## 安全

Dost 会给 agent 真实的手机控制权。安全模型同时写明硬不变量和已知局限，
完整版本见 [SECURITY.md](SECURITY.md)。

所有授权档位下都成立的硬不变量：

- agent 不能操作 Dost 自己的窗口、授权卡、设置或悬浮球。
- 授权卡等待决定期间，主屏和虚拟屏的自动化输入全部冻结。
- 配对密钥和 Dost 自身的敏感屏幕内容不会通过工具面暴露。
- 通用 shell 工具**默认关闭**。在 root 级别，它实际上等于整机访问权；
  开启它必须是知情选择，而不是一个无害的便利开关。
- 物理急停会清除待处理授权、销毁虚拟屏，并锁定操控，直到用户恢复。

已知局限也是设计记录的一部分，而不是小字免责：提示注入不能只靠手机身体
解决；后台存活取决于 ROM；虚拟屏预览目前是轮询式，不是原生帧率推流；
现有 relay 路径尚未端到端加密。E2EE relay 落地前，优先使用 Tailscale
Funnel。

## 路线图

- [x] 四层 Android 架构与纯 JVM policy 核心
- [x] 通过 MCP 感知和操控主屏
- [x] 带预览、接管、租约与空闲回收的虚拟屏
- [x] 三档能力级别与三档授权策略
- [x] 通知读取与快捷回复
- [x] 英文、简体中文、韩文界面
- [ ] 完成 v0.1 真机验收，发布带校验和的签名 APK
- [ ] Compose overlay 等价性验证后删除旧 View 界面
- [ ] **v0.2：**受控 root 原语、SurfaceControl 推流、带硬件可见指示的
      摄像头/麦克风感知
- [ ] **v0.3：**E2EE 自托管 relay 与完整入口集合（助手、磁贴、Widget、
      语音唤醒）

路线图表示方向，不承诺发布日期。

## 文档

设计文档目前主要使用中文；若文档与实现不一致，以代码、契约和安全模型
为准。

| 文档 | 内容 |
| --- | --- |
| [SECURITY.md](SECURITY.md) | 威胁模型、硬不变量、授权模型与已知局限 |
| [contract/README.md](contract/README.md) | Go/Android 契约，以及 MCP 记录输出的更新方式 |
| [docs/REQUIREMENTS.zh-CN.md](docs/REQUIREMENTS.zh-CN.md) | 产品需求与已定版的设计决策 |
| [docs/REFACTOR-PLAN.zh-CN.md](docs/REFACTOR-PLAN.zh-CN.md) | 四层模块边界与迁移计划 |
| [docs/UI-SPEC.zh-CN.md](docs/UI-SPEC.zh-CN.md) | onboarding、授权卡、悬浮球、预览与动效 |
| [docs/LEGACY-UI-REMOVAL.zh-CN.md](docs/LEGACY-UI-REMOVAL.zh-CN.md) | 删除旧 View 界面的条件与顺序 |

## 开发

运行与 CI 相同的核心检查：

```bash
(
  cd tsfunnel
  go vet ./...
  go test ./...
)

./gradlew :policy:test :protocol:test :app:assembleDebug
```

CI 还会检查 `:protocol` 与 `:policy` 不能伸手进入 `:driver`，并从 Go 源码
重建 `libtsfunnel.so`，不信任仓库里预置的二进制。

## 参与贡献

v0.1 硬化阶段，真机报告尤其有价值。提交 issue 时请包含：

- 手机型号、Android 版本和 ROM；
- 权限级别与授权档位；
- 连接方式；
- 行为开始偏离预期的工具或界面；
- 最小复现步骤。

分享日志前，删除配对链接、token、通知内容和私人截图。安全漏洞请按
[SECURITY.md](SECURITY.md) 处理，不要公开贴出可利用细节。

## 致谢

Dost 起源于 HyunSeob 的 [DroidPod](https://github.com/HyunSeob/droidpod)
骨架（MIT），包括后来成为 `tsfunnel/` 的 Go 隧道血统。感谢上游。
设计参考包括 mobile-mcp、phone-agent、Familiar、DroidClaw 与 MaaMeow；
参考不代表复制代码或获得背书。

Dost 与 OpenAI 及其 Dots agent、Anthropic、Google、Meta、Tailscale 均无
隶属关系。产品名称归各自所有者。

## 许可证

[MIT](LICENSE) © 2026 Venshell。

Tailscale、Shizuku 等第三方组件仍遵循各自的许可证。
