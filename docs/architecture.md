# 架构与组件构建

[返回项目首页](../README.md)

## 1. 整体架构

### 与原版 SFA 的关系

| 功能领域 | 原版 SFA 基础能力 | YJ-Network 扩展 |
| --- | --- | --- |
| Android 客户端 | Material 3 界面、配置管理和服务控制 | YJ 品牌及 Root、订阅覆写等扩展页面 |
| 配置格式 | sing-box 原生 JSON | 保持原生格式，增加经过验证的覆写流程 |
| 配置与订阅 | 本地配置、远程订阅和导入 | 按配置独立设置覆写模式、原始订阅备份及回滚 |
| VPN 运行环境 | Android VpnService 和 SFA 原有 libbox 集成 | 原样保留，仍作为普通 VPN 模式 |
| Root 运行环境 | 不包含本项目所集成的这套 Root 后端 | 独立 Root 服务、AsteriskBOX 守护进程、Root CLI 内核及网络辅助程序 |
| 更新与组件 | 官方发行体系 | YJ 自有应用发行，以及独立版本化的内核和模块组件 |

### 两套独立的运行路径

YJ-Network 将原版 VPN 运行环境与新增 Root 运行环境分开维护：

~~~text
                         YJ-Network
                              |
                 共享 UI / 配置文件 / 配置管理
                       /              \
                      /                \
                 VPN 模式            Root 模式
                    |                   |
            Android VpnService      Root 服务 / 会话
                    |                   |
             原版 SFA libbox        asteriskd 守护进程
                    |              /      |       \
                sing-box VPN    Root CLI  辅助程序  网络路由
                    |              |        |
             Android VPN 接口   sing-box  Linux 网络栈
~~~

- **VPN 模式**：继续使用上游 SFA 的 VpnService 和 VPN libbox 集成。
- **Root 模式**：使用 Root 权限和 AsteriskBOX 原生后端管理系统网络，不通过 Android VPN 虚拟网卡转发流量。
- VPN libbox 与 Root CLI 是两个独立构建组件。Root CLI 不会替换原有 VPN AAR，因此 Root 专用改动不应要求替换 VPN 运行核心。
- 两种模式以原有 sing-box 配置文件、出站、代理组、DNS 和路由配置为基础。Root 模式在需要时会准备独立的运行时配置副本。

这种隔离方式旨在避免 Root 模式故障直接影响原有 VPN 路径。但这不代表每一种 Root 转发模式都支持配置文件中的所有选项；遇到不兼容组合时应明确拒绝，而不是静默删减配置。

### Root 运行结构

~~~text
YJ-Network
    |
    v
Root 服务 / Binder 会话
    |
    v
asteriskd 守护进程
    |
    +-- Root sing-box CLI
    |
    +-- hev-socks5-tunnel（TUN2SOCKS）
    |
    +-- bpf2socks（BPF2SOCKS）
    |
    v
Linux 路由、网络接口与数据包处理
~~~

守护进程负责 Root 核心和辅助程序的生命周期、路由资源、就绪状态检查及清理。应用通过本地认证 API 获取服务状态、日志和代理组操作。系统网络资源同一时间只能由一个 Root 守护进程管理，不应同时运行多个 Root supervisor。

### Root 核心与 ABI 隔离

Root 可执行环境与 Android VPN 使用的 libbox 并不是同一个库：

- 原版 SFA VPN AAR 继续负责 VpnService 和 Android API 客户端。
- Root 模式使用独立构建的 CLI 库，该库导出 AsteriskBOX 启动器需要的 AndroidBoxCLI_v1 接口。
- Root CLI 构建时启用 Clash API 支持，以兼容使用 experimental.clash_api 的配置。
- Root CLI AAR 和启动器独立打包，并通过带校验和的版本化组件 Release 复用。

这样可以避免用具有不同原生入口和运行约定的 Root CLI 库替换 VPN 库。

### 更新与验证流程

手动更新和后台定时更新共用同一套处理流程：

~~~text
获取服务商订阅
      |
      v
保存未修改的原始订阅快照
      |
      v
读取当前配置的覆写模式
      |
      +-- 保留原订阅 --> 原样使用服务商内容
      |
      +-- 内置 A -----> 应用星 v7 模板
      |
      +-- 自定义 B ---> 执行 JSON Merge Patch
      |
      v
使用 Libbox.checkConfig 验证最终配置
      |
      +-- 失败 --> 保留之前的有效配置并报告错误
      |
      v
提交原始快照和最终配置
      |
      v
若当前选中配置确实发生变化 --> 请求重载服务
~~~

关键行为：

- 原始服务商响应与最终生效配置分开保存。下一次覆写始终从原始订阅开始，不会拿上一次的覆写结果再次加工。
- 最终配置必须通过 Libbox.checkConfig 验证，才能替换当前有效配置。
- 下载、解析、脚本执行或验证失败时，不应覆盖之前的有效配置。
- 文件写入发生异常时，会尝试恢复之前的有效配置文件和原始快照。
- 只有当前正在使用的配置发生实际变化时，才请求服务重载。
- 手动更新和定时更新共用同一条流程，避免后台更新绕过用户选择的覆写模式。

需要说明：AtomicFile 保护的是单个文件写入。本流程涉及多个文件和配置元数据，因此**不等同于整个文件系统与数据库之间的断电原子事务**。

## Debug 构建

Debug 工作流会优先从本仓库 Releases 恢复经过验证且版本匹配的 libbox.aar。如果不存在匹配核心，只构建缺失的库，并将合并版及各 ABI AAR 连同 SHA256SUMS 发布为永久核心组件 Release。标签记录准确的上游版本、Go/NDK 版本和绑定构建方案。仅修改应用时复用已发布的 VPN AAR。

独立 Root CLI 核心基于固定版本的 AndroidLibBoxLite 源码构建，并启用 Clash API；当前 Root 核心对应 sing-box v1.15.0-beta.6-reF1nd，AsteriskBOX 后端同步至 v1.2.7（asteriskd 配置协议 schema version 9）。构建产物同样通过带校验和的版本化组件 Release 复用，不会替换 VPN AAR。核心组件 Release 不等同于应用更新 Release。arm64-v8a 和 universal Debug APK 分别上传，不使用 ZIP 再包装。无需上游项目的签名密钥。

## Enhance 模块独立发布

模块版本和 versionCode 定义在 scripts/build-yj-enhance.py。CI 会从永久组件 Release 恢复 yj-network-enhance.zip，并验证 SHA256SUMS、构建方案和模块元数据。只有缺少对应版本时才需要首次编译（或恢复匹配的缓存 ZIP）并发布。修改源码或构建方案必须提升模块版本和 versionCode；已发布组件不会被覆盖。

普通 Debug 构建只上传 APK。正式应用 Release 仍会附带同一份已验证模块 ZIP，并将其嵌入 APK，但不会重新构建模块。组件 Release 标记为 prerelease，不会取代最新应用 Release。
