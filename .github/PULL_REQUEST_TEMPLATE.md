## 变更说明 / Summary

请简述本次 PR 解决的问题、设计思路及影响范围。

## 关联 Issue / Related Issues

Closes #

## 自检清单 / Checklist

- [ ] **Rust 后端**：本地通过 `cargo fmt --all -- --check`、`cargo clippy --workspace --all-targets -- -D warnings` 与 `cargo test --workspace`
- [ ] **eBPF 与模块打包**：`./build.sh --build-probe --target musl` 构建通过，`module/*.sh` 均保持 `LF` 换行符且通过 ShellCheck 审查
- [ ] **Android 控制端零网络权限**：确认 `com.credguard.app` 未引入 `android.permission.INTERNET` 权限，且 `:app:testDebugUnitTest` / `:app:lintDebug` 通过
- [ ] **i18n 完整度**：新增或修改的 UI 文案已同步更新 `values` (`en`)、`values-zh-rCN` 与 `values-zh-rTW`
- [ ] **Neuro-Channel 规范**：如涉及版本号或发版变更，严格遵守六通道规范（`A/C/M/D/E/S`，`Adrenaline` 拼写固定，Git Tag 仅使用标准 SemVer）
