<p align="center"><img src="branding/generated/desktop-web/icon-256.png" width="120" height="120" alt="低音回来"></p>
<h1 align="center">低音回来 · BassBack</h1>
<p align="center">让短视频的媒体声重新经过系统音效链</p>
<p align="center"><a href="README.en.md">English</a> · <a href="https://github.com/XiaoLeXLDW/mi-bassback-shizuku/releases/latest">下载 APK</a> · <a href="CHANGELOG.md">更新记录</a> · <a href="https://github.com/XiaoLeXLDW/mi-bassback-shizuku/issues">问题反馈</a> · <a href="https://github.com/XiaoLeXLDW/mi-bassback-shizuku/actions/workflows/android.yml">自动检查</a></p>
<p align="center">Android 10+ (API 29+) · v1.0.0 · <code>moe.xldw.bassback</code></p>

有些应用使用低延迟输出，外放时可能绕过系统的空间音频与虚拟低音处理。低音回来在目标播放时，把媒体声送入本机内存中的远程子混音通道，再交给普通立体声播放轨道。系统决定是否经过 `spatial_out`。应用保留原始低延迟标记，不修改系统音效或音量。

**支持 Stellar 原生 API 和 Shizuku / Sui。** 自动模式优先使用在线的 Stellar，找不到时再尝试 Shizuku。应用源码清单不声明权限请求，最终 APK 仅包含 Shizuku 管理器的自定义权限。

## 上手与 A/B 对比

1. 从 [GitHub Releases](https://github.com/XiaoLeXLDW/mi-bassback-shizuku/releases/latest) 下载 `BassBack-1.0.0-release-signed.apk` 并核对同名 `.sha256` 校验值后安装，启动 Stellar 或 Shizuku 服务。选择「自动（优先 Stellar）」或指定后端，点击「开启低音接管」，在管理器中核对应用名后授权。
2. 在「目标接管名单」勾选应用。首次启动检测到可启动的小红书时会预选它。手动清空后即使重开也会保持空选。保留「仅内置扬声器外放生效」。
3. 播放一段熟悉的音乐或短视频，保持系统音效、片段和音量一致。诊断卡应从「待机」变成「接管中」，显示目标、采样率与计数。空间音频的开关和双声道支持只反映系统能力，不能证明当前输出已空间化。
4. 在分屏或继续播放时，点「A/B 听感对比 · 临时切回原声」，再点「恢复音效接管」。切换复用已授权的服务，重新评估路由。切换或新应用加入时可能有短暂断音。
5. 「停用并退出服务」会注销音频策略、请求管理器移除并核实 Binder 死亡。停服未确认时保留原后端，请恢复原管理器后重试。仅退出页面会保留服务。

控制中心可用「添加控制中心磁贴」或在系统编辑面板手动添加。已授权时单击磁贴可启停，未授权时打开主界面。应用语言支持跟随系统、English、简体中文和繁體中文。深浅色自动跟随系统。

### 使用标准 Shizuku / Sui

先停用正在运行的后端，确认 Shizuku 服务已启动，选择「Shizuku / Sui」并开启接管。在 Shizuku 弹窗中允许访问，也可在管理器的授权应用列表核对「低音回来」。使用 Sui 时选择同一入口。若提示 `SHIZUKU_SOURCE_AMBIGUOUS`，请检查 Stellar 的 Shizuku 兼容模式，避免两个提供方同时分发兼容 Binder。

应用显式注册 `rikka.shizuku.ShizukuProvider`，通过标准 Provider 13.1.5 AAR 合入 `moe.shizuku.manager.permission.API_V23` 和 `moe.shizuku.client.V3_SUPPORT=true`。这两项供[标准 Binder 分发](https://github.com/RikkaApps/Shizuku/blob/master/server/src/main/java/rikka/shizuku/server/BinderSender.java#L128-L153)和[授权列表发现](https://github.com/RikkaApps/Shizuku/blob/master/server/src/main/java/rikka/shizuku/server/ShizukuService.java#L381-L411)使用。是否授权仍由用户决定。

## 两种接管范围

| 模式 | 规则 |
| --- | --- |
| 指定应用名单（默认） | 只处理名单中的媒体声。特权进程按包名重新解析 UID，遇到共享 UID 时要求所有包都在名单中。 |
| 全局补齐未空间化媒体 | 处理未空间化或带低延迟标记 `0x100` 的媒体声。旧系统读不到空间化标记时按媒体用途筛选。任一共享 UID 所属包在排除名单内，即跳过整个 UID。建议把游戏加入此名单。 |

两份名单独立保存。选择框按应用名或包名搜索，常见短视频和社交应用排在顶部。启动器查询只覆盖系统允许当前用户看到的可启动应用。路由规则的粒度是 **UID 和 USAGE_MEDIA**，同一 UID 的多条媒体流可能同时被中转。

## 状态、音频与隐私

| 状态 | 资源和退出条件 |
| --- | --- |
| STOPPED / STANDBY | 已关闭，或服务在线等待符合条件的播放。两者都没有持续注册的 AudioPolicy 或 PCM 线程。 |
| RELAYING | 匹配的播放器处于 STARTED 时保持 LOOP_BACK 和 REMOTE_SUBMIX。输出休眠和短暂切流期间继续显示接管中的应用。 |
| BYPASSED | A/B 直出，注销策略并保留监听。恢复时重新评估当前播放和输出设备。 |
| PAUSED_BY_GUARD | 通话或非正常音频模式会暂停。仅外放模式下，非内置扬声器或未知路由也会暂停。恢复允许条件后自动评估。 |
| ERROR | 权限、隐藏接口、策略注册或设备异常。查看错误码，停用服务后再重试。 |

- **输入和输出**。仅接受已验证的远程子混音输入。48 kHz、双声道、PCM 16 位，10 ms 一块，共 960 个 short。输出为不可再捕获的普通媒体音乐轨道。写入超过时间预算会丢弃积压尾部，可能出现瞬时断音。中转会增加延迟。
- **静音休眠与唤醒**。连续 1500 ms 读到的音频块中所有样本绝对值都 ≤ 8 时，暂停并清空输出 AudioTrack，停止写入静音帧。界面仍显示「接管中」并提示输出已休眠，输入端继续读取。首个包含绝对值 > 8 样本的块会先触发播放再完整写出。小红书即使一直复用同一 STARTED 播放器，也无需手动切换 A/B 或重新注册策略。功放、DSP 是否休眠以及实际唤醒延迟取决于设备。
- **并发与清理**。Binder 命令经控制线程串行处理。停机通过原子标志和停止输入唤醒音频泵，依次清零样本、暂停并清空释放输出、注销策略、释放输入。停服监督与一般业务调用分离。超时不会被当成已停止。强杀进程时 Java 退出钩子无法保证执行，最终清理由系统处理。
- **权限边界**。无网络、录音、存储或查询所有应用权限请求。Provider 和磁贴上的权限约束调用方。管理器授权仍然赋予独立进程 shell 或 root 能力，启动时还必须通过 MODIFY_AUDIO_ROUTING 检查。排除系统 UID、shell 和本应用 UID。音频只经内存中转，不保存、不上传。名单和会话信息保存在本机私有偏好中。
- **切视频防抖**。最后一个匹配播放器离开 STARTED 时，最多保留策略 800 ms。相同 UID 集合恢复播放会复用原音频泵，重复回调不会延长等待。到期重新查询，仍无目标就注销并回到零音频线程待机。新的非空 UID 集合立即替换旧策略。A/B 旁路、通话、受限设备、移除目标和停服均跳过等待。

## 小米 17 Ultra 实测

小米 17 Ultra 徕卡版，HyperOS 4 / Android 17，内置扬声器。小红书原始轨带 `FLAG_LOW_LATENCY`（`0x900`），可能走 `low_latency_out`。中转轨改用普通音乐输出（`0x1C00`），由系统选择音效路径。

| 空间音频 | 设备记录 | 听感与限制 |
| --- | --- | --- |
| 开启 | 2026-12-17 的独立原型命中 `spatial_out`，`isSpatialized=true`，`miSpatializer` 已启用。约 20 秒测试中欠载为 0。 | 该路径可使用系统空间音频与虚拟低音处理，实际效果取决于系统配置。 |
| 关闭 | 2026-12-18 的 0.1.0 Debug 版通过 Stellar 转入 `deep_buffer_out`，MiSound 处于 Enabled / Active，空间输出待机。连续约 4.6 秒推进 220,800 帧，稳定采样期间欠载为 0。 | 普通音乐路径仍可经过 MiSound 或系统选定的杜比音效。机主认可此次听感。本次 Dolby DAP 关闭，未单独验证杜比效果。 |

旧版在 14 ms 的暂停后重建了策略，旧轨释放时记录到欠载。1.0.0 已离线复测这一时间序列，尚未在手机上复测新包。稳定播放数据不涵盖切换瞬间。

## 构建与验证

构建需要 JDK 17、Android SDK Platform 35 与 Build Tools 35.0.0。项目固定使用 Gradle Wrapper 8.9 与 AGP 8.7.3，最低 API 29，目标 API 35。`gradlew` / `gradlew.bat` 会将 Gradle 缓存与临时文件隔离在项目内的 `.gradle-user-home/` 与 `.local/`。

### 跨平台标准构建（首次需联网）

设置好 `JAVA_HOME` 与 `ANDROID_HOME` 后，可在 Linux、macOS 或 Windows 直接运行 Wrapper：

```bash
./gradlew --no-daemon :app:testStellarLifecycle :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug
```

### Windows 一键验收与离线构建

构建与校验脚本兼容 Windows PowerShell 5.1 与 PowerShell 7。首次在全新环境构建可附加 `-Online` 预热项目本地缓存，缓存就绪后即可全程离线构建与验包：

```powershell
.\scripts\verify-repository.ps1
.\scripts\build.ps1 -Variant Debug -Online   # 首次预热本地缓存；已预置缓存时去掉 -Online
.\scripts\build.ps1 -Variant Debug
.\scripts\build.ps1 -Variant Release
.\scripts\build.ps1 -Variant Release -LocalReleaseSigning
```

`scripts/prepare-build.ps1` 依次检查 `JAVA_HOME` 与本机 Microsoft JDK 17，再从 `ANDROID_HOME`、`ANDROID_SDK_ROOT`、`.tools/android-sdk`、`.local/sdk-35` 或本机默认 Android SDK 中只读复制所需平台与构建工具到 `.local/sdk-35`，并生成忽略提交的 `local.properties`。无网工作站也可通过环境变量 `BASSBACK_OFFLINE_SEED` 指定已有工程根目录来只读导入离线缓存。

仓库内 `branding/` 及 Android 图标资源默认由 `scripts/verify-repository.ps1` 按 `scripts/branding.sha256` 逐文件做 SHA-256 校验；若需对照外部只读 `moe-icon-kit` 标准包复核图标几何指标，可在安装 Python、NumPy 与 Pillow 后额外执行：

```powershell
.\scripts\verify-repository.ps1 -IconKit "<moe-icon-kit 路径>"
python -B "<moe-icon-kit 路径>/tools/verify_icon.py" --out ".\branding\generated"
```

`dist/` 中每份 APK 均生成同名 `.sha256`。`scripts/build.ps1` 会依次检查仓库基线、生命周期与单元测试、Lint、清单权限、DEX 载荷、打包许可证、4 字节对齐和签名状态；正式签名包同时校验 APK Signature Scheme v2 与 v3。

### 签名与升级

- Debug 使用开发证书。Release 未指定签名时生成 `release-unsigned.apk`，需先签名并重新计算校验值才能分发。
- `-LocalReleaseSigning` 首次生成 30 年 RSA-2048 正式证书。以后复用 `.local/signing/bassback-release.jks`，仅此模式读取同目录 `bassback-release.properties`。请将两者一起加密备份，勿提交或随 APK 分发。任一文件缺失时请恢复原件。
- 外部签名需同时设置 `BASSBACK_KEYSTORE`、`BASSBACK_STORE_PASSWORD`、`BASSBACK_KEY_ALIAS`、`BASSBACK_KEY_PASSWORD`，然后运行普通 Release 命令。四项必须全有或全无，不能与本机签名开关混用。
- **从不同签名切换**（如 Debug 转正式版）时，先在旧版「停用并退出服务」，确认停止后卸载旧包，再安装正式版并重新授权。卸载会清除本地配置。同签名可覆盖升级，服务代次 3 会在连接时拒绝并清理旧代服务。

[参与贡献](CONTRIBUTING.md) · [安全报告](SECURITY.md) · [更新记录](CHANGELOG.md) · [MIT 许可证](LICENSE) · [第三方声明](THIRD_PARTY_NOTICES.md)
