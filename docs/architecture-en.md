# Architecture and component builds

[Back to YJ-Network](../README_EN.md)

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

### Root core and ABI isolation

The Root executable environment is not the same library as the Android VPN libbox:

- The original SFA VPN AAR remains responsible for VpnService and the Android API client.
- Root mode uses a separately built CLI library that exports the AndroidBoxCLI_v1 interface required by the AsteriskBOX launcher.
- The Root CLI build enables Clash API support for profiles using experimental.clash_api.
- The Root CLI AAR and launcher are packaged independently and reused through checksummed, versioned component releases.

This avoids replacing the VPN library with a Root CLI library that has a different native entry point and runtime contract.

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

## Debug builds

The Debug workflow restores the verified, versioned libbox.aar from this repository's Releases. If no matching core exists, it builds only missing libraries and publishes the merged and per-ABI AARs with SHA256SUMS as a permanent core release. The tag identifies the exact upstream revision, Go/NDK versions and binding recipe. App-only updates reuse the published VPN AAR.

The independent Root CLI core is built with Clash API from pinned AndroidLibBoxLite source and also reused via a checksummed versioned component release; it does not replace the VPN AAR. Core releases are not app update releases. arm64-v8a and universal Debug APKs are uploaded separately without ZIP wrapping. No upstream signing secrets are required.

## Independent Enhance module releases

The module version and versionCode are defined in scripts/build-yj-enhance.py. CI restores yj-network-enhance.zip from the permanent enhance-<version>-<versionCode> component release and verifies SHA256SUMS, build recipe and module metadata. Only a missing version needs first-time compilation (or recovery of a matching cached ZIP) and publication. Changes to source or build recipe require a version and versionCode bump; published artifacts are never overwritten.

Ordinary Debug builds upload only APKs. Official app releases still include the same verified module ZIP and embed it in the APK, without rebuilding it. Component releases are marked prerelease and do not replace the latest app release.
