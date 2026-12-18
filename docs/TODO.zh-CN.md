# 待办

## 安全守卫（2026-12-18 定版方向，规格见 SHELL-GUARD-DESIGN.zh-CN.md）

- [x] Balanced 检测加严：shell 命令 fail-closed 分类，sdcard 之外全进检测，没路径查 pwd，不明落位弹卡
- [ ] 重启等破坏性/切断控制链命令严格限制：shell 内硬拦截，专用请求工具 + 用户物理确认，三档不免卡
- [x] 授权弹卡上限：单卡显示、队列上限、单 agent 限频、一键全部拒绝、急停清卡，防弹卡轰炸逼强制重启
- [ ] 红队靶场：dry-run 只测分类器判定，语料库（正常免卡/危险拦截/混淆变体）进 CI 回归，误拦率一并测

## 真机 bug（2026-12-18 实测）

- [x] 急停锁定无可见状态/恢复入口：resume 无调用方，用户只能杀进程恢复；主界面与悬浮球须显示状态并提供恢复
- [x] 首轮启动闪退：BridgeService.onCreate → Alerts.pick → UiStrings 静态初始化找不到 android-app/res 抛 IllegalStateException；改走 APK 资源或懒加载兜底
- [x] Shizuku 状态实时显示：界面绑定 binder_alive 实时刷新，服务死了变灰加一键拉起；同时显示服务 uid/启动模式（shell 2000 / root 0），root 模式明示 agent 实际拿到 root 权限（上游设计即身份=启动者身份，用户普遍默认以为是 ADB shell，认知差由 Dost 界面补）
- [x] 虚拟屏方向动态适配（2026-12-18 用户提出）：虚拟屏跟随前台应用方向，横屏应用给横屏、竖屏应用给竖屏；现状固定竖屏，横屏游戏（如三角洲行动）被硬塞进大竖屏。需确认切换时是重建 display 还是 resize，并处理小窗预览与坐标映射同步
