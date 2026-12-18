# Third-party notices · 第三方声明

BassBack 的原创代码和文档使用 [MIT](LICENSE)。下列组件保留各自的授权和版权。构建时会把本文件、项目许可证和 [licenses](licenses/) 的文本放入 APK 的 `assets/licenses/`。

## 岛外打开 · Mi Browser Redirector

双后端适配器、Stellar 集成、UserService 停服监督、会话替身与部分测试改编自[岛外打开](https://github.com/XiaoLeXLDW/fuck-mi-aicr-default-browser)。保留 Copyright (c) 2026 Mi Browser Redirector contributors 和 [MIT 原文](licenses/Mi-Browser-Redirector-MIT.txt)。BassBack 更换了应用身份、服务协议、会话控制及业务实现。以下 Stellar 派生文件适用其上游条款。

## Stellar

[Stellar-API 固定版本](https://github.com/roro2239/Stellar-API/tree/e22b3a0c76305c57a36696b069938d3c356a290b) 声明 Stellar 修改部分使用 [MPL-2.0](licenses/MPL-2.0.txt)，继承自 Shizuku 的部分保留 [Apache-2.0](licenses/Apache-2.0.txt)。该来源未逐文件明确划分两者的边界。相对于 `app/src/main/`，以下派生文件的本地修改按 MPL-2.0 提供并保留继承部分条款。

| 本地文件 | 上游来源及改动 |
| --- | --- |
| `aidl/com/stellar/server/*.aidl` | 上游 aidl 模块的五个同名接口，保留传输协议并整理格式 |
| `java/com/stellar/api/BinderContainer.java` | provider 模块的 BinderContainer.kt，Java Parcelable 实现 |
| `java/moe/xldw/bassback/stellar/NativeStellarProvider.java` | StellarProvider.kt，保留 Binder 交换 |
| `java/moe/xldw/bassback/stellar/NativeStellar.java` | Stellar.kt 与 StellarApiConstants.kt，处理连接、授权和 Binder 死亡 |
| `java/moe/xldw/bassback/stellar/NativeUserServiceArgs.java` 与 `NativeStellarUserService.java` | UserServiceArgs.kt 与 StellarUserService.kt，Java 会话、持有者校验、绑定前通知及停服清理 |

分发二进制时请附本声明、许可证和对应版本的上述源码及修改，并告知接收人如何取得这些源码。源码与本项目同目录分发。

## Shizuku API 13.1.5

[Shizuku-API](https://github.com/RikkaApps/Shizuku-API) 的 api、provider、aidl、shared 模块保留 Copyright (c) 2021 RikkaW 和 [MIT 原文](licenses/Shizuku-API-MIT.txt)。应用通过标准 Maven 依赖使用 API 与 Provider 13.1.5。源码清单注册 ShizukuProvider，Provider AAR 合并 `moe.shizuku.client.V3_SUPPORT` 元数据及唯一的自定义权限请求 `moe.shizuku.manager.permission.API_V23`，供管理器发现和授权。

## Build and test tools

Gradle Wrapper 8.9、Android Gradle Plugin 8.7.3 及 AndroidX Annotation 采用 Apache-2.0。Wrapper 脚本保留版权头并增加构建目录隔离。JUnit 4.13.2（EPL-1.0）及 Hamcrest Core 1.3（BSD-3-Clause）仅用于本地测试。SDK、JDK、Gradle 发行包与缓存不属于项目源码。

## Branding

`branding/` 和对应的 Android 资源来自项目提供的 Moe V2 定稿。项目 MIT 许可证不授予第三方图像与商标权利。BassBack 与 Xiaomi、Stellar 及 Shizuku 无官方隶属关系。
