# 参与贡献

参与反馈或开发前，请先阅读 [README](README.md)（[English](README.en.md)）、[更新记录](CHANGELOG.md) 和 [第三方声明](THIRD_PARTY_NOTICES.md)。音频路由表现高度依赖具体机型与系统音效实现，兼容反馈请写清 ROM、特权后端与音效开关状态。

## 报告问题

1. 使用 Bug 反馈模板填写应用版本与签名类型（正式签名版 / Debug / 自编译）、手机型号、HyperOS / Android 版本，以及 Stellar 或 Shizuku / Sui 的版本和启动方式。
2. 写明接管范围（「指定应用名单」或「全局补齐未空间化媒体」）、目标应用、输出设备（内置扬声器 / 有线或蓝牙外设），以及系统空间音频、MiSound、杜比音效的当前开关状态。
3. 贴出诊断卡当前状态（`STOPPED`、`STANDBY`、`RELAYING`、`BYPASSED`、`PAUSED_BY_GUARD`、`ERROR`、采样率、块计数、输出是否休眠或具体错误码），并说明 A/B 切换前后的差异。
4. 上传截图或 `dumpsys` 音频片段前，请移除账号昵称、设备序列号、局域网地址、无线调试端口与配对码以及无关通知信息。

安全漏洞请按 [SECURITY.md](SECURITY.md) 私下报告，不要在公开 Issue 中附带敏感复现数据或凭据。

## 提交代码

1. 从 `main` 建立分支，保持每次提交聚焦单一问题，说明具体触发条件与预期行为。
2. 修改路由状态机、静音休眠（1500 ms）、切流防抖（800 ms）或特权服务生命周期时，请补充对应的单元测试或 `testStellarLifecycle` 用例；界面改动请附脱敏实机截图及语言/深浅色设置。
3. 提交前在本地运行检查，并在 PR 中明确区分「真机已验证」「离线回归通过」与「尚未真机复测」的部分：

```powershell
# Windows 全量校验与构建
.\scripts\verify-repository.ps1
.\scripts\build.ps1 -Variant Debug
.\scripts\build.ps1 -Variant Release
```

```bash
# Linux / macOS 跨平台测试与静态检查
./gradlew --no-daemon :app:testStellarLifecycle :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleRelease
```

4. 不要提交签名密钥、SDK、Gradle 缓存、APK 产物或未脱敏的设备日志；未经专门更新流程不要改动 `branding/` 锁定的图标资源；保留所有上游版权头与许可证文件。

## 需要保持的行为边界

- **零额外源码权限请求**：源码 `AndroidManifest.xml` 不声明 `uses-permission`；最终 APK 仅包含 Shizuku Provider AAR 合并的 `moe.shizuku.manager.permission.API_V23`。
- **内存单向中转与 UID 护栏**：仅接受 `REMOTE_SUBMIX` 输入并输出到不可再捕获的媒体轨道，不落盘、不联网；始终排除系统、shell 与本应用自身 UID。
- **会话所有权与确认停服**：固定记录当前连接所属的特权管理器；只有核实 `UserService` Binder 死亡后才视为停服完成，停服未确认前不得静默切换后端。
- **场景护栏优先**：通话、非正常音频模式，以及「仅内置扬声器外放生效」模式下的非内置扬声器或未知路由必须暂停接管。

提交原创代码或文档即表示你有权按本项目 [MIT 许可证](LICENSE) 提供该贡献；涉及 `THIRD_PARTY_NOTICES.md` 所列上游派生文件时，继续适用各文件的原有许可证条款。
