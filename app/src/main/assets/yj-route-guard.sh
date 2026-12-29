#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0
# Installed from the same build in the APK and Enhance. Only fixed platform
# commands are used. Never source a receipt or a list of rules as shell code.
set -f
umask 077
PATH=/system/bin:/system/xbin
export PATH
base=/data/adb/yj-network-routes
boot=$(cat /proc/sys/kernel/random/boot_id) || exit 1
[ -n "$boot" ] && [ "$(id -u)" = 0 ] || exit 1
mkdir -p "$base" && [ ! -L "$base" ] && chmod 700 "$base" || exit 1
cd "$base" || exit 1
case "$1" in begin|record|audit|clean) ;; *) exit 1;; esac
ctl=$2
# Exclude concurrent starts while a repair is being applied.
# Boot-scoped locks cannot strand repairs across a reboot.
case "$boot" in *[!a-f0-9-]*) exit 1;; esac
mkdir -p "$boot" && cd "$boot" || exit 1
base=$base/$boot
mkdir pending || { echo busy; exit 2; }
trap 'rm -rf "$base/pending"' EXIT
trap 'exit 1' INT TERM HUP
case "$3" in *[!a-f0-9-]*) exit 1;; esac
case "$4" in *[!0-9]*) exit 1;; esac
if [ "$1" = begin ] || [ "$1" = record ]; then [ "${#3}" = 36 ] || exit 1; fi
if [ "$1" = begin ]; then
    [ "$("$ctl" status)" = idle ] || exit 1
    rm -f armed
fi
# Only a narrow allowlist of the two pinned backends' chains and exact
# policy selectors. A broken/incomplete read never authorizes a repair.
aster='ASTERISK_(TPROXY6?_(PREROUTING|OUTPUT)|DNS_UID[46]|LOCAL[46]_(BEGIN|END))'
tun='sing-box-(prerouting(-local|-loopback|-mark|-prematch|-tproxy)?|postrouting|output(-loopback|-mark|-prematch|-protect|-tproxy)?|forward|input|reset|unreachable-(forward|output)|(cont|include|local|redirect)-[0-9]+)'
names="($aster|$tun)"
policy='^(14599: from all fwmark 0x20000000/0x60000000 lookup 160|12999: from all fwmark 0x21000000/0x61000000 lookup 160|9000: from all fwmark 0x200000/0x600000 goto 9002|9001: from all fwmark 0x400000/0x600000 lookup 2022|32768: not from all fwmark 0x200000/0x600000 lookup 2022)$'
read_state() {
    out=$1
    mkdir "$out" || return 1
    for family in 4 6; do
        tool=iptables
        [ "$family" = 6 ] && tool=ip6tables
        for table in mangle nat filter; do
            "$tool" -w 2 -t "$table" -S > pending/table 2>/dev/null || return 1
            # Include references from other chains in the comparison. They
            # disqualify the receipt rather than becoming removal targets.
            grep -E "^(-A|-N) $names( |$)| (-j|-g) $names( |$)" pending/table > "$out/$tool.$table" || [ "$?" = 1 ] || return 1
        done
        ip "-$family" rule show > pending/rules || return 1
        sed -E 's/[[:space:]]+/ /g;s/ $//' pending/rules > pending/normalized || return 1
        # Restrict the local-delivery route to the table also selected by
        # the pinned TProxy mark. A table shared with another user is left alone.
        : > "$out/route$family"
        if grep -E "$policy" pending/normalized | grep -q 'lookup 160$'; then
            ip "-$family" route show table 160 > pending/table160 || return 1
            if ! grep -Ev "$policy" pending/normalized | grep -Eq ' (lookup|table) 160( |$)' &&
                [ "$(wc -l < pending/table160)" -eq 1 ] &&
                grep -Eq '^local (default|0[.]0[.]0[.]0/0|::/0) dev lo( |$)' pending/table160; then
                cp pending/table160 "$out/route$family" || return 1
            fi
        fi
        grep -E "$policy" pending/normalized > "$out/ip$family" || [ "$?" = 1 ] || return 1
    done
    cat "$out/iptables.mangle" "$out/ip6tables.mangle" "$out/iptables.nat" "$out/ip6tables.nat" \
        "$out/iptables.filter" "$out/ip6tables.filter" > "$out/chains" || return 1
    # Include table/family boundaries in the fingerprint.
    (cd "$out" && sha256sum iptables.mangle ip6tables.mangle iptables.nat ip6tables.nat \
        iptables.filter ip6tables.filter ip4 ip6 route4 route6) > "$out/digest" || return 1
}
read_state pending/now || { echo incomplete; exit 1; }
cd pending/now || exit 1
tp=$(grep -cE '^-N ASTERISK_TPROXY' chains)
tn=$(grep -cE '^-N sing-box-' chains)
dns=$(grep -cE '(^-N ASTERISK_DNS_UID|--dport 53( |$))' chains)
v4=$(grep -c . ip4)
v6=$(grep -c . ip6)
device=0
[ ! -e /sys/class/net/syj0 ] || device=1
core=0
supervisor=0
command -v pidof >/dev/null || { echo incomplete; exit 1; }
for target in $(pidof libsing-box.so sing-box libasteriskd.so asteriskd libbpf2socks.so libhev-socks5-tunnel-cli.so libbpf-matcher.so 2>/dev/null); do
    case "$target" in *[!0-9]*) continue;; esac
    case "$(readlink "/proc/$target/exe")" in
        /data/app/*com.yjlazy.singbox-*/lib/*/libsing-box.so*) core=1;;
        */libasteriskd.so*|*/asteriskd*) supervisor=1;;
        *) [ "$core" = 1 ] || core=2;;
    esac
done
total=$((tp+tn+v4+v6))
cd "$base" || exit 1
state=$("$ctl" status) || { echo unverified; exit 1; }
if [ "$1" = begin ]; then
    if [ "$state" = idle ] && [ "$core" = 0 ] && [ "$supervisor" = 0 ] && [ "$total" = 0 ] && [ "$device" = 0 ] && [ ! -s pending/now/chains ]; then
        echo "$boot $3" > armed || exit 1
    fi
    echo ready
    exit 0
fi
# Record only after an empty baseline and a verified, live supervisor.
if [ "$1" = record ]; then
    [ "$(cat armed 2>/dev/null)" = "$boot $3" ] || exit 1
    case "$state" in
        "active tproxy running "*."$3")
            [ "$tp" -ge 2 ] && [ "$tn" = 0 ] && [ -n "$4" ] &&
                grep -Eq "^-A ASTERISK_TPROXY_PREROUTING .*--on-port $4( |$)" pending/now/chains || exit 1
            ! grep -q 'lookup 2022\|goto 9002' pending/now/ip4 pending/now/ip6 || exit 1
            ;;
        "active tun running "*."$3")
            [ "$tn" -gt 0 ] && [ "$device" = 1 ] && ! grep -q ASTERISK_ pending/now/chains || exit 1
            ! grep -q 'lookup 160' pending/now/ip4 pending/now/ip6 || exit 1
            ;;
        *) exit 1;;
    esac
    # A foreign caller chain must not be edited, even if it references a matching name.
    if grep '^-A ' pending/now/chains | grep -Ev "^-A ($names|OUTPUT|PREROUTING|POSTROUTING|INPUT|FORWARD) "; then exit 1; fi >/dev/null
    { echo "$boot $3"; cat pending/now/digest; } > pending/receipt && mv pending/receipt receipt || exit 1
    echo saved
    exit 0
fi
verdict=unknown
if [ "$total" = 0 ] && [ "$device" = 0 ] && [ ! -s pending/now/chains ] &&
    [ "$state" = idle ] && [ "$core" = 0 ] && [ "$supervisor" = 0 ]; then
    verdict=empty
    # Once the kernel is clean the old fingerprint must never authorize
    # cleanup of a future service that happens to reuse these chain names.
    if [ "$state" = idle ] && [ "$1" = audit ]; then rm -f receipt; fi
elif [ -f receipt ] && [ -f armed ] && [ "$(head -n 1 receipt)" = "$(cat armed)" ] &&
    [ "$(cut -d' ' -f1 armed)" = "$boot" ] && tail -n +2 receipt | cmp -s - pending/now/digest; then
    case "$state" in
        idle) if [ "$core" = 0 ] && [ "$supervisor" = 0 ] && [ "$device" = 0 ]; then verdict=residue; fi;;
        "active "*" running "*."$(cut -d' ' -f2 armed)") verdict=matched;;
    esac
fi
fingerprint=$(sha256sum receipt 2>/dev/null | cut -d' ' -f1)
if [ "$1" = audit ]; then
    [ "$verdict" = residue ] || fingerprint=none
    echo "$verdict $device $core $tn $tp $dns $v4 $v6 $fingerprint"
    exit 0
fi
[ "$verdict" = residue ] && [ -n "$3" ] && [ "$3" = "$fingerprint" ] || exit 1
# Re-read under the same lock. Only delete matching rules by specification,
# never by a mutable line number or by a shared priority alone.
read_state pending/check && cmp -s pending/now/digest pending/check/digest || exit 1
for family in 4 6; do
    tool=iptables
    [ "$family" = 6 ] && tool=ip6tables
    for table in mangle nat filter; do
        file=pending/check/$tool.$table
        [ -s "$file" ] || continue
        [ "$("$ctl" status)" = idle ] || exit 1
        {
            echo "*$table"
            sed -n 's/^-A /-D /p' "$file"
            sed -n 's/^-N /-X /p' "$file"
            echo COMMIT
        } | "$tool-restore" -w 2 --noflush || exit 1
    done
    while read -r pref rule; do
        [ "$("$ctl" status)" = idle ] || exit 1
        # Lines here already matched the anchored, constant policy grammar.
        ip "-$family" rule del pref "${pref%:}" $rule || exit 1
    done < pending/check/ip$family
    if [ -s pending/check/route$family ]; then
        ip "-$family" rule show > pending/rules || exit 1
        if grep -Eq '[[:space:]](lookup|table)[[:space:]]+160([[:space:]]|$)' pending/rules; then continue; fi
        [ "$("$ctl" status)" = idle ] || exit 1
        ip "-$family" route show table 160 > pending/verify || exit 1
        cmp -s pending/verify pending/check/route$family || exit 1
        ip "-$family" route del local default dev lo table 160 || exit 1
    fi
done
read_state pending/end || exit 1
[ ! -s pending/end/chains ] && [ ! -s pending/end/ip4 ] && [ ! -s pending/end/ip6 ] && [ "$("$ctl" status)" = idle ] || exit 1
rm -f receipt armed
echo cleaned
