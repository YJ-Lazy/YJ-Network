#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0
# This late-start task only updates our module card. No service or network control.
modid=zygisk-next-yj-network-enhance
dir=/data/adb/modules/$modid
cd "$dir" || exit 1
[ -x ./yjctl ] && [ -f module.prop ] && [ ! -L module.prop ] || exit 1

# Prefer KernelSU's boot-scoped description. Managers without the configuration
# API read module.prop directly. Replace only that line, in a single rename.
backend=prop
if [ "$KSU_MODULE" = "$modid" ] && command -v ksud >/dev/null 2>&1; then
    backend=probe
fi
publish_card() {
    if [ "$backend" != prop ]; then
        if ksud module config set --temp override.description "$1" >/dev/null 2>&1; then
            backend=ksu
            return 0
        fi
        [ "$backend" = probe ] || return 1
        backend=prop
    fi
    [ -f module.prop ] && [ ! -L module.prop ] || return 1
    grep -qx "id=$modid" module.prop && grep -q '^description=' module.prop || return 1
    tmp=$(mktemp ./.yj-description.XXXXXX) || return 1
    if grep -v '^description=' module.prop > "$tmp" &&
        printf 'description=%s\n' "$1" >> "$tmp" &&
        chmod 0644 "$tmp" && mv -f "$tmp" module.prop; then
        return 0
    fi
    rm -f "$tmp"
    return 1
}
last=''
while [ -x ./yjctl ] && [ ! -e disable ] && [ ! -e remove ]; do
    summary=$(./yjctl card)
    case $? in
        0) interval=8 ;;
        10) interval=10 ;;
        11) interval=2 ;;
        *) interval=10; summary='服务状态未确认 · 请在 WebUI 检查' ;;
    esac
    if [ -n "$summary" ] && [ "$last" != "$summary" ]; then
        publish_card "$summary" && last=$summary
    fi
    sleep "$interval" || break
done
if [ "$backend" = ksu ]; then
    ksud module config delete --temp override.description >/dev/null 2>&1
elif [ -n "$last" ] && [ ! -e remove ]; then
    publish_card 'YJ-Network · 状态刷新已停止'
fi
