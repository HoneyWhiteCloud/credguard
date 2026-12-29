# Changelog / 更新日志

## v0.4.0 [E] Endorphin (Stable)

这是 CredGuard 首个内啡肽稳定版。支持 Android 12 及以上的 ARM64 设备，需要 Root 和具备 eBPF RingBuf、kprobe、tracepoint 支持的内核。

### 升级前请阅读

- 本版开始使用固定的正式 APK 签名。若旧版使用调试证书，Android 会拒绝覆盖安装。请先导出日志，另行备份 `/data/adb/credguard/config.toml`。确认备份可用后，再卸载签名不同的旧 APK 并安装新版。卸载 APK 会清除其本地偏好，重新安装后请检查 Root 和通知授权。
- 请同时更新模块和控制端。用 Root 管理器安装 `credguard-v0.4.0.zip` 并重启，再安装 `credguard-app-v0.4.0-release.apk`。测试用的 `credguard-probe-v0.4.0-release.apk` 可选。
- 两个 APK 的签名证书 SHA-256 均为 `D3AC4065568B213C7121AED0EFBF013C2E3DB9718C01412CFD6F2D6FEF1845BA`。文件校验值见随附的 `SHA256SUMS.txt`。

### 主要变化

- 控制端默认显示总览、防护与日志。可在设置中启用专家模式，查看监控范围、策略和高级选项。新增外观选项、设备诊断和厂商后台设置指引。
- 配置编辑保留未保存的草稿。保存时区分仅保存、热重载和重新挂载。新增离线备份和导入预览，导入后可以检查再保存。
- 日志支持按应用归组、筛选导出和复制摘要。清空确认分别列出当前文件、界面已加载和高危事件数，明确提示轮转日志也会被清空。历史清理与日志写入互斥。
- 修正模块模板的配置作用域，加强配置读回和失败提示。保留现有 RingBuf 监控路径，默认申请 19 个常驻挂载点，启用全局系统调用退出跟踪后最多 20 个。可用数量及字段取决于内核支持。
- 完善简体中文、繁体中文和英文界面，优化大字号、小屏、深色主题、返回手势和确认弹窗。

---

## v0.4.0-beta.1 [D] 多巴胺版 · Dopamine (Preview)

> **通道提示**：本版本属于 **[D] 多巴胺版 · Dopamine (Preview)** 预览通道，包含最新前后端分离架构与检测能力，基本可用但仍可能存在边缘兼容性风险。**不建议直接用于主力环境**，升级前请先备份 `/data/adb/credguard/config.toml` 与审计日志。

### 更新摘要

- **纯后端守护模块（`credguard-v0.4.0-beta.1.zip`）**：Zero-BTF eBPF 内核监控（20 个探针，覆盖 `commit_creds`、`raw_syscalls:sys_exit`、LKM、kTLS、SELinux 降级、异常特权 `exec` 与只读文件 SHA-256 基线），独立运行于根 cgroup 并配置 `oom_score_adj = -999`，支持三层防冻结唤醒通知与 Shell 降级兜底。
- **原生 Android 控制端 App（`credguard-app-v0.4.0-beta.1-release.apk`）**：Kotlin + Jetpack Compose + Material 3（Monet 动态取色），零 `INTERNET` 权限，支持总览 / 范围 / 策略 / 日志四标签页管控。
- **独立无害测试靶机 App（`credguard-probe-v0.4.0-beta.1-release.apk`）**：内嵌静态 `libprobe_bin.so`，支持普通应用沙箱下无害系统调用、回环 `kTLS` 与可选 `su` 验证。

---
