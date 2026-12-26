#!/usr/bin/env bash
# Optional for web-only workers: UFW INPUT alone does not cover Docker DNAT.
set -euo pipefail
[[ $EUID = 0 ]]
for family in 4 6; do
    tool=iptables
    if [[ $family = 6 ]]; then tool=ip6tables; fi
    routes=$(ip "-$family" -j route show default)
    devices=$(python3 -c 'import json,sys;print(" ".join(sorted({r["dev"] for r in json.load(sys.stdin)})))' <<<"$routes")
    if [[ -z $devices && $family = 6 ]]; then continue; fi
    [[ -n $devices ]]
    "$tool" -w -C FORWARD -j DOCKER-USER
    chain=LOOMAI-WEB-IN
    if ! "$tool" -w -nL "$chain" >/dev/null 2>&1; then
        "$tool" -w -N "$chain"
        "$tool" -w -A "$chain" -m conntrack --ctstate ESTABLISHED,RELATED -j RETURN
        for port in 80 443; do
            "$tool" -w -A "$chain" -p tcp -m conntrack --ctdir ORIGINAL --ctorigdstport "$port" -j RETURN
        done
        "$tool" -w -A "$chain" -j DROP
    fi
    # Refuse a partial chain or an unrelated rule; never flush an existing firewall.
    [[ $("$tool" -w -S "$chain" | grep -c '^-A ') = 4 ]]
    "$tool" -w -C "$chain" -m conntrack --ctstate ESTABLISHED,RELATED -j RETURN
    for port in 80 443; do
        "$tool" -w -C "$chain" -p tcp -m conntrack --ctdir ORIGINAL --ctorigdstport "$port" -j RETURN
    done
    "$tool" -w -C "$chain" -j DROP
    for interface in $devices; do
        [[ $interface =~ ^[[:alnum:]_.-]+$ ]]
        "$tool" -w -C DOCKER-USER -i "$interface" -j "$chain" 2>/dev/null ||
            "$tool" -w -I DOCKER-USER 1 -i "$interface" -j "$chain"
    done
done
