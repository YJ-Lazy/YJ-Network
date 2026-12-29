# YJ-Network

**Language / 语言: [简体中文](README.md) | English**

YJ-Network is an independently maintained Android client built around the sing-box core and based on the upstream [sing-box-for-android (SFA)](https://github.com/SagerNet/sing-box-for-android) project. It is not an official SagerNet application.

YJ-Network retains SFA's configuration management, profiles, subscriptions, proxy groups and Android VPN service, while adding an independent Root runtime and a subscription override engine. The goal is to extend the existing client without replacing its original VPN path or changing the native sing-box configuration format.

## Development builds · Network routing

Open **Tools → Network routing** or **Settings → Service → Network routing**. Save per-profile rules while stopped. Root and VPN have independent settings. Routing is opt-in and changes only the runtime copy.

- Root TUN, TProxy and eBPF support app and user assignments, hotspot IPv4 sources, preferred and backup links, and optional cellular requests. Android VPN uses package and network conditions. Secondary Wi-Fi and simultaneous SIM data require device support.
- Compare planned routes with live core connections, inspect per-link DNS manually and review interface or system UID usage. Link changes can restart the Root session and interrupt traffic. Reject rules only cover matching captured traffic.
- The app and Enhance 1.4.0 WebUI can check and repair verified residual TUN or TProxy rules from this boot. Reboot if ownership cannot be verified and network issues persist.

Inspired by [MultiRoute](https://github.com/Linoleic/MultiRoute). These features do not require LSPosed. See [routing and validation notes](docs/network-routing.md).

## 1. Architecture overview

### Relationship with upstream SFA

| Area | Upstream SFA foundation | YJ-Network extension |
| --- | --- | --- |
| Android client | Material 3 UI, profile management and service controls | YJ product identity and additional Root / subscription settings |
| Configuration | Native sing-box JSON | Native format retained; validated rewrite pipeline added |
| Profiles and subscriptions | Local profiles, remote subscriptions and import | Per-profile override modes, raw subscription snapshots and rollback |
| VPN runtime | Android VpnService and original SFA libbox integration | Preserved as the normal VPN mode |
| Root runtime | No equivalent Root backend in the upstream SFA integration | Separate Root service, AsteriskBOX supervisor, Root CLI core and network helpers |
| Updates and components | Upstream distribution | YJ-managed app releases and separately versioned core / module components |

### Two independent runtime paths

YJ-Network deliberately separates the original VPN runtime from the added Root runtime:

~~~text
                         YJ-Network
                              |
                 Shared UI / profiles / config
                       /              \
                      /                \
              VPN runtime           Root runtime
                  |                      |
          Android VpnService       Root service/session
                  |                      |
          Original SFA libbox          asteriskd
                  |                 /     |      \
             sing-box VPN       Root CLI  helpers  routing
                  |                 |       |
          Android VPN interface  sing-box  Linux network stack
~~~

- **VPN mode** continues to use the upstream SFA VpnService and VPN libbox integration.
- **Root mode** uses Root privileges and the AsteriskBOX native backend to manage the system network. It does not route traffic through the Android VPN interface.
- The VPN libbox and Root CLI are separate build components. The Root CLI does not replace the original VPN AAR, so Root-specific changes should not require replacing the VPN runtime.
- Both modes build on the existing sing-box profiles, outbounds, proxy groups, DNS and route configuration. Root mode prepares a private runtime copy when transport-specific changes are needed.

This separation is intended to keep Root-mode failures isolated from the existing VPN path. It does not mean every profile option is supported by every Root transport; incompatible combinations should be rejected rather than silently weakened.

## 2. Root backend

YJ-Network adds a Root runtime based on the GPL-licensed [AsteriskBOX](https://github.com/Asterisk4Magisk/AsteriskBOX) architecture. The current integration uses the AsteriskBOX v1.2.7 helper baseline and asteriskd v2.5.10 (built from a pinned upstream source revision for all four ABIs), plus a separately built Root CLI core and native helper programs. The Root configuration schema is now version 9 and the control protocol remains version 2.

Root mode requires a working Root environment. **LSPosed and AsteriskEnhance are not required by the Root backend itself.** The separate YJ-Network Enhance DNS module is a distinct extension.

### Root runtime structure

~~~text
YJ-Network
    |
    v
Root service / Binder session
    |
    v
asteriskd supervisor
    |
    +-- Root sing-box CLI
    |
    +-- hev-socks5-tunnel (TUN2SOCKS)
    |
    +-- bpf2socks (BPF2SOCKS)
    |
    v
Linux routing, interfaces and packet handling
~~~

The supervisor owns the Root core and helper lifecycle, routing resources, readiness checks and cleanup. The app communicates with the authenticated local API for service status, logs and proxy-group operations. Only one Root supervisor should own the system network resources at a time.

### Root run modes

| Mode | Implementation | Notes |
| --- | --- | --- |
| **Root TUN** | Native sing-box TUN inbound | Uses the core TUN stack, auto_route and auto_redirect. |
| **Root TPROXY** | sing-box TPROXY inbound + daemon-managed transparent routing | Captures traffic through Linux transparent proxy rules. |
| **Root TUN2SOCKS** | hev-socks5-tunnel + a loopback SOCKS inbound | Creates a TUN interface and forwards its traffic to the local SOCKS listener. |
| **Root eBPF** | Native sing-box eBPF inbound | Requires compatible kernel eBPF support. |
| **Root BPF2SOCKS** | bpf2socks + a loopback SOCKS inbound | Uses the BPF helper to bridge captured traffic to SOCKS; compatible kernel support is required. |

The normal **VPN mode** remains separately available and is not one of the five Root modes.

### Root core and ABI isolation

The Root executable environment is not the same library as the Android VPN libbox:

- The original SFA VPN AAR remains responsible for VpnService and the Android API client.
- Root mode uses a separately built CLI library that exports the AndroidBoxCLI_v1 interface required by the AsteriskBOX launcher.
- The Root CLI build enables Clash API support for profiles using experimental.clash_api.
- The Root CLI AAR and launcher are packaged independently and reused through checksummed, versioned component releases.

This avoids replacing the VPN library with a Root CLI library that has a different native entry point and runtime contract.

### Configuration handling and compatibility

Root mode prepares a private runtime copy of the selected profile. It preserves outbounds, proxy groups, DNS and route structure while adapting the capture inbound and Root-specific settings. Starting Root mode does not directly rewrite the user's saved profile.

Some settings are transport-specific:

- Root TUN can retain supported TUN capture policies.
- If a profile still contains TUN-only capture fields when switching to a non-TUN Root transport, the app should reject the switch and explain why.
- Android VPN package rules are not automatically equivalent to Root UID rules. Use the corresponding per-app policy settings for Root mode.
- The current integration is designed around one managed TUN inbound. Conflicting or unsupported inbound layouts are rejected.
- eBPF and BPF2SOCKS depend on device kernel capabilities. There is no silent fallback to another mode.

**Device verification:** Root TUN and Root TPROXY have been confirmed working on the currently tested device. TUN2SOCKS, eBPF and BPF2SOCKS still require separate verification on each target device and kernel. TPROXY and TUN2SOCKS require Android API 26 or later; BPF2SOCKS DNS enhancement requires API 30 or later and kernel support.

Stop the old Root session before upgrading. On Android 13 or later, optionally enable Root sleep support in Service settings and save while stopped. Light Doze defers periodic checks and updates. Deep Doze can suspend an idle core. This setting defaults to off.

See [Root backend documentation](docs/root-backend.md) for pinned sources, build details, protocol, compatibility constraints and validation guidance.

## 3. Subscription override engine

YJ-Network adds an explicit rewrite pipeline for remote sing-box subscriptions. Each remote profile has its own override mode. The default is **Keep original**: existing profiles and newly imported profiles are not silently rewritten after an app upgrade.

### Entry points

**New remote profile**

The New Profile screen provides an explicit **Fetch & rewrite** action:

1. Enter the profile name and remote subscription URL.
2. Select **Fetch & rewrite** to download the provider response.
3. Apply the built-in 星 v7 template.
4. Validate the rewritten result with the bundled libbox core.
5. Create the profile only after the rewrite and validation succeed.

If the user does not select **Fetch & rewrite**, the subscription keeps the default no-rewrite behavior. A profile created after a successful rewrite stores built-in mode A for subsequent manual and scheduled updates. Changing the profile name or subscription URL invalidates the prepared result so stale content cannot be reused accidentally.

**Existing remote profile**

Each remote profile editor provides a dedicated **Subscription scripts** page with three mutually exclusive modes:

| Mode | Behavior |
| --- | --- |
| **Keep original** | Use the provider response without rewriting. This is the default. |
| **Built-in script A — 星 v7** | Apply the bundled node-free 星 v7 template. |
| **Custom script B** | Apply a user-provided declarative JSON Merge Patch script. |

The selected mode and custom script source are stored per profile. Users can edit, import and export custom scripts, and view the latest execution time and success/failure status. Switching back to Keep original restores the raw provider snapshot for the current subscription URL when available.

### Update and validation pipeline

Manual refresh and scheduled auto-update use the same pipeline:

~~~text
Fetch provider response
        |
        v
Keep an unchanged raw snapshot
        |
        v
Resolve the profile's override mode
        |
        +-- Keep original --> use provider response unchanged
        |
        +-- Built-in A ----> apply 星 v7 template
        |
        +-- Custom B ------> apply JSON Merge Patch
        |
        v
Validate effective config with Libbox.checkConfig
        |
        +-- Failure --> preserve previous valid config and report failure
        |
        v
Commit raw snapshot and effective config
        |
        v
If selected profile changed --> request service reload
~~~

Key behavior:

- The raw provider response is stored separately from the effective configuration. Each rewrite starts from the raw subscription, never from a previously rewritten result.
- The effective configuration must pass Libbox.checkConfig before it replaces the active profile.
- A failed fetch, parse, rewrite or validation does not intentionally replace the previous known-good configuration.
- File-write exceptions trigger an attempt to restore the previous active file and raw snapshot.
- The service is asked to reload only when the effective configuration of the currently selected profile actually changes.
- Manual and scheduled refresh share this pipeline, so scheduled updates do not bypass the selected override mode.

Note: AtomicFile protects individual file writes. The update spans multiple files and profile metadata, so it is **not a power-loss-atomic transaction across the entire filesystem and database**.

### Built-in script A — 星 v7

The bundled 星 v7 template targets the sing-box 1.15.0-alpha.17 configuration format. It accepts native sing-box JSON containing proxy outbounds and builds the template's node groups around the provider's outbounds.

The transformation:

- Adds a profile-specific prefix to imported proxy node tags to reduce collisions.
- Preserves supported proxy outbound configuration and handles supported detour references.
- Populates global and regional selector / URLTest groups from node names.
- Omits regional groups without matching nodes and repairs selector defaults.
- Retains the approved route and rule-set structure in the template (21 route rules and 25 rule sets).

The built-in template contains no provider credentials or subscription-specific node data.

### Custom script B — JSON Merge Patch v1

Custom B is **not JavaScript** and does not evaluate arbitrary code. It is a bounded, declarative JSON Merge Patch interpreter.

Example:

~~~json
{
  "version": 1,
  "patch": {
    "log": {
      "level": "warn"
    }
  }
}
~~~

Rules:

- Objects merge recursively.
- Arrays replace the corresponding target array.
- null removes the corresponding property.
- Other JSON values replace the target value.
- The script must contain exactly the supported version and patch fields, with version 1.

Execution limits and restrictions:

| Limit / capability | Policy |
| --- | --- |
| Script size | Maximum 256 KiB |
| Input and output configuration | Maximum 4 MiB each |
| JSON nesting depth | Maximum 64 levels |
| JavaScript / eval | Not supported |
| Android API / Java bridge | Not accessible |
| Shell execution | Not accessible |
| Arbitrary filesystem access | Not accessible |
| Network access | Not accessible |
| Reflection | Not accessible |

The result remains a normal sing-box configuration and can therefore enable functionality supported by sing-box itself. Only use scripts from trusted sources. Every result must pass native libbox validation before it becomes active.

### Test status, supported input and current limitations

**Device test status: the subscription override entry point has been tested on a real device and confirmed working.**

The override engine currently accepts **native sing-box JSON**. Direct Clash YAML conversion and node-share-link parsing are not part of this rewrite pipeline. Unsupported input formats or invalid rewrite results preserve the previous active configuration and report an error.

See [Subscription Override Design](docs/SUBSCRIPTION_OVERRIDE_DESIGN.md) and [Subscription Script v1 format](docs/subscription-script-v1.md) for implementation details.

## Dashboard network checks

The dashboard checks the default outbound once, 20 seconds after the local VPN, proxy or Root core is ready. A successful node switch replaces any pending check and tests the selected outbound. Rapid switches are combined into one check of the last selection. Stopping the service or entering Root standby cancels the checks and clears their results.

- Tap the quality or STUN badge to inspect the outbound, idle latency, UDP endpoint, NAT mapping and filtering. The UDP address may differ from the TCP exit seen by a browser. The latency result remains available if UDP fails.
- The rating estimates quality from idle latency. Up to 100 ms is good, over 250 ms is poor, and the rest is fair. The app requests cancellation as soon as the core reports idle latency. Open the full quality test in the details sheet to measure bandwidth and responsiveness under load.
- Automatic checks use the default sing-box network quality and STUN servers and consume data, including on metered connections. They are enabled by default. Disable them in the dashboard editor and use the refresh button to check manually.

## Background operation

- **Settings → App → Hide from Recents** hides the main task. The launcher icon and foreground notification remain available.
- **Settings → Service → YJ-Network Enhance → YJ-Network keep-alive** is off by default. Stop the service, follow the migration steps below to install Enhance yjn-1.6.0 on a device with Zygisk Next, reboot manually and check module status before enabling it. The module manager action opens this page.
- Android can try to restore this app’s last working VPN, proxy or Root service after process reclamation. The app validates the module policy on recovery. A second interruption within 60 seconds of recovery ends the attempt. Scheduled standby resumes in standby. A manual stop or VPN permission revocation clears the session. Boot settings are independent and Android controls restart timing.

## Debug builds

The Debug workflow restores the verified, versioned libbox.aar from this repository's Releases. If no matching core exists, it builds only missing libraries and publishes the merged and per-ABI AARs with SHA256SUMS as a permanent core release. The tag identifies the exact upstream revision, Go/NDK versions and binding recipe. App-only updates reuse the published VPN AAR.

The independent Root CLI core is built with Clash API from pinned AndroidLibBoxLite source and also reused via a checksummed versioned component release; it does not replace the VPN AAR. Core releases are not app update releases. arm64-v8a and universal Debug APKs are uploaded separately without ZIP wrapping. No upstream signing secrets are required.

### Recover a Root session after replacing the APK

The standard in-app installer validates the update, waits for the current service to stop and verifies the supervisor before installing. Stop manually before using an external installer. On the dashboard an existing Root grant allows a session check. You can also use **Settings → Service → Root session recovery** to check and close a previous session without Enhance.

With Enhance yjn-1.3.0 or later, open the manager's KernelSU-compatible WebUI to inspect or close a session independently of the app, including scheduled standby. Starting requires an installed, configured app for Android user 0. The regular module action opens app settings. Unverified ownership blocks control. If the supervisor is gone but routing remains broken, reboot the device.

### Live statistics in the module manager

Install a matching app and Enhance yjn-1.5.0 or later, reboot after installing the module, then start the service in the app.

- **Module card** shows the mode, elapsed time, traffic used and current upload and download rates. The summary updates about every eight seconds while the screen is on. Refresh or reopen the module list if the manager caches it.
- **WebUI** opens from the module card's `<>` button. The visible page refreshes every second and also shows transfer totals by direction, connection counts and core memory. Updates pause during confirmations. VPN and proxy services are read-only here.
- **Scope** covers this local sing-box core session. Sampling pauses with the screen off and works independently of dynamic notifications. A missing or stale sample displays a dash. An older app or a detached Root session may still support control without live counters.

## Independent Enhance module releases

YJ-Network Enhance uses ID `a_yj_network` (yjn-1.6.0, versionCode 7) to sort earlier within groups ordered by ID. Stop the service. Remove any earlier YJ-Network Enhance (`zygisk-next-yj-network-enhance`), SingBox YJ Enhance or AsteriskEnhance module using the root manager and reboot before installing the new module. Reboot again after installation. The Android package stays `com.yjlazy.singbox`.

The module version and versionCode are defined in scripts/build-yj-enhance.py. CI restores yj-network-enhance.zip from the permanent enhance-<version>-<versionCode> component release and verifies SHA256SUMS, build recipe and module metadata. Only a missing version needs first-time compilation (or recovery of a matching cached ZIP) and publication. Changes to source or build recipe require a version and versionCode bump; published artifacts are never overwritten.

Ordinary Debug builds upload only APKs. Official app releases still include the same verified module ZIP and embed it in the APK, without rebuilding it. Component releases are marked prerelease and do not replace the latest app release.

## Official releases

Official releases are opt-in: run **Build APKs and publish official releases** on dev with publish_release=true. Set a stable application version and increment VERSION_CODE in version.properties. Fill all three notes (apk_notes, module_notes, core_notes), explicitly stating unchanged components where appropriate. Ordinary Debug pushes never publish app releases.

An explicitly authorized dev commit beginning with [publish-release] can also request the signed release; it must include matching version-bound release-notes/v<version>.json and pass the same signing and asset checks.

Official builds use the private [Android-Signing signing center](https://github.com/YJ-Lazy/Android-Signing) by default. Configure only `CENTRAL_SIGNING_TOKEN` (Actions read/write on the central repository exclusively); the signing keystore and passwords stay in the signing center. The workflow builds unsigned APKs, requests signing, and verifies the source, SHA-256 and certificate before publishing. For explicitly authorized temporary testing releases only, use `debug_signing=true` or the `[publish-release-debug]` prefix. A different signing certificate may prevent in-place upgrades; back up profiles before migrating.

A release must include both signed standalone APKs, the separately installable DNS enhancement module ZIP, all five libbox AARs, the four-ABI Root backend archive, version metadata and SHA256SUMS. Notes list component versions, changes, and file purposes. The draft remains unpublished if any build, signature check, checksum, or upload fails. The published core-only release remains available for reuse; new core-only releases do not replace the latest application release.

## Documentation

- [Root backend documentation](docs/root-backend.md)
- [Subscription Override Design](docs/SUBSCRIPTION_OVERRIDE_DESIGN.md)
- [Subscription Script v1 format](docs/subscription-script-v1.md)
- [Official sing-box documentation](https://sing-box.sagernet.org/installation/clients/sfa/)

## License

The upstream LICENSE is retained in full, including its additional restriction on derivative works using the original application's name or implying association with it. YJ-Network uses its own product name and is not an official SagerNet application.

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

Central signing test: dispatch the dev workflow with `central_sign_test=true` (and `publish_release=false`) or use the `[central-signing-test] ` commit prefix. It uploads the verified ARM64 and universal APKs without publishing an application release.
