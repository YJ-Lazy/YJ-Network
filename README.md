# YJ-Network

**语言 / Language：简体中文 | [English](README_EN.md)**

YJ-Network 是基于 [sing-box for Android](https://github.com/SagerNet/sing-box-for-android) 和 [AsteriskBOX](https://github.com/Asterisk4Magisk/AsteriskBOX) 独立维护的 Android 客户端，支持 VPN、Root 分流和订阅覆写。项目由社区维护，非 SagerNet 官方应用。

## 安装与连接

1. 打开 [最新正式版](https://github.com/YJ-Lazy/YJ-Network/releases/latest)，多数手机选 **arm64-v8a.apk**，不确定架构时选 **universal.apk**。可用 `SHA256SUMS` 核对下载文件。普通用户无需下载 AAR 或 Root 后端压缩包。
2. 导入本地 sing-box JSON 配置，或新建远程配置并填写订阅地址。选中要使用的配置。
3. 初次使用建议选择 **VPN**，启动服务并允许 Android 的 VPN 授权请求。无需 Root、LSPosed 或增强模块。

升级前请先停止服务，备份配置和自定义脚本。若系统提示签名冲突，请确认备份可用后再卸载旧版。

## 选择运行模式

VPN 使用 Android 系统的 VPN 服务。以下五种模式使用独立核心，需要 Root 授权，无需安装 Enhance。已有 Root 权限的用户可优先尝试 TUN 或 TPROXY。

| 模式 | 实现方式 | 说明 |
| --- | --- | --- |
| **Root TUN** | sing-box 原生 TUN inbound | 使用核心 TUN 协议栈、auto_route 和 auto_redirect。 |
| **Root TPROXY** | sing-box TPROXY inbound + 守护进程透明路由 | 通过 Linux 透明代理规则接管流量。 |
| **Root TUN2SOCKS** | hev-socks5-tunnel + 本地 SOCKS inbound | 建立 TUN 接口，再将流量转发到本地 SOCKS 监听端口。 |
| **Root eBPF** | sing-box 原生 eBPF inbound | 需要设备内核提供兼容的 eBPF 支持。 |
| **Root BPF2SOCKS** | bpf2socks + 本地 SOCKS inbound | 使用 BPF 辅助程序将接管的流量转发到 SOCKS，需要兼容的内核支持。 |

**设备验证情况：**目前已在测试设备上确认 Root TUN 和 Root TPROXY 可用。TUN2SOCKS、eBPF 和 BPF2SOCKS 仍需针对不同设备及内核分别验证。TPROXY 和 TUN2SOCKS 要求 Android API 26 或更高版本；BPF2SOCKS DNS 增强要求 Android API 30 或更高版本及内核支持。

Root 使用配置副本运行。切换到非 TUN 模式前，请检查是否保留了 TUN 专用字段。SOCKS 桥接模式无法保留原始应用身份。详见 [Root 兼容性说明](docs/root-backend.md)。

## 订阅与覆写

新建远程配置时默认保留原订阅。选择 **获取并覆写** 可直接应用星 v7 模板。已有配置可在编辑页打开 **订阅脚本**，为每份订阅单独选择模式。

| 模式 | 行为 |
| --- | --- |
| **保留原订阅** | 使用服务商返回的原始内容，不执行覆写。默认模式。 |
| **内置脚本 A — 星 v7** | 应用内置的无节点数据星 v7 模板。 |
| **自定义脚本 B** | 使用用户提供的声明式 JSON Merge Patch 脚本。 |

手动和定时更新都从原始订阅开始。下载、覆写或校验失败时保留上一份有效配置。覆写仅支持原生 sing-box JSON，不能直接转换 Clash YAML 或节点分享链接。自定义模式请使用可信来源的 [JSON Merge Patch 脚本](docs/subscription-script-v1.md)。

## 秋风广告拦截

在 **工具 → 网络 → 秋风广告拦截** 开关，默认关闭。随 APK 内置 [AWAvenue-Ads-Rule 官方 sing-box 规则](https://github.com/TG-Twilight/AWAvenue-Ads-Rule/blob/0fa882e1479d6482d3311d8913de878e018585f0/Filters/AWAvenue-Ads-Rule-Singbox.json)（TG-Twilight，GPL-3.0）。点击「更新」从上游 main 分支下载并校验，失败时沿用原规则。更新时间为本机成功下载时间。开关和更新均需重启服务生效。

只过滤核心接管且能识别的域名和 IP，不改订阅或黑白名单。命中误拦时可关闭再重启服务。

## 网络分流与诊断

**工具 → 强化分流** 支持搜索、多选和批量指定出口。白名单只显示勾选应用，黑名单只显示未勾选应用。超出范围的已存规则暂停，恢复资格后下次启动重新生效。Root 诊断也已移至工具页。

在 **工具 → 网络分流与诊断** 打开普通分流。停止服务后选择应用或热点地址、场景、出站和可选备用链路，开启分流并保存。配置按订阅及 Root / VPN 分开，默认关闭，只在启动时生成运行副本。已有分应用黑白名单决定哪些流量进入核心。

- **分流** 支持默认、指定 Wi-Fi 名称、Wi-Fi、仅移动数据、双 Wi-Fi 等场景。Root TUN、TProxy、eBPF 支持按 Android 用户区分应用、指定网卡、请求蜂窝网络、选择 SIM 订阅 ID，以及按热点来源 IPv4 选择出口。VPN 使用包名和核心原生网络条件。SOCKS 桥接模式无法保留原始应用身份。
- **拓扑** 对照应用规则与核心报告的活动出站，显示各网络、预期绑定网卡和网卡总速率。双 Wi-Fi、双卡并发取决于设备与系统，保持移动网络可能产生流量费用。实体网卡的单连接出口仍需实测。
- **统计** 可选记录 Root 服务运行时的网卡流量，保留 30 天。授权系统使用情况访问后可查看按 UID 汇总的 Wi-Fi 与蜂窝用量。两种口径分开计算。
- **诊断** 手动按网络解析 example.com，查看 DNS、IPv6 和 Root 规则。Enhance 1.4.0 及以上版本的独立 WebUI 也能检查、复制摘要和确认清理。只有同一次开机、空白基线、已核实会话、停机后完整指纹仍匹配的 TUN / TProxy 残留才可清理。旧版本无记录或归属不明时不执行清理。

链路切换可能重启 Root 会话并中断现有连接。离线阻断仅对已接管并命中该规则的连接生效，无法保证切换期间全局断网。详见 [模式差异与验证步骤](docs/network-routing.md)。功能设计参考 [MultiRoute](https://github.com/Linoleic/MultiRoute)，分流功能不需要 LSPosed。

## 仪表盘网络检测

本地 VPN、代理或 Root 核心就绪 20 秒后，仪表盘通过 sing-box 的默认出站检测一次。成功切换节点会改测选中的出站。快速连切时只测最后一个，切换会取代尚未执行的首次检测。停止服务或进入 Root 待机时，应用取消检测并清空本次结果。

- 点主页状态卡的质量或 STUN 标签，查看出站、空闲延迟、UDP 外部地址和 NAT 映射、过滤信息。STUN 看到的地址可能与浏览器使用的 TCP 出口不同。节点不支持 UDP 时，网络质量仍可单独显示。
- 质量按空闲延迟估算，100 ms 以内为优，超过 250 ms 为差，其余为中。自动检测取得延迟即请求结束测速。需要上下行带宽和负载响应数据时，可在详情中打开完整网络质量测试。
- 自动检测默认开启，使用内核自带的网络质量与 STUN 服务器，在移动网络上也会消耗流量。点仪表盘右上角的编辑按钮可关闭自动检测，仍可点刷新手动检测。

## 后台运行

- **设置 → 应用 → 隐藏后台卡片** 只隐藏最近任务中的主界面。仍可从桌面或通知返回，不影响服务通知。
- **设置 → 服务 → YJ-Network Enhance → YJ-Network 专属保活** 默认关闭。停止服务，在已安装 Zygisk Next 的设备上按下文迁移步骤安装正式版随附的 Enhance 模块，手动重启，确认模块状态后打开开关。模块管理器的操作按钮也可打开此页。
- 开启后，Android 回收进程时可尝试恢复本应用之前成功运行的 VPN、代理或 Root 服务。恢复时会核对模块策略。恢复后 60 秒内再次被回收则停止重试。定时待机恢复为待机。手动停止或撤销 VPN 授权会清除恢复记录。保活不接管开机自启，实际恢复时机由系统决定。

- Android 13 及以上可在停止服务后打开「服务设置 → Root 休眠支持」并保存。默认关闭。浅度休眠时延后定时检查和更新，深度休眠时可暂停空闲核心，流量到达后恢复。

## 可选增强模块

**安装与迁移**　需要 Root 和 Zygisk Next。停止服务后，在 Root 管理器中安装正式版随附的 `yj-network-enhance-*.zip` 并重启。已有 `a_yj_network` 可直接更新。若使用旧 ID `zygisk-next-yj-network-enhance`、SingBox YJ Enhance 或 AsteriskEnhance，请先卸载旧模块并重启，再安装新版。

### 在模块管理器中查看实时流量

更新 APP 和 Enhance 至支持实时统计的版本（模块 yjn-1.5.0 起）。安装模块后重启手机，在 APP 启动服务，再进入模块管理器。

- **模块卡片** 显示服务模式、运行时长、本次已用流量和上传、下载速率。亮屏运行时约每 8 秒更新一次摘要。管理器可能缓存列表，下拉刷新或重新进入列表可查看最近的摘要。
- **WebUI** 打开模块卡片上的「<>」按钮。页面可见时每秒刷新，还可查看分方向累计流量、入站和出站连接数、核心内存。确认操作时暂停刷新。VPN 和普通代理模式仅供查看，请在 APP 内启停。
- **统计范围** 仅包含本次本机 sing-box 核心处理的流量。服务重启后重新统计，熄屏时暂停采样。旧 APP、断开管理的 Root 会话或未提供统计的核心会显示提示，缺失值显示为「—」。此功能无需开启动态通知。

## 故障排查

### 更新 APP 后找不到 Root 会话

- 使用内置更新时，安装器会先校验 APK，再等待本应用的服务停止。如果无法确认关闭，安装会暂停。通过系统安装器覆盖或卸载时，请先手动停止服务。
- 首页会在已有 Root 授权时尝试检查旧会话。也可前往 **设置 → 服务 → Root 会话恢复**，点 **检查状态**，核对模式后点 **关闭旧会话**。此操作不依赖增强模块。
- 在支持 KernelSU WebUI 接口的管理器里打开 **YJ-Network Enhance → WebUI**。开关可关闭本应用的旧会话，包括定时待机。重新开启需要主用户已安装并配置 APP，使用 APP 内保存的 Root 模式。普通模块操作按钮仍打开 APP 设置。
- 仅支持主用户、协议 v2 的 YJ-Network 守护进程。会话归属不明时无法关闭。守护进程已消失时可用独立的规则核验功能。没有可信记录、规则变化或清理后仍异常时重启设备。服务开关与手动规则修复相互独立。

**私人 DNS 冲突**　出现冲突提示时，可选择仅本次跳过 DNS 增强并重试。系统私人 DNS 和已保存的偏好保持不变。

**强制停止**　优先使用普通开关。Enhance WebUI 的强制停止可能影响其他 AsteriskBOX 会话。操作后请核对进程和路由检查结果，确认已经断开。

## 文档

- [Root 后端文档](docs/root-backend.md)
- [订阅覆写设计](docs/SUBSCRIPTION_OVERRIDE_DESIGN.md)
- [订阅脚本 v1 格式](docs/subscription-script-v1.md)
- [sing-box 官方文档](https://sing-box.sagernet.org/installation/clients/sfa/)
- [架构与组件构建](docs/architecture.md)

## 许可证

上游 LICENSE 文件保持完整保留，包括其关于衍生作品不得未经许可使用原应用名称或暗示与原应用存在关联的附加限制。YJ-Network 使用独立产品名称，并非 SagerNet 官方应用。

[完整许可条款](LICENSE)

<details>
<summary>版权与许可声明</summary>

~~~text
Copyright (C) 2022 by nekohasekai <contact-sagernet@sekai.icu>

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program. If not, see <http://www.gnu.org/licenses/>.

In addition, no derivative work may use the name or imply association
with this application without prior consent.
~~~

</details>
