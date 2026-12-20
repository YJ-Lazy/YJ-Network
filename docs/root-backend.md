# SingBox_YJ Root backend

SingBox_YJ uses SFA for its Android UI, profiles, groups, subscriptions, VPN and libbox client. Root mode uses the GPL AsteriskBOX native backend and the root sing-box executable, not the VPN interface. LSPosed and AsteriskEnhance are not required. This is an experimental integration; device verification is required for each mode.

## Pinned inputs and corresponding source
- [AsteriskBOX v1.2.6](https://github.com/Asterisk4Magisk/AsteriskBOX/tree/v1.2.6), release universal APK SHA256 bfcf0eec4c90aa0454cea9f3237d9c648389b7269aca00cae9a8f212ef17803b. See upstream GPL-3.0 LICENSE and build scripts for the exact packaged binaries.
- [asteriskd](https://github.com/Asterisk4Magisk/asteriskd/tree/a4452547dbd166c9a988001f1543902ddcad1c91), supervisor and owned routing resources.
- [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel/tree/74a76b9eca60f34b72f333f8664d353a0c9adf20), 2.21.0 native TUN-to-SOCKS helper (upstream APK includes the AsteriskBOX patches/build recipe).
- [bpf2socks](https://github.com/Asterisk4Magisk/bpf2socks/tree/62d4a065cedef69f5cdad42a53dcf1b0767e4c37), [bpfmatcher](https://github.com/Asterisk4Magisk/bpfmatcher/tree/7822395eb543f49f0c2360580377b51f3c0205be).
- [reF1nd sing-box release](https://github.com/reF1nd/sing-box-releases/tree/v1.15.0-beta.1-reF1nd), upstream AsteriskBOX selects the reF1nd native executable. The existing versioned SFA libbox AAR remains unchanged for VPN and the Android API client.

Native binary preparation is reproducible using scripts/prepare-root-backend.py; the pinned supervisor and helper ELF files are extracted; the Root CLI library and launcher are rebuilt from pinned AndroidLibBoxLite source. No upstream application code or resources are extracted. Copyright and license notices of the upstream projects apply; see linked corresponding source, patches and build scripts.

## Root CLI ABI isolation

The AsteriskBOX `libsing-box.so` is a CLI launcher, not a self-contained core. Its matching upstream `libbox.so` exports `AndroidBoxCLI_v1`; the SFA JNI library does not. The original AsteriskBOX library omits Clash HTTP API, which causes profiles containing `experimental.clash_api` to fail at service initialization. The workflow builds AndroidLibBoxLite at the pinned revision with the additional `with_clash_api` tag, publishes a checksummed versioned Root AAR, and stages only its native library as `libsyjrootbox.so`. It recompiles the launcher from [AndroidLibBoxLite source](https://github.com/Asterisk4Magisk/AndroidLibBoxLite/tree/815c1e22032b8fe3e2759e53032a910ec949c776) with that sibling filename. The daemon filters `ANDROID_BOX_LIBRARY`, so a fixed sibling path is necessary. Both libraries remain separately packaged; VPN retains its original `libbox.so`. All four Root ABI libraries are checked for a defined, exported CLI symbol before packaging; the feature manifest must include `with_clash_api`. The Root CLI library uses Android API 26 (Android 8) minimum. Subsequent app builds reuse the verified Root AAR. The pinned upstream APK digest and launcher Git blob hash are verified. Device startup and VPN regression tests are still required.

## Run modes
- Automatic / VPN: unchanged SFA runtime.
- Root TUN: native sing-box TUN, auto_route and auto_redirect.
- Root TPROXY: daemon-owned transparent routing to tproxy inbound.
- Root TUN2SOCKS: daemon + hev-socks5-tunnel CLI and loopback SOCKS inbound.
- Root eBPF: native sing-box eBPF inbound (kernel support required).
- Root BPF2SOCKS: daemon + bpf2socks and loopback SOCKS inbound (kernel support required).

Settings > Service > Run mode uses the existing Material 3 cards and radio selection. Switch while stopped. Root runtime transforms only a private copy of the profile, preserving outbound groups, DNS and route structure. The TUN inbound tag is reused when changing capture mode. The authenticated loopback API is distinct from SFA Remote Control and is used by the original command client for groups, status and logs. Reload actions restart Root mode. Asteriskd provides the actual lifecycle and cleanup; the root Binder session checks its own PID and refuses to start over an active Asterisk instance. Never run two Root supervisors at once.

## Scope and limitations
Device and build validation pending. Scheduled Cron control, explicit monitor/standby, hotspot interface selection, optional service.d boot and AsteriskEnhance install/status are integrated. Wi-Fi/lock-screen automation and optional eBPF matcher controls are not ported. Incompatible profile-specific TUN capture policy is rejected when switching to a different transport. Keep the original profile. Root session logs are stored in an app-private syj-root/session directory; exported diagnostics must redact credentials. Core config is local and contains private subscription details. Test service startup/stop and route cleanup, Wi-Fi/mobile switches, IPv4/IPv6, private DNS/fake-IP, per-app settings, proxy group selection and URLTest for each mode. Keep eBPF modes explicit; no silent fallback.

### Recover a Root session after replacing the APK

The standard in-app installer validates the update, waits for the current service to stop and verifies the supervisor before installing. Stop manually before using an external installer. On the dashboard an existing Root grant allows a session check. You can also use **Settings → Service → Root session recovery** to check and close a previous session without Enhance.

With Enhance yjn-1.3.0 or newer, open the manager's KernelSU-compatible WebUI to inspect or close a session independently of the app, including scheduled standby. Starting requires an installed, configured app for Android user 0. The regular module action opens app settings. Unverified ownership blocks control. If the supervisor is gone, use the separate network audit in the app or Enhance 1.4.0. Reboot if the rules cannot be verified and connectivity remains broken. See [network routing](network-routing.md).

The app and module ship the same local, protocol-v2 client from [yjctl.c](../scripts/root-control/yjctl.c). The peer of each abstract Unix socket is checked against UID, PID, the installed executable path and the original session UUID in the launch arguments. A replaced APK can have a deleted executable. Shutdown requires the previously inspected session, an acknowledged clean stop and a closed listener. The session control helper never reads profile content, sends signals or flushes network rules. It reports an unknown result after a timeout or failed cleanup. There is no automatic reboot or remote listener.

Run `python3 scripts/root-control/test_control.py` and `node scripts/root-control/test_webui.js` from the repository. Test the APK and module on a rooted device with Root TUN and TPROXY. Include an external update, normal stop, app restart, standby, an unrelated supervisor, and a denied Root grant. Verify that no unrelated routes change. Module components are pinned in the builder. Bump the module version and code when updating them.

## Root automation and sharing

Settings > Service > Root automation and sharing. All settings default off, and changes apply to the next service cycle. Scheduled control passes five-field Cron expressions to asteriskd; use Enter scheduled standby to start the monitor without capturing traffic. Manual stop terminates the supervisor, including its schedule. The UI labels resident stopped/paused phases as scheduled standby. Cron defaults are 07:00/23:00 local time; edit before enabling. Upstream handles network readiness and the scheduled start/stop transitions.

Hotspot settings accept up to 64 distinct exact names (15 UTF-8 bytes each). Use the actual interface name, e.g. wlan0. The supervisor resolves address labels such as wlan0:1 when enumerating local addresses. Wildcards and loopback are rejected. TUN merges the interfaces into include_interface; eBPF uses the shared packet_rewrite plane; daemon-managed modes pass hotspotInterfaces to asteriskd. An empty list does not opt into shared capture.

Root boot installs only /data/adb/service.d/singbox_yj_start.sh; it waits for Android boot and owner-user unlock, then invokes the non-exported local foreground service with the current selected profile. Unlike the upstream direct daemon boot path, this avoids stale APK executable paths and reconstructs the current local API credentials. The script never resets boot properties. It is opt-in and may depend on root-manager/Android foreground-service behavior. Disable the switch to remove it. Existing SFA Android boot behavior is retained for non-Root modes.

DNS enhancement is YJ-Network Enhance 1.5.0, a dedicated source-built derivative of AsteriskEnhance v1.0.10, not LSPosed. Corresponding module source: https://github.com/Asterisk4Magisk/AsteriskEnhance/tree/b15d37f7aab4c4f0785a6e2ee407a315c8459cde . The build checks out the pinned upstream source and applies scripts/build-yj-enhance.py, compiles its four ABI libraries only when the versioned module is missing, publishes a permanent component release, and embeds the verified existing ZIP in subsequent APKs. Ordinary Debug builds do not upload another module ZIP. APK outputs remain direct. The user must explicitly install using a supported root manager with Zygisk Next already installed, and reboot manually. TPROXY and TUN2SOCKS require API 26+, BPF2SOCKS requires API 33+; TUN/eBPF retain core-managed DNS. Enabling the feature requests daemon protocol consumerVersion 2 and a SHA-256-derived core DNS generation; daemon startup fails if capability/preparation checks fail. DNS hijack is limited to the managed inbound on port 53. No automatic reboot, module enablement, or LSPosed changes.

Real-device validation is required for all four additions, especially scheduled resume, tethering, root-manager startup scripts and private DNS compatibility.

## Enhance card and live counters

The Android user 0 service exposes a read-only abstract Unix socket while running. Only a UID 0 peer can receive a frame. The module checks the peer UID against the installed app data directory. Root mode and the session UUID must match the separately verified running supervisor. Local VPN and proxy samples are accepted only without a Root supervisor. The original `yjctl status` and `stop` protocol remains independent of telemetry. A detached Root session can still be stopped without counters.

The statistics client subscribes to the local core when a reader connects and disconnects after readers go away or the screen turns off. Samples older than four seconds are discarded. The client never requests superuser access or queries a selected remote dashboard. No API credentials, destinations or profile details are included. A boot-time `service.sh` updates only the module description, using KernelSU's temporary `override.description` when available and replacing the description in this module's own `module.prop` on older managers. Managers choose when to reread the list. The WebUI reads `yjctl live` directly while visible, suspends polling during actions and confirmations, and discards stale replies.

Run `python3 -m unittest discover -s scripts/root-control` and `node scripts/root-control/test_webui.js` for host tests. On a device, check the app dashboard against the WebUI with notifications disabled, pause and resume scheduled service, restart with a different mode, switch the screen off and back on, and verify stale values clear after stopping.

## Dedicated YJ-Network Enhance

YJ-Network keeps the Android package `com.yjlazy.singbox`. Legacy `zygisk-next-singbox-yj-enhance` versions remain recognized for DNS only. Remove that module in the root manager and reboot before installing the new ID. The new module supplies the optional service recovery policy and its manager action opens Settings → Service. Recovery is off by default.

Module ID `zygisk-next-yj-network-enhance`, runtime version `yjn-1.5.0`, versionCode 6. The source transformation keeps the upstream GPL license, marks the fork in runtime metadata and log tags, and adds an executable identity check for control requests on top of the original root/PID checks. The module only accepts the installed YJ-Network asteriskd executable; INFO remains read-only for root callers. The app checks the running module identity before enabling enhanced DNS. The shared upstream abstract socket and recovery marker are deliberately kept for daemon compatibility; the original AsteriskEnhance module and this module cannot be used together. Installation refuses if the original module remains installed or loaded; remove it manually and reboot before switching. No automatic module removal, permission escalation, or reboot. The module is published independently by version and versionCode. Subsequent builds verify the stored checksums, recipe and module metadata; changes to the source or build recipe require a module version bump. A matching legacy cache may bootstrap the first permanent release. Both app and module require device testing. The module package is a ZIP because root managers require that format; APKs are still unwrapped.

## Root control protocol

The pinned asteriskd source (a4452547) uses schema 7 and control protocol 2, confirmed in asteriskd.h and runtime/control.c. Reject mismatched protocol, null phase, unexpected exit/result pairs and foreign supervisor ownership. Report failure component/code and exit/signal when available, not raw profile credentials. VPN path is unchanged. TUN2SOCKS supplies the helper IPv6 address when DNS enhancement requires it even for an IPv4-only capture profile.

## Root TUN initial rule setup

The Root-only recipe `clash-api-v2-tun-batch` applies `scripts/patch-root-tun.py` to the pinned reF1nd sing-tun revision [5619dd5e529c](https://github.com/reF1nd/sing-tun/tree/5619dd5e529c). It batches the creation and population of unreferenced chains via iptables-restore/ip6tables-restore with --noflush; it dry-runs first and replays the original argv sequence if the device cannot use the batch. Existing hook insertion order, UID/interface policies, dynamic updates and owned-resource cleanup remain unchanged. If the actual restore fails, upstream error handling performs cleanup rather than blindly replaying potentially committed chains. The VPN library and Enhance module are unchanged. On-device timing and routing tests are required.

## Root diagnostics and mode switching

Settings > Service > Root diagnostics can read the four most recent app-owned sessions through the Root Binder service, including the supervisor state, bounded app lifecycle history, classified asteriskd.log and error.log events. The report can be copied or shared after explicit user interaction, and the existing debug export includes logs/root_diagnostics.txt. Raw core messages, configuration files, secrets, URLs, and command arguments are not added to the Root report. Diagnostic categories may omit details; full native logs remain private.

Stopping during core API readiness now interrupts the readiness wait, and a supervisor failure during readiness is reported immediately on the next check. An owned supervisor that has not exited after shutdown/SIGTERM remains registered; another Root start is rejected until the old process has exited. No global firewall flush, forced SIGKILL, or shutdown of a foreign supervisor is performed. The app reports incomplete shutdown instead of silently treating it as successful. Test TUN → TPROXY → TUN and rapid start/stop on a physical device; successful compilation does not prove routing cleanup on Android.
