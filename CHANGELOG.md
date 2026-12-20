# Changelog / 更新日志

## v0.4.0-beta.1 [D] 多巴胺版 · Dopamine (Preview)

> **通道提示**：本版本属于 **[D] 多巴胺版 · Dopamine (Preview)** 预览通道，包含最新前后端分离架构与检测能力，基本可用但仍可能存在边缘兼容性风险。**不建议直接用于主力环境**，升级前请先备份 `/data/adb/credguard/config.toml` 与审计日志。

### 更新摘要

- **纯后端守护模块（`credguard-v0.4.0-beta.1.zip`）**：Zero-BTF eBPF 内核监控（20 个探针，覆盖 `commit_creds`、`raw_syscalls:sys_exit`、LKM、kTLS、SELinux 降级、异常特权 `exec` 与只读文件 SHA-256 基线），独立运行于根 cgroup 并配置 `oom_score_adj = -999`，支持三层防冻结唤醒通知与 Shell 降级兜底。
- **原生 Android 控制端 App（`credguard-app-v0.4.0-beta.1-release.apk`）**：Kotlin + Jetpack Compose + Material 3（Monet 动态取色），零 `INTERNET` 权限，支持总览 / 范围 / 策略 / 日志四标签页管控。
- **独立无害测试靶机 App（`credguard-probe-v0.4.0-beta.1-release.apk`）**：内嵌静态 `libprobe_bin.so`，支持普通应用沙箱下无害系统调用、回环 `kTLS` 与可选 `su` 验证。

---
