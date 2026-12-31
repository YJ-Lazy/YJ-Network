# YJ-Network

**Language / 语言: [简体中文](README.md) | English**

YJ-Network is an independently maintained Android client based on [sing-box for Android](https://github.com/SagerNet/sing-box-for-android) and [AsteriskBOX](https://github.com/Asterisk4Magisk/AsteriskBOX). It is not an official SagerNet app.

## Install and connect

1. Open the [latest stable release](https://github.com/YJ-Lazy/YJ-Network/releases/latest). Choose **arm64-v8a.apk** for most phones or **universal.apk** if unsure. Use `SHA256SUMS` to verify the download. AAR files and the Root backend ZIP are for developers.
2. Import a local sing-box JSON profile or add a remote subscription. Select the profile you want to use.
3. Start with **VPN** and approve Android’s VPN prompt. Root, LSPosed and the Enhance module are optional.

Before upgrading, stop active services and back up profiles and scripts. If Android reports a signature conflict, verify your backup before uninstalling the old app.

## Choose a mode

VPN uses Android’s VPN service. The five Root modes use a separate core and require root access. Try Root TUN or TPROXY first on a rooted device.

| Mode | Implementation | Notes |
| --- | --- | --- |
| **Root TUN** | Native sing-box TUN inbound | Uses the core TUN stack, auto_route and auto_redirect. |
| **Root TPROXY** | sing-box TPROXY inbound + daemon-managed transparent routing | Captures traffic through Linux transparent proxy rules. |
| **Root TUN2SOCKS** | hev-socks5-tunnel + a loopback SOCKS inbound | Creates a TUN interface and forwards its traffic to the local SOCKS listener. |
| **Root eBPF** | Native sing-box eBPF inbound | Requires compatible kernel eBPF support. |
| **Root BPF2SOCKS** | bpf2socks + a loopback SOCKS inbound | Uses the BPF helper to bridge captured traffic to SOCKS; compatible kernel support is required. |

**Device verification:** Root TUN and Root TPROXY have been confirmed working on the currently tested device. TUN2SOCKS, eBPF and BPF2SOCKS still require separate verification on each target device and kernel. TPROXY and TUN2SOCKS require Android API 26 or later; BPF2SOCKS DNS enhancement requires API 30 or later and kernel support.

Root uses a runtime copy of the profile. Remove TUN-only options before switching to another mode. SOCKS bridges lose the original app identity. See [Root compatibility](docs/root-backend.md).

## Subscriptions

New subscriptions keep the original configuration by default. **Fetch & rewrite** applies the built-in template. For existing profiles, open **Subscription scripts** to choose a mode.

| Mode | Behavior |
| --- | --- |
| **Keep original** | Use the provider response without rewriting. This is the default. |
| **Built-in script A — 星 v7** | Apply the bundled node-free 星 v7 template. |
| **Custom script B** | Apply a user-provided declarative JSON Merge Patch script. |

Manual and scheduled updates start from the original subscription. If fetching, rewriting or validation fails, the last valid configuration stays active. Use trusted [JSON Merge Patch scripts](docs/subscription-script-v1.md) only. The rewrite engine accepts native sing-box JSON, not Clash YAML or node links.

## AWAvenue ad blocking

Tools → Network → AWAvenue ad blocking is off by default. The APK bundles [TG-Twilight's sing-box rules](https://github.com/TG-Twilight/AWAvenue-Ads-Rule/blob/0fa882e1479d6482d3311d8913de878e018585f0/Filters/AWAvenue-Ads-Rule-Singbox.json) (GPL-3.0). Update fetches and validates the main branch on demand. Failed updates retain the previous rules. Restart the service after updating or toggling. Filtering applies only to identifiable domains and IPs handled by the core. Profiles and app lists stay unchanged.

## Network routing and diagnostics

Open **Tools → Network routing**. **Tools → Enhanced routing** supports bulk assignments for selected allowlist apps or unselected blocklist apps. Out-of-scope rules pause until eligible again. Root diagnostics moved to Tools. Save per-profile rules while stopped. Root and VPN have independent settings. Routing is opt-in and changes only the runtime copy.

- Root TUN, TProxy and eBPF support app and user assignments, hotspot IPv4 sources, preferred and backup links, and optional cellular requests. Android VPN uses package and network conditions. Secondary Wi-Fi and simultaneous SIM data require device support.
- Compare planned routes with live core connections, inspect per-link DNS manually and review interface or system UID usage. Link changes can restart the Root session and interrupt traffic. Reject rules only cover matching captured traffic.
- The app and Enhance 1.4.0 WebUI can check and repair verified residual TUN or TProxy rules from this boot. Reboot if ownership cannot be verified and network issues persist.

Inspired by [MultiRoute](https://github.com/Linoleic/MultiRoute). These features do not require LSPosed. See [routing and validation notes](docs/network-routing.md).

## Dashboard network checks

The dashboard checks the default outbound once, 20 seconds after the local VPN, proxy or Root core is ready. A successful node switch replaces any pending check and tests the selected outbound. Rapid switches are combined into one check of the last selection. Stopping the service or entering Root standby cancels the checks and clears their results.

- Tap the quality or STUN badge to inspect the outbound, idle latency, UDP endpoint, NAT mapping and filtering. The UDP address may differ from the TCP exit seen by a browser. The latency result remains available if UDP fails.
- The rating estimates quality from idle latency. Up to 100 ms is good, over 250 ms is poor, and the rest is fair. The app requests cancellation as soon as the core reports idle latency. Open the full quality test in the details sheet to measure bandwidth and responsiveness under load.
- Automatic checks use the default sing-box network quality and STUN servers and consume data, including on metered connections. They are enabled by default. Disable them in the dashboard editor and use the refresh button to check manually.

## Background operation

- **Settings → App → Hide from Recents** hides the main task. The launcher icon and foreground notification remain available.
- **Settings → Service → YJ-Network Enhance → YJ-Network keep-alive** is off by default. Stop the service, follow the migration steps below to install the bundled Enhance module on a device with Zygisk Next, reboot manually and check module status before enabling it. The module manager action opens this page.
- Android can try to restore this app’s last working VPN, proxy or Root service after process reclamation. The app validates the module policy on recovery. A second interruption within 60 seconds of recovery ends the attempt. Scheduled standby resumes in standby. A manual stop or VPN permission revocation clears the session. Boot settings are independent and Android controls restart timing.

Stop the old Root session before upgrading. On Android 13 or later, optionally enable Root sleep support in Service settings and save while stopped. Light Doze defers periodic checks and updates. Deep Doze can suspend an idle core. This setting defaults to off.

## Optional Enhance module

Requires root and Zygisk Next. Stop the service, install `yj-network-enhance-*.zip` from the app release in your root manager and reboot. Update `a_yj_network` in place. If you use `zygisk-next-yj-network-enhance`, SingBox YJ Enhance or AsteriskEnhance, remove the old module and reboot before installation.

### Live statistics in the module manager

Install a matching app and Enhance yjn-1.5.0 or later, reboot after installing the module, then start the service in the app.

- **Module card** shows the mode, elapsed time, traffic used and current upload and download rates. The summary updates about every eight seconds while the screen is on. Refresh or reopen the module list if the manager caches it.
- **WebUI** opens from the module card's `<>` button. The visible page refreshes every second and also shows transfer totals by direction, connection counts and core memory. Updates pause during confirmations. VPN and proxy services are read-only here.
- **Scope** covers this local sing-box core session. Sampling pauses with the screen off and works independently of dynamic notifications. A missing or stale sample displays a dash. An older app or a detached Root session may still support control without live counters.

## Troubleshooting

### Recover a Root session after replacing the APK

The standard in-app installer validates the update, waits for the current service to stop and verifies the supervisor before installing. Stop manually before using an external installer. On the dashboard an existing Root grant allows a session check. You can also use **Settings → Service → Root session recovery** to check and close a previous session without Enhance.

With Enhance yjn-1.3.0 or later, open the manager's KernelSU-compatible WebUI to inspect or close a session independently of the app, including scheduled standby. Starting requires an installed, configured app for Android user 0. The regular module action opens app settings. Unverified ownership blocks control. If the supervisor is gone but routing remains broken, reboot the device.

**Private DNS conflict** — If prompted, retry without DNS enhancement for this session. Android Private DNS and saved preferences stay unchanged.

**Emergency stop** — Try the normal switch first. Force stop in Enhance WebUI can interrupt other AsteriskBOX sessions. Check the reported process and route status afterward.

## Documentation

- [Root backend documentation](docs/root-backend.md)
- [Subscription Override Design](docs/SUBSCRIPTION_OVERRIDE_DESIGN.md)
- [Subscription Script v1 format](docs/subscription-script-v1.md)
- [Official sing-box documentation](https://sing-box.sagernet.org/installation/clients/sfa/)
- [Architecture and component builds](docs/architecture-en.md)

## License

The upstream LICENSE is retained in full, including its additional restriction on derivative works using the original application's name or implying association with it. YJ-Network uses its own product name and is not an official SagerNet application.

[LICENSE](LICENSE)

<details>
<summary>Copyright and license notice</summary>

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
