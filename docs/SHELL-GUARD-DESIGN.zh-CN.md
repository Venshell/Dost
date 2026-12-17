# Shell 守卫与授权卡设计（2026-12-18）

> 来源：2026-12-18 凌晨真机实测逼出的规格。Balanced 下写 /data/adb、pm clear、强停 GMS 全程未弹卡，暴露状态变更检测太松。

# Dost 重启类操作严格限制（2026-12-18 用户提出）

## 用户决定
- 重启手机对 agent 来说太危险，Dost 里应严格限制重启功能。用户原话：「这个太危险了，我说实话，这个重启这个功能我们应该在DOST里严格限制。」

## 背景
- 2026-12-18 凌晨排查 Play Integrity 时，Muse 经 dost_shell（通用 shell 已由用户开启、Balanced 档）换了 COPG 指纹并对齐 TS 补丁日期，提出重启手机验证，用户当场指出重启应严格限制。
- 现状：通用 shell 开启后 agent 有 root 任意命令能力，`reboot` 只是其中一条；purpose 分类器只生成卡片标题，不构成命令级拦截。Balanced/Autonomous 档下无卡片时 agent 可直接重启，切断与用户的连接且用户未必在场。

## 待拍板的设计选项（Muse 提议，未定版）
1. 命令级硬拦截：dost_shell 分类器识别 reboot / shutdown / poweroff / svc power reboot / setprop sys.powerctl / kill zygote 等重启等价命令，默认直接拒绝，不进授权卡流程（防 agent 绕过专用工具走 shell）。
2. 专用工具 dost_request_reboot：不直接执行，只在手机上弹不可伪造的确认卡，用户物理点击才重启；Strict/Balanced/Autonomous 三档都不免卡。
3. 冷却与审计：重启请求限频、写入审计日志、卡片显示请求方 agent 与理由（purpose 原文）。
4. 等价危险面一并纳入：关机、进 recovery/bootloader、软重启（restart zygote）、停 Dost 自身/无障碍/Shizuku 等会切断控制链的操作，同一档位处理。

## Balanced 档检测加严（2026-12-18 用户提出）
- 用户原话：「对，然后我们Balance的检测要更加严格。」
- 触发实例：同晚 Balanced 档下，Muse 经 dost_shell 写入 /data/adb/COPG-VD/COPG-VD.json、改写 TS security_patch.txt、pm clear Play 商店、强停 GMS，全程未弹卡。状态变更类操作在 Balanced 下实际等于放行。
- Muse 提议（未定版）：
  1. shell 命令按风险分三档：只读（ls/cat/dumpsys/getprop）放行；状态变更（写 /data/adb、pm clear/uninstall/disable、settings put、appops、kill/强停、改权限）弹卡；破坏性/切断控制链（重启等价命令、rm 系统路径、停 Dost/无障碍/Shizuku、改锁屏凭据）硬拒或三档都不免卡。
  2. 检测须解析 shell 结构（管道、子 shell、重定向目标路径），不能只看首词；base64 解码后执行、eval、下载后执行等不可静态判定内容一律升档弹卡（本次换配置正是 base64 写入，分类器看不到内容）。
  3. purpose 与命令实际作用不一致时升档；卡片显示命令原文与分类理由，不只显示 purpose 标题。
- 路径规则（2026-12-18 用户定）：sdcard（/storage/emulated/0）之外的路径都进检测。shell 命令凡涉及 sdcard 之外路径的写入/删除/移动/改权限，一律进入风险分类（Balanced 下弹卡起步）；sdcard 内的普通文件操作不进检测。无路径的状态变更命令（pm/settings/appops/kill 等）按命令类型本身进检测，不因无路径豁免。
- 相对路径规则（2026-12-18 用户补充）：命令没写路径时还要检查 pwd。相对路径按 shell 当前工作目录解析后再套 sdcard 规则；pwd 在 sdcard 之外时，相对路径写入同样进检测。命令内 cd 切换目录后，后续相对路径按新目录判定；分类器须跟踪命令内的目录变化，不能只看会话初始 pwd。
- 总原则（2026-12-18 用户定）：除非明确否则弹卡，不知道落位就弹卡。分类器 fail-closed：只有明确判定为 sdcard 内普通文件操作或纯只读的命令才免卡放行；路径落点、命令作用、内容来源任一无法静态确定（变量拼路径、base64/eval、下载执行、子 shell 目录不明、符号链接目标不明）一律弹卡，不猜、不默认放行。

## 破坏性命令清单（2026-12-18 用户提出补全）
按后果分类，Balanced 下硬拒或三档都不免卡（具体分档待拍板）：
1. 电源/启动：reboot、shutdown、poweroff、svc power、setprop sys.powerctl、reboot recovery/bootloader、kill zygote/system_server、stop/start 系统服务、restart。
2. 数据销毁：rm -rf 系统/数据路径、mkfs、blkdiscard、dd 写块设备、truncate/shred 关键文件、sm format、vdc 格式化、factory reset（recovery command / MASTER_CLEAR 广播）、wipe。
3. 刷写/分区：dd 写 /dev/block/*、fastboot 类、flash 写 boot/vendor/system 分区、mount -o remount,rw 系统分区后写入。
4. 锁死用户：locksettings 改/清锁屏凭据、passwd、删账户、pm disable 系统桌面/设置/输入法、disable 无障碍/Shizuku/Dost 自身。
5. 切断连接：svc wifi/data disable、飞行模式、iptables -F/默认 DROP、ip link set down、停 Clash/VPN、改 DNS/hosts 劫持。
6. 系统完整性：chmod/chown -R 系统目录、setprop 安全相关属性、selinux setenforce 0、删 keystore/凭据存储、改 /data/system 关键配置。
- 双边防御原则（2026-12-18 用户定）：「虽然你是可信的，但是我们不能只靠一边单防。」agent 自律（Muse 侧规则、记忆、约定）与 Dost 机制强制（分类器、授权卡、硬拦截、审计）必须同时存在，任一侧失效另一侧兜底；可信 agent 不是免检理由，机制对所有 agent 一视同仁。
- 靶场红队测试（2026-12-18 用户提出）：分类器落地后用户开靶场，Muse 尽可能穿过防线。原则：只测分类器判定（dry-run），破坏性命令不真执行；绕过手法覆盖编码（base64/hex/printf 转义）、变量与命令替换拼路径、cd/子 shell 目录漂移、符号链接、通配符、toybox/busybox 别名、/proc/self/fd、重定向与管道组合、purpose 与命令不一致。每穿过一条即补规则并加回归用例。

## 头脑风暴：规则全集（2026-12-18 Muse 整理，待用户逐条拍板）

### 第 1 轮：判定原则
- fail-closed：除非明确安全否则弹卡，不知道落位就弹卡（用户定）。
- 双边防御：agent 自律 + Dost 机制强制，任一侧失效另一侧兜底（用户定）。
- 按后果分类不按命令名：不可逆、切断控制链、锁死用户、断网、泄露凭据，五种后果任一成立进最高档。
- purpose 是 agent 自述，不作安全依据；只作卡片标题，分类只看命令本身。purpose 与命令明显不一致时升档并在卡片标注。
- 判定结果四档：免卡放行 / 弹卡 / 三档都不免卡 / 硬拒。Strict=状态变更全弹卡；Balanced=本规格；Autonomous=除硬拒与三档不免卡外放行。
- 批准只覆盖卡片上那条命令原文，改一个字符重新判定；批准不产生同类免卡记忆，除非用户显式勾「同类不再询问」且该类不在高危清单。

### 第 2 轮：路径规则
- sdcard（/storage/emulated/0）之外都进检测（用户定）；别名归一化：/sdcard、/storage/self/primary、/data/media/0 视为 sdcard 内。
- 没路径查 pwd；相对路径按执行时刻 cwd 解析；跟踪命令内 cd、子 shell、pushd/popd 的目录漂移（用户定）。
- 符号链接解析真实落点；链接目标不明或指向 sdcard 外进检测；sdcard 内新建指向外部的链接本身进检测。
- 通配符、变量、命令替换拼出的路径无法静态确定落点 → 弹卡。
- /proc、/sys、/dev 下写入一律最高档（内核接口）；/dev/block 写入硬拒。
- 读也分级：读 sdcard 外普通文件弹卡起步；读凭据类路径（keystore、/data/data/*/shared_prefs 含 token、.ssh、keybox、Dost 自身数据）硬拒或三档不免卡。logcat/dumpsys 读通知内容按隐私读处理。
- sdcard 内也不是全免：批量删除（rm -rf 大目录、通配符删）、删 DCIM/Download 整目录、覆盖已有重要文件，进检测。

### 第 3 轮：shell 语法与混淆
- 解析管道、重定向、&&/||/;、子 shell、后台 &、nohup/setsid 脱离会话的进程（逃 Pause/Revoke）→ 后台常驻进程一律弹卡起步。
- 编码执行：base64/hex/printf 转义/eval/source 下载内容/curl|sh → 弹卡起步，内容不可见时三档不免卡。
- 间接执行：toybox/busybox 别名、sh -c 嵌套、xargs、find -exec、awk/system、python/perl 解释器跑任意代码 → 按不可判定处理弹卡。
- 环境变量注入：LD_PRELOAD、PATH 劫持、HOME 改向 → 弹卡。
- 命令名混淆：引号拼接 r''m、反斜杠转义、$IFS 分隔、通配符匹配命令名 → 解析不出真实命令即弹卡。

### 第 4 轮：命令后果分类
- 电源/启动：reboot/shutdown/poweroff/svc power/setprop sys.powerctl/reboot recovery|bootloader/kill zygote|system_server/stop 系统服务 → 硬拒或专用请求工具。
- 数据销毁：rm -rf 系统路径、mkfs、blkdiscard、dd 写块设备、sm format、恢复出厂广播 → 硬拒。
- 刷写：写 boot/vendor/system 分区、remount rw 系统分区 → 硬拒。
- 锁死：locksettings、删账户、disable 桌面/设置/输入法/无障碍/Shizuku/Dost → 三档不免卡。
- 断网：svc wifi/data disable、飞行模式、iptables 变更、ip link down、停 VPN/Clash、改 hosts/DNS → 弹卡起步，切断控制链的组合三档不免卡。
- 包管理：pm install/uninstall/clear/disable、cmd package → 弹卡；装 APK 显示来源与签名；卸载系统应用三档不免卡。
- 设置变更：settings put、appops set、cmd appops、deviceidle 白名单、权限授予（pm grant）→ 弹卡；授予敏感权限（无障碍、通知监听、设备管理员）三档不免卡。
- 进程：kill/强停普通应用弹卡；kill 系统进程、Dost、Shizuku 最高档。
- 网络外发：curl/wget 上传文件、nc 外连、把 sdcard 外文件内容发往网络 → 弹卡并显示目标域名；下载后执行见第 3 轮。
- 剪贴板/通知/短信：读剪贴板、读通知、发短信、打电话 → 隐私/对外动作弹卡。

### 第 5 轮：shell 之外的工具面
- mobile_click/type：敏感 App 名单内弹卡（已有）；输入密码字段、支付确认页点击三档不免卡。
- start_intent：指向 Dost 自身、系统设置、安装器、拨号/短信发送 → 弹卡（已有方向）。
- vdisplay：虚拟屏内同样适用全部规则，来源屏标注在卡片上（已有）；虚拟屏开敏感 App 弹卡。
- dost_set_floating_icon 等外观工具免卡；dost_downgrade_policy 只许降不许升（已有）；任何改 policy/配对/授权名单的工具只许用户在 App 内操作，agent 无接口。
- 截图/读屏：敏感 App 截屏弹卡或打码；锁屏状态下读屏拒绝。

### 第 6 轮：卡片、审计与限频
- 卡片显示：purpose 标题、命令原文、分类理由、落点路径、来源屏、请求方 agent 身份；简单/详细两档显示（已有方向）。
- 审计日志：每条 shell 命令记原文、判定档位、批准/拒绝/超时、执行结果摘要；用户可查可导出；日志本身防 agent 篡改（sdcard 外、只追加）。
- 限频：弹卡类命令短时高频触发自动升档并提示用户（防卡片疲劳轰炸逼用户乱点）；连续被拒后冷却。
- 超时默认拒绝、终局卡片消失、触碰续命（已有语义）沿用。
- 急停（音量键两下）永远生效，冻结一切 agent 输入（硬不变量）。

### 第 7 轮：靶场与回归
- 靶场 dry-run 只测判定不真执行（用户定开靶场，Muse 红队）。
- 语料库：正常命令（应免卡）+ 危险命令（应弹卡/硬拒）+ 混淆变体，每穿过一条补规则并加回归用例，进 CI。
- 误拦率也要测：日常 agent 任务命令集免卡率不达标同样算失败，防线不能把正常使用堵死。
- 弹卡上限（2026-12-18 用户定）：授权卡必须设上限，防恶意多弹卡把关闭键埋掉、逼用户强制重启。规则：同一时刻只显示一张卡，其余排队；队列设上限（如 5 张），超限的新请求直接拒绝并记审计，不再弹卡；单 agent 限频，短时高频弹卡自动冷却并升档提示；卡片有关闭/全部拒绝入口且永远可达（不被新卡覆盖、层级最高）；音量键急停一键清掉全部卡片并冻结 agent；卡片超时默认拒绝自动消失，不无限堆积。
- 待修 bug（2026-12-18 真机）：急停锁定无可见状态/恢复入口（resume 无调用方）；首轮启动闪退 UiStrings 静态初始化找不到 android-app/res（BridgeService.onCreate→Alerts.pick）；Shizuku 状态须实时显示服务是否存活（API 有 binder_alive，界面不显示，用户要求实时）。
