# Aigen Network — IPv6 Fault and Reconfiguration

> Public copy: MAC addresses, link-local addresses and remote-access details are redacted.

**Date:** 2026-07-21 (updated 2026-07-28)
**Site:** Aigen
**Status:** Resolved — LAN routed by OpenWrt, IPv6 disabled end to end, leak audit re-verified clean 2026-07-27. WAN watchdog in place and **proven working 2026-07-28** (two overnight outages, each self-healed in ~2 min, §5.4b). Separately, the carrier **transparently hijacks outbound UDP 53** into a resolver that never answers, taking DNS down site-wide from 02:00 local on 27 and 28 July; fixed with a UDP→TCP DNS relay on Pi-hole (§5.7). Two controlled power-cycle tests (§5.7b, §5.7c) established that the hijack is a **per-session lottery** — each mobile re-registration lands on a carrier gateway that either intercepts UDP/53 or does not (2 of 3 sessions were bad), which is why the nightly reboot introduced ~25 July started breaking DNS. The relay makes the outcome irrelevant, and recovery from a power failure is fully automatic: the watchdog restored the WAN unattended in 4 min in both tests, with LAN DNS never breaking. **Validated in production overnight 28→29 July (§5.7d): the nightly reboot again drew a hijacked gateway, and DNS stayed completely healthy — the fault recurred with zero user impact.** Watchdog now also detects DNS-layer failure, OpenWrt time is corrected and NTP pinned to IP literals (§5.6), and the 4.1 GB FTL database has been retired (§5.8).

---

## 1. Summary

Browsing was slow and socket connections dropped, worst in Firefox. The cause was
not the internet link — IPv4 was healthy throughout (0% packet loss, ~93 Mbit).
The 5G CPE was advertising IPv6 onto the LAN that did not work, so every client
took an IPv6 address and a dead DNS server, then had to time out and fall back to
IPv4 on each connection.

Resolved by moving the CPE into IP passthrough and putting an OpenWrt router in
front of the LAN. Router advertisements are link-local and are not forwarded by a
router, so the CPE's IPv6 can no longer reach any client.

---

## 2. Topology

### Before

```
TCL 5G CPE (192.168.1.1, DHCP off)
  └── LAN2 ── unmanaged switch ── everything
                                   ├── 3x TP-Link Deco APs (bridge mode)
                                   ├── Pi-hole 192.168.1.198 (DHCP + DNS)
                                   ├── HA OS 192.168.1.5
                                   └── ~36 hosts total
```

### After

```
TCL 5G CPE (IP-Durchleitung / passthrough)
  └── LAN2 ── OpenWrt WAN  eth0.2  10.40.255.243/24 via 10.40.255.1
              OpenWrt LAN  br-lan  192.168.1.1/24
                └── unmanaged switch ── everything (unchanged)
```

The LAN keeps `192.168.1.0/24`. Pi-hole still serves DHCP and hands out
`192.168.1.1` as the gateway — that address is now OpenWrt, so **no client
needed reconfiguring**, including all static hosts.

---

## 3. Root cause

The TCL HH515L (firmware `HH515L_TI_02.01_06`, ISP HoT/Austria) sent router
advertisements onto the LAN that could not work:

**Before the factory reset** — the APN profile was IPv4-only (`noIPv6`,
`internet.t-mobile.at`), so the WAN had **no IPv6 at all** (`IPv6-Adresse: --`),
yet the CPE still advertised a global prefix and a DNS server. Clients received
addresses routing into a black hole. The advertised RDNSS was
`fe80::<cpe-wifi>`, which decodes to the 2.4 GHz radio MAC
`<cpe-wifi-mac>` with a corrupted U/L bit — an address that answered nothing.
Clients placed it as `nameserver[0]`, ahead of Pi-hole.

**After the factory reset** — the reset replaced the custom profile with the ISP
default `0677 web`, which is dual-stack. IPv6 now genuinely routes upstream
(0% loss from the CPE to `2606:4700:4700::1111`), and the malformed RDNSS is gone
(it now correctly advertises its own LAN link-local). The corrupted RDNSS was
therefore a config artifact, not a firmware defect.

**But the RA is still unsafe to accept**, for two reasons:

1. `prefix info … valid time infinity, pref. time infinity` — infinite lifetimes
   on a 5G WAN that receives a **new prefix on every reconnect**. Old prefixes
   never expire and stay *preferred*, so hosts select long-dead source addresses
   and connections hang. HA OS had accumulated **eight** stale `2001:4bc9:*`
   addresses this way and Pi-hole **five**, most of them still preferred.
2. The RDNSS advertises the router as DNS, which lands ahead of Pi-hole on any
   v6-capable client — silently losing ad blocking and `pi.hole` local names.

The CPE web UI has **no IPv6 setting anywhere** and **no way to change the LAN
address**. Firmware was current; no update available.

---

## 4. Evidence

Captured RA (post-reset), via `sudo tcpdump -i en0 -n -vv 'icmp6 && ip6[40] == 134'`:

```
fe80::<cpe-lan> > fe80::<client>: ICMP6, router advertisement
  hop limit 64, Flags [other stateful], pref medium, router lifetime 1800s
  prefix info option: 2001:4bc9:c072:3b1b::/64
      Flags [onlink, auto], valid time infinity, pref. time infinity
  rdnss option: lifetime 1800s, addr: fe80::<cpe-lan>
  advertisement interval option: 600000ms
```

Symptom measurements, before any change:

```
curl -6 https://www.orf.at    → 15.0s timeout, connection never established
ping6 2606:4700:4700::1111    → 100% packet loss
curl -4 https://www.orf.at    → ttfb 0.162s, total 0.194s
ping 1.1.1.1                  → 0% loss
throughput                    → ~93 Mbit
```

IPv4 was never at fault. The fault presented as general "slow internet" and was
only visible via `ndp -p`, `scutil --dns` or a packet capture.

---

## 5. Changes applied

### 5.1 TCL 5G CPE

| Setting | Value |
|---|---|
| IP-Durchleitung (passthrough) | **enabled** |
| DHCP-Server | **enabled** (required — passthrough delivers the WAN IP by DHCP) |
| APN profile | `0677 web (Standard)` — ISP default, dual-stack |
| Admin UI | now only `http://tclwifi.net`, or a laptop on a spare LAN port with static `192.168.1.50/24` |

The DHCP server must be **on**. Passthrough hands the mobile IP to its single
client over DHCP; with it off, the OpenWrt WAN never receives an address. This
was the cause of the first failed attempt. Enabling it is safe only *after*
recabling, because the CPE's segment then contains nothing but the OpenWrt WAN
port and cannot collide with Pi-hole.

### 5.2 OpenWrt (25.12.1)

```sh
# LAN takes over the gateway address; Pi-hole keeps DHCP
uci set network.lan.ipaddr='192.168.1.1'
uci set dhcp.lan.dhcpv4='disabled'
uci set dhcp.lan.ignore='1'

# WAN as DHCP client (receives the passthrough address)
uci set network.wan.proto='dhcp'

# IPv6 fully off
uci delete network.lan.ip6assign
uci set dhcp.lan.ra='disabled'
uci set dhcp.lan.dhcpv6='disabled'
uci set dhcp.lan.ndp=''
uci delete network.globals.ula_prefix     # essential, see note
uci commit

/etc/init.d/odhcpd disable && /etc/init.d/odhcpd stop
/etc/init.d/network reload
ip -6 addr del fdd2:2b30:c1d1::1/60 dev br-lan   # clear already-assigned ULA

# IPv6 forwarding off, persisted. IPv4 forwarding deliberately left at 1.
cat > /etc/sysctl.d/99-disable-ipv6-forwarding.conf <<'EOF'
net.ipv6.conf.all.forwarding=0
net.ipv6.conf.default.forwarding=0
EOF
sysctl -p /etc/sysctl.d/99-disable-ipv6-forwarding.conf

# clear the dangling ULA routes odhcpd left behind
ip -6 route del fdd2:2b30:c1d1::/60 dev br-lan
ip -6 route del fdd2:2b30:c1d1::/48
```

> **Note.** The IPv6-off settings did not survive first setup. `ip6assign`,
> `odhcpd` and a ULA prefix `fdd2:2b30:c1d1::/48` were all still active and had
> to be cleaned up afterwards. Deleting `network.globals.ula_prefix` is
> essential — without it odhcpd recreates the ULA on the next reboot even while
> the service is disabled.

### 5.3 Per-device IPv6 disable

Applied before the OpenWrt migration. Now redundant, but retained as a safety net
in case OpenWrt is removed or reset.

| Host | Method |
|---|---|
| Mac (`.103`) | `networksetup -setv6off` on Wi-Fi, USB 10/100/1000 LAN, USB 10/100/1G/2.5G LAN, AX88179A, HP 3005pr dock, Thunderbolt Bridge |
| mm (`.167`) | same, on Ethernet / Wi-Fi / USB LAN / HP dock / Thunderbolt Bridge |
| pi 52 mediastack | `nmcli con mod "Wired connection 1" ipv6.method disabled`, same for `preconfigured` (wlan0) |
| HA OS (`.5`) | `ha network update end0 --ipv6-method disabled` |
| Pi-hole (`.198`) | stale addresses flushed only — stack left enabled, see below |
| pi 71 exbac | none needed — IPv6 stack not loaded at all |

**Pi-hole is deliberately different.** `pihole-FTL` binds `[::]:53`, so a blanket
`sysctl disable_ipv6=1` risks FTL failing to bind on restart and taking down DNS
*and* DHCP for the whole site. Only the five accumulated stale global addresses
were removed:

```sh
sudo ip -6 addr flush dev eth0 scope global
```

This leaves link-local, IPv4 and FTL's wildcard listener untouched. Because it
still accepts RAs, this host now serves as the site's **RA sensor** — if it ever
picks up a current-prefix global address again, something is leaking.

Deliberately **not** changed:

- `Twingate` and `Tailscale` services on mm — Tailscale uses IPv6 internally
  (`fd7a:115c:a1e0::/48`).
- Docker/supervisor ULAs: `fdcc:ad94:bacf:61a3::1/64` on pi 52 (serves the
  `10.42.42.0/24` container stack), `fd0c:ac1e:2100::1/48` and
  `fd5d:8229:1b58::1/64` on HA OS. A blanket `sysctl disable_ipv6=1` would have
  broken these — targeted per-interface changes were used instead.

### 5.4 WAN watchdog (added 2026-07-24)

The CPE is rebooted daily (scheduled on the CPE itself) to clear a memory leak.
On each reboot it re-registers on 5G and passes through a **new CGNAT IP**, but
OpenWrt holds a 24 h DHCP lease (`leasetime: 86400`, dictated by the CPE) and the
`eth0.2` carrier does **not** drop across the reboot — so netifd sees no link
event and keeps the stale IP and gateway for up to 12 h (DHCP T1). Internet is
dead until someone runs `ifup wan`.

The lease length cannot be shortened (the CPE dictates it) and there is no
carrier drop to trigger auto-renewal, so recovery is handled by a polling
watchdog on OpenWrt:

```
# /etc/crontabs/root
*/2 * * * * /root/wan-watchdog.sh
```

`/etc/init.d/cron enable && /etc/init.d/cron restart` (cron is off by default on
OpenWrt). Three targets with a 3 s timeout avoid a needless bounce on transient
loss to one host. Worst-case downtime after the daily reboot: ~2 min, self-heal,
no human. Also covers unscheduled 5G re-registrations, not just the reboot.

Verified 2026-07-24 by injecting a bogus default gateway (the exact post-reboot
condition) — the watchdog logged the failure and `ifup wan` restored the correct
route and connectivity. To remove: delete the crontab line and the script.

The current script (revised 2026-07-27, see §5.4a) is:

```sh
# /root/wan-watchdog.sh
#!/bin/sh
LOG=/root/wan-events.log
STATE=/tmp/wan-watchdog.up   # marker: were we up last tick?

wan_ip() { ip -4 addr show eth0.2 2>/dev/null | sed -n "s#.*inet \([0-9.]*\)/.*#\1#p"; }

for t in 1.1.1.1 8.8.8.8 9.9.9.9; do
    if ping -c1 -W3 "$t" >/dev/null 2>&1; then
        if [ ! -f "$STATE" ]; then
            echo "$(date "+%F %T") RECOVERED wan=$(wan_ip)" >> "$LOG"
        fi
        : > "$STATE"
        exit 0
    fi
done

IP=$(wan_ip)
case "$IP" in
    192.168.*) KIND="TCL-SIDE(passthrough-dropped, ifup wont help)";;
    "")        KIND="NO-LEASE";;
    *)         KIND="stale-lease?(bouncing)";;
esac
if [ -f "$STATE" ] || [ ! -e "$STATE" ]; then
    echo "$(date "+%F %T") DOWN wan=${IP:-none} $KIND" >> "$LOG"
fi
rm -f "$STATE"
logger -t wan-watchdog "no internet on 3 targets (wan=${IP:-none} $KIND); restarting wan"
ifup wan
```

`/root/wan-events.log` is on jffs2 and therefore **survives reboots and power
cycles** — `logread` is a RAM ring buffer and is wiped by exactly the event being
investigated. Only up→down and down→up transitions are recorded, so the file
stays small. Each line carries the WAN address and a classification, which is
what distinguishes the two failure modes:

| Log line | Meaning | Recoverable by `ifup wan`? |
|---|---|---|
| `stale-lease?(bouncing)` | held a `10.x`/`100.x` lease that no longer routes | yes — the designed case |
| `TCL-SIDE(passthrough-dropped…)` | WAN got a `192.168.1.x` private lease — the CPE is wedged and no longer passing through | **no** — needs the CPE power-cycled |
| `NO-LEASE` | no WAN address at all | usually CPE-side too |

### 5.4a Outage 2026-07-27 — the watchdog's blind spot

> **Superseded by §5.7a.** The reading below — that a wedged CPE caused this
> outage — was wrong. Pi-hole's query log later showed the fault was **DNS**,
> not routing: upstream replies fell to zero from 01:00 BST while ICMP kept
> working, which is exactly why the watchdog stayed silent. The section is kept
> because the passthrough-drop signature it documents is real and still worth
> recognising; it simply was not what happened on the 27th.

Internet died at **02:06** local and did not return until the CPE **and** OpenWrt
were manually power-cycled at ~09:38; Twingate recorded its connectors down 02:06
and back 09:46, giving an independent, trustworthy timestamp for a **7 h 40 min**
outage. The watchdog ran the whole time and could not fix it.

The recovery boot log showed the signature:

```
wan (2020): udhcpc: lease of 192.168.1.238 obtained from 192.168.1.1, lease time 86400
wan-watchdog: no internet on 3 targets; restarting wan
wan (2826): udhcpc: lease of 100.74.13.244 obtained from 100.74.13.1, lease time 86400
```

A `192.168.1.x` lease from `192.168.1.1` is a **private LAN address, not a CGNAT
passthrough address** — IP-Durchleitung had dropped and the CPE was answering as
an ordinary router. The cause is the CPE's memory leak: the daily 02:00 reboot
exists to clear it, but the reboot sometimes leaves the CPE wedged rather than
clean.

`ifup wan` only re-leases on the OpenWrt side. It cannot revive a hung CPE, so
the watchdog fired every 2 min for over seven hours with no effect. This is a
structural limit, not a bug — nothing on OpenWrt can power the CPE.

A real fix requires **switched power on the CPE**: a smart plug driven by Home
Assistant, cycling it when the internet has been down for more than ~8 min. Until
then the event log at least makes the failure mode unambiguous after the fact
instead of vanishing with the ring buffer.

Note on timestamps: the box has no RTC, so early boot lines carry a bogus date
until NTP corrects the clock (the log above reads `Jul 24 11:50` but is from the
27th). Treat pre-jump lines as same-boot, not literal. §5.6 fixes the timezone
and starts NTP; `wan-events.log` is written by cron, always after the correction.

### 5.4b Watchdog verified — outages of 2026-07-28

`wan-events.log` survived the night and recorded exactly what it was built for:

```
2026-07-28 02:02:09 DOWN wan=100.74.13.244 stale-lease?(bouncing)
2026-07-28 02:04:00 RECOVERED wan=10.44.251.76
2026-07-28 09:18:09 DOWN wan=10.44.251.76 stale-lease?(bouncing)
2026-07-28 09:20:00 RECOVERED wan=100.72.247.241
```

Two outages, both the recoverable `stale-lease` class, **each self-healed in
about two minutes** — against 7 h 40 m of manual downtime the previous day. The
CPE was **not** wedged on either occasion, so the power cycle performed that
morning was not what restored service; the actual fault that morning was DNS
(§5.7), a different layer entirely.

The CGNAT address changes on nearly every reconnect
(`100.74.13.244 → 10.44.251.76 → 100.72.247.241 → 10.167.206.172` inside a
day). Both `10.x` and `100.x` carrier ranges are normal. Only a `192.168.x`
lease, or none at all, indicates a CPE-side fault.

### 5.5 DNS cleanup (unrelated, found en route)

Several Mac services were hardcoded to `1.1.1.1` only, bypassing Pi-hole. Now
`192.168.1.198, 1.1.1.1` on USB 10/100/1000 LAN, AX88179A, Thunderbolt Bridge and
the HP dock. VPN services left on `1.1.1.1` deliberately — a tunnel should not
depend on a LAN-local resolver.

Also `~/alias/ssh_config` (symlinked from `~/.ssh/config`): `Host mm` pointed at
a dead `192.168.1.47`, corrected to `192.168.1.167`; an `owrt` host block was
added above the `192.168.1.*` wildcard, and the `192.168.1.72` block moved above
it too. ssh resolves each keyword to its **first** match, so any host needing a
non-default `IdentityFile` or `User` must appear above that wildcard — otherwise
its settings are silently dead.

### 5.6 OpenWrt timezone and NTP (added 2026-07-27)

The box shipped with timezone `UTC` / `GMT0` and `sysntpd` not running. The clock
was on the correct *instant* but displayed two hours behind local time (CEST =
UTC+2), which made every `logread` timestamp read as an hour-off mystery and
caused a false discrepancy when comparing against Twingate's local-time reports.

```sh
uci set system.@system[0].zonename='Europe/Vienna'
uci set system.@system[0].timezone='CET-1CEST,M3.5.0,M10.5.0/3'
uci commit system
/etc/init.d/sysntpd enable && /etc/init.d/sysntpd restart
/etc/init.d/system reload
```

Gotcha: the NTP daemon's process is named **`ntpd`** (started via `ujail`), not
`sysntpd` — `ps | grep sysntpd` returns nothing even when it is running. Check
with `/etc/init.d/sysntpd status` (`running`). There is still no RTC, so the
clock is only correct once NTP has run after boot.

**Updated 2026-07-28 — NTP pinned to IP literals.** The pool hostnames were
useless in practice: NTP has to resolve `*.openwrt.pool.ntp.org`, which is
impossible during a DNS outage, which is precisely when the clock drifts. The
box was found a full day behind (`2026-07-27` while it was the 28th), which
corrupted timestamps in `wan-events.log`. Now:

```sh
uci -q delete system.ntp.server
uci add_list system.ntp.server='162.159.200.1'   # time.cloudflare.com
uci add_list system.ntp.server='216.239.35.0'    # time1.google.com
uci add_list system.ntp.server='129.6.15.28'     # time-a-g.nist.gov
uci commit system && /etc/init.d/sysntpd restart
```

The clock corrected itself to `2026-07-28 11:06:51 CEST` immediately. UDP port
123 is not blocked (verified 17–132 ms), so this path stays available even when
UDP 53 does not.

### 5.7 Carrier blocks outbound UDP 53 (2026-07-28) — site-wide DNS outage

Reported as "ping 1.1.1.1 works, `nslookup hp.com` does not, and there is no DNS
server on the LAN". Pi-hole was healthy and answering — over **TCP**:

```
1.1.1.1   udp53=BLOCKED   tcp53=OK 45ms
8.8.8.8   udp53=BLOCKED   tcp53=OK 60ms
9.9.9.9   udp53=BLOCKED   tcp53=OK 45ms
```

The carrier blocks **outbound UDP destination port 53**, blanket across every
public resolver tried (Cloudflare, Google, Quad9, OpenDNS, AdGuard) and
persisting across CGNAT address changes. It is specific to port 53: UDP/123
(NTP) works fine, and TCP/53 to the same resolvers works fine.

The failure chain is what makes this look so strange from a client:

1. Pi-hole forwards queries upstream over UDP 53 → no answer ever comes back.
2. Queries stay open, retrying, until dnsmasq hits its **150-concurrent-query
   cap**: `WARNING in dnsmasq core: Maximum number of concurrent DNS queries
   reached (max: 150)`.
3. At the cap FTL **silently drops new UDP queries but still serves TCP**. So
   the host pings fine, a TCP DNS query still returns `rcode=0`, and every
   ordinary client — which asks over UDP — sees nothing at all.

Query *rate* was normal (~270/min), so this was never a flood. The real tell is
in `queries.status` in the FTL database: status **12 (retried)** and **14
(forwarded, not answered)** spike — 602 / 67 during the outage against 10 / 4
after the fix.

**Fix — a UDP→TCP DNS relay**, since the TCP path is untouched. No DoH/DoT
tooling was installed (`cloudflared`, `unbound`, `stubby`, `socat`,
`dnscrypt-proxy` all absent) and installing any of it needs working DNS, so the
relay is pure Python standard library:

`/usr/local/bin/dns-tcp-relay.py` listens on **127.0.0.1:5300**, forwards each
query to 1.1.1.1 / 9.9.9.9 / 8.8.8.8 over TCP (adding and stripping the two-byte
length prefix DNS-over-TCP requires), and returns the answer over UDP. It runs
as `dns-tcp-relay.service` (enabled, `Restart=always`, ordered
`Before=pihole-FTL.service`).

Pi-hole's upstream was repointed at it in **both** places, or a `pihole -r`
reconfigure would silently revert it:

```
/etc/dnsmasq.d/01-pihole.conf   server=127.0.0.1#5300
/etc/pihole/setupVars.conf      PIHOLE_DNS_1=127.0.0.1#5300   (PIHOLE_DNS_2 emptied)
```

Result: 41–86 ms resolution, ad-blocking unaffected, retries down 602 → 10.

**Gotcha that caused a second, self-inflicted outage:** the config backup was
first written to `/etc/dnsmasq.d/01-pihole.conf.bak-udp53`. dnsmasq parses
*every* file in that directory, so the backup was read as a second config and
FTL refused to start — `illegal repeated keyword at line 31`. Backups now live
in `/root/pihole-backups/`. Always run `pihole-FTL dnsmasq-test` before
restarting FTL.

This is a workaround, not a cure. If the carrier lifts the block, reverting is
just restoring the two upstream lines and disabling the service. A cleaner
long-term answer is proper DoH or DoT on port 443/853.

### 5.7a What actually changed — the nightly CPE reboot triggers it

The obvious objection is that this setup ran for years without a relay. Two
pieces of evidence explain what changed.

**It is interception, not a block.** Compare traceroutes from Pi-hole:

```
UDP 53:   1  192.168.1.1     2  1.1.1.1  1.4 ms     3  1.1.1.1     4+ *
UDP 123:  1  192.168.1.1     2  10.167.206.1        3  10.15.111.190   6  217.25.123.64 …
```

On port 53 the **carrier gateway answers as `1.1.1.1`, 1.4 ms away**, inside the
carrier network — the packets never leave it. The carrier transparently
redirects all UDP/53 to its own resolver. Port 123 takes the real path out. So
this is not a firewall drop; it is a DNS hijack whose resolver **accepts queries
and never answers**. TCP/53 is not intercepted, which is why the relay works.

**The trigger is the nightly reboot.** Pi-hole's query log, counted per hour
(BST; site local time is +1 h), shows the fault beginning at the same minute
every day:

| hour (BST) | Jul 26 | Jul 27 | Jul 28 |
|---|---|---|---|
| 00 | fwd 1430, reply 4644 | fwd 1336, reply 4066 | fwd 1517, reply 4638 |
| 01 | fwd 15881, reply 3786 | fwd 56433, **reply 32** | fwd 52422, **reply 0** |
| 02–07 | normal | **reply 0** | **reply 0** |
| 08 | normal | reply 4043 (power cycle) | partial |
| 09+ | normal | normal | normal after relay |

`reply=0` against 60–70 k forwards per hour is dnsmasq retrying into a void —
about 40× the normal forward rate, which is what exhausts the 150-query cap.
Every failure starts at **01:00 BST = 02:00 local**, the scheduled CPE reboot,
and persists until the CPE re-registers again (a manual power cycle) — 7 hours
on both the 27th and the 28th.

The daily reboot was only introduced around 25 July, to contain the CPE's memory
leak, and the 26th's reboot still came back healthy (replies continued) while the
27th's and 28th's did not. That the site ran for years without a relay, and that
each failure window opens at the reboot minute, are both solid observations —
but they are **correlation only**. The mechanism originally proposed here (a
fresh registration landing on a broken interceptor) was tested and disproved;
see §5.7b.

That the carrier intercepts UDP/53 is proven by the traceroute. That the nightly
re-registration is what lands the connection on a broken instance was inference
from the timing — and a controlled test has since **refuted it**, see §5.7b.

### 5.7b Controlled power-cycle test, 2026-07-28 11:34 — the re-registration theory fails

The CPE was deliberately power-cycled to test whether a fresh mobile
registration clears the hijack. Baseline immediately before: WAN
`10.167.206.172`, UDP/53 hijacked, TCP/53 47 ms, LAN DNS fine via the relay.

The watchdog handled the whole event unattended, and its classifier can be seen
working live:

```
11:36:09 DOWN wan=10.167.206.172 stale-lease?(bouncing)
11:38:09 DOWN wan=192.168.1.238 TCL-SIDE(passthrough-dropped, ifup wont help)
11:40:00 RECOVERED wan=100.88.190.248
```

Four minutes, no human action. Then, on that brand-new session:

```
1.1.1.1   udp53=NO REPLY (hijacked)   tcp53=OK 40ms answers=2
8.8.8.8   udp53=NO REPLY (hijacked)   tcp53=OK 54ms answers=2
9.9.9.9   udp53=NO REPLY (hijacked)   tcp53=OK 39ms answers=2
```

and traceroute still showed hop 2 answering as `1.1.1.1` in 1.17 ms.

**This fresh registration did not clear the hijack** — which at the time looked
like a refutation of §5.7a. A second controlled power cycle an hour later showed
that conclusion was drawn from too small a sample; see §5.7c.

**It is a black hole, not a substitute resolver.** A follow-up probe sent UDP/53
to `192.0.2.1` and `198.51.100.7` — TEST-NET addresses that route nowhere and
host nothing:

```
  udp53 192.0.2.1      no reply
  udp53 198.51.100.7   no reply
  udp53 1.1.1.1        no reply
```

A packet to TEST-NET can only be seen by something intercepting it, and nothing
replied. So the interceptor absorbs **every** UDP/53 packet regardless of
destination and answers none of them. Earlier wording in §5.7 describing it as a
resolver that "accepts queries and never answers" is right about the effect but
too generous about the cause: there is no working resolver behind it at all.

A second correction: the `192.168.1.238` lease is **not** by itself evidence of
a wedged CPE. It was observed here as a normal transient while the CPE booted,
before passthrough came up, and cleared on its own two minutes later. It only
indicates a fault if it persists.

The one thing that unambiguously worked: **LAN DNS never broke during the test.**
The relay held throughout, because it never touches UDP/53.

### 5.7c Second power-cycle test, 2026-07-28 11:50 — the hijack is a per-session lottery

A second deliberate power cycle, run to confirm behaviour after a power failure,
produced the opposite DNS result — and settles the mechanism.

The watchdog again recovered the link unattended in four minutes, with an
identical signature to the first test:

```
11:50:09 DOWN wan=100.88.190.248 stale-lease?(bouncing)
11:52:09 DOWN wan=192.168.1.238 TCL-SIDE(passthrough-dropped, ifup wont help)
11:54:00 RECOVERED wan=100.86.136.139
```

But on this session UDP/53 **works**:

```
1.1.1.1   udp53=OK 18ms answers=2     8.8.8.8  udp53=OK 27ms     9.9.9.9  udp53=OK 11ms
traceroute:  1 192.168.1.1   2 100.86.136.1   3 10.15.143.190   6 217.25.123.34
TEST-NET probes: no reply  →  nothing is intercepting
```

Hop 2 is now the **real** carrier gateway rather than something impersonating
`1.1.1.1`, and the TEST-NET probes go unanswered, which is the correct behaviour
when no interceptor exists.

Three sessions observed in one afternoon:

| session | WAN | UDP/53 |
|---|---|---|
| 1 | `10.167.206.172` via `10.167.206.1` | hijacked |
| 2 | `100.88.190.248` via `100.88.190.1` | hijacked |
| 3 | `100.86.136.139` via `100.86.136.1` | **clean** |

So the interception is **not** permanent on the APN, and it is **not** a
deterministic consequence of re-registration either. Each registration lands on
a carrier gateway that either intercepts UDP/53 or does not — roughly two in
three were bad in this sample. That reconciles every observation:

- Years of trouble-free operation on a single long-lived session that had landed
  on a clean gateway and never re-registered.
- Breakage beginning only after the nightly reboot was introduced (~25 July),
  which re-rolls the dice every night at 02:00 local.
- The 26th's reboot landing clean, the 27th's and 28th's landing bad.
- The 27th's power cycle genuinely fixing DNS — it drew a clean gateway.
- The first test above failing to fix it — it drew another bad one.

§5.7a was therefore closer to correct than §5.7b's flat refutation, which
generalised from a single sample. The accurate statement is probabilistic: a
re-registration *may* clear the hijack, and cannot be relied on to.

Practical consequences:

- **The relay is the fix.** Its value is precisely that the hijack is a lottery:
  without it, roughly two of every three nightly reboots would take DNS down for
  the whole day. With it, the outcome no longer matters.
- Keep the nightly reboot for the memory leak. It is not the underlying fault,
  and removing it would only freeze whichever gateway you currently hold.
- Do not power-cycle the CPE to fix DNS. It is a coin flip costing ~7 minutes of
  downtime, and the relay already makes the result irrelevant.
- Recovery from a power failure is **fully automatic**: the watchdog restored the
  WAN unattended in 4 minutes in both tests, and LAN DNS never broke in either.

### 5.7d Overnight validation, 2026-07-29 — the fault recurred and nobody noticed

The night of 28→29 July is the decisive test, because the trigger fired exactly
as on the two preceding nights and produced **no outage at all**.

The scheduled CPE reboot ran, and the watchdog restored the link unattended in
two minutes:

```
2026-07-29 02:02:09 DOWN wan=100.86.136.139 stale-lease?(bouncing)
2026-07-29 02:04:00 RECOVERED wan=10.46.248.21
```

The new session drew a **bad** gateway, which the lottery logger caught at the
first check after the reconnect (Pi-hole logs in BST, so 01:10 BST = 02:10
local, six minutes after recovery):

```
2026-07-28 13:37:24 udp53=CLEAN     (was unknown)
2026-07-29 00:00:01 udp53=CLEAN     (unchanged, daily heartbeat)
2026-07-29 01:10:09 udp53=HIJACKED  (was CLEAN)
```

That is the same condition that caused seven-hour blackouts on the 27th and
28th. This time DNS was untouched:

| hour BST (local) | fwd | reply |
|---|---|---|
| 00 (01) | 1329 | 4343 |
| 01 (02) — reboot | 2362 | **4011** |
| 02 (03) | 1629 | 4916 |
| 03 (04) | 1365 | 3954 |
| 04–07 (05–08) | ~1300 | ~3900 |

Replies stayed normal straight through the reconnect, against `reply=0` and
60–70 k retries per hour on the two previous nights. Concurrent-query cap
warnings for the whole night: **1**, during the two-minute WAN gap, versus 44–47
on the 27th and 28th.

So the relay absorbed the failure completely and invisibly.

**Repeated again the following night (29→30 July).** Identical two-minute
recovery (`02:02:09 DOWN wan=10.46.248.21 → 02:04:00 RECOVERED
wan=10.158.51.73`), and the new session was measured directly as hijacked
(UDP/53 no reply on all three resolvers, TCP/53 34–55 ms). DNS again unaffected:
forwards 1250–2050/h against replies 3400–5200/h, and **zero** concurrent-cap
warnings for the whole day.

Running tally across five observed sessions: **four hijacked, one clean.** Three
consecutive nightly reboots have now hit the fault and none produced an outage.
Leaving this to chance was never viable; the relay is what makes it a non-event.

`/usr/local/bin/dns-lottery-check.py` on Pi-hole (cron `/etc/cron.d/dns-lottery`,
every 10 min) records the outcome. It is needed because the OpenWrt watchdog's
DNS probe resolves *through* Pi-hole and therefore through the relay over TCP,
so it passes even when UDP/53 is hijacked and would never reveal the nightly
result.

It logs on every state change, plus **two heartbeats a day** — one after
midnight and one after **02:30**. The second was added on 30 July: originally
there was only a midnight heartbeat, so a reboot landing on the same state as
before wrote nothing at all, leaving a blank log ambiguous between "unchanged"
and "not checked" (that ambiguity had to be resolved by hand with a direct probe
on the 30th). Since the CPE reboots at 02:02 and recovers by ~02:04, a 02:30
heartbeat always records the post-reboot state explicitly:

```
2026-07-30 00:00:10 udp53=HIJACKED  (unchanged, daily heartbeat)
2026-07-30 09:00:27 udp53=HIJACKED  (unchanged, post-reboot heartbeat)
```

The day is split into `pre-reboot` and `post-reboot` slots at 02:30, giving
exactly two heartbeats per day regardless of how often cron fires.

### 5.7e The CPE itself is the likely interceptor (2026-08-01)

Investigating whether the CPE could be rebooted on a fixed interval turned up a
better lead. Under passthrough the CPE is **not** invisible: the default gateway
`10.45.79.1` carries MAC `<cpe-lan-mac>`, which is the CPE's own LAN MAC —
the same one that appeared in the original RA capture as
`fe80::<cpe-lan>`. It is directly reachable from the LAN.

A port scan (run from Pi-hole, since busybox `nc` on OpenWrt has no timeout
flag and simply hangs on filtered ports) found **53, 80 and 443 open**. Querying
the CPE's own resolver is decisive:

```
CPE dns/udp: timeout            <- its own resolver is dead on UDP
CPE dns/tcp: rcode=0 answers=1  <- and healthy on TCP
```

That is the exact site-wide symptom, reproduced on the CPE itself. The most
economical explanation is that the CPE transparently redirects outbound UDP/53
into its own DNS proxy, whose UDP side is broken, while TCP/53 passes through
untouched — which is why the relay works and why every public resolver behaves
identically. It also reframes §5.7c: the "lottery" is most likely **the state
the CPE's DNS proxy comes up in after each reboot**, not a carrier gateway drawn
at random.

This is strong evidence, not proof. Hop 2 carrying the CPE's MAC does not by
itself prove hop 2 *is* the CPE, since a passthrough implementation proxy-ARPs
for the upstream gateway. The direct probe of `10.45.79.1:53` is the stronger
part, being about the CPE itself rather than about hop attribution.

**Falsifiable prediction:** on a session where the lottery comes up `CLEAN`,
`10.45.79.1:53` should answer over **UDP** too. If a clean session still shows a
UDP-dead CPE resolver, this explanation is wrong. Worth checking the next time
`dns-lottery.log` records a `CLEAN` transition.

If it holds there may be a real cure rather than a workaround: a "DNS proxy" or
"DNS relay" setting in the CPE UI would stop the redirect at source.

**Checked 2026-08-02 — no such setting exists.** The complete menu tree is:

```
Mobilfunknetz  Mobile Verbindung | Profilverwaltung | Mobile Netzwerkeinstellungen |
               SIM-PIN-Verwaltung | Band-Auswahl
WLAN           Grundlegend | Erweitert | Gast-Netzwerk | WPS
Router         DHCP | DDNS | DHCP-Reservierung | VPN | VPN-Durchleitung | ALG
Firewall       IP-Filter | MAC-Filter | Port-Weiterleitung | DMZ
Erweitert      WAN | QoS | UPnP | IP-Durchleitung | Bridge-Modus | Jugendschutz |
               Ping/Traceroute | Dual-WAN-Einstellung
System         Geräteinformationen | Anmeldepasswort | Auto-Abmeldung | Systemzeit |
               Kontrollleuchte | Regelmäßiger Neustart | Ein-Klick-Diagnose |
               Sichern und wiederherstellen | Neu starten und zurücksetzen |
               Firmware-Update
```

Nothing exposes DNS proxying or relaying. So even if §5.7e is right about the
CPE being the interceptor, **there is no UI control to disable it** — the relay
remains the fix. The only remaining avenues would be the CPE's own HTTP API
beyond what the UI exposes, or replacing the CPE.

**The admin UI is reachable from the LAN after all** — the notes in §5.1 and §8
saying it needs a laptop on a spare CPE LAN port are wrong. `http://10.45.79.1`
301s to `http://tclwifi.net`; sending that Host header returns the Vue SPA with
HTTP 200, and its API endpoints answer 403 without a session. This is now
automated — see §5.9.

### 5.7f Restarting the CPE on a fixed interval

The 1 August check found the scheduled reboot had simply not run: no
`wan-events.log` entry, and the DHCP log shows the 02:02 renew succeeding
against the same gateway with the same lease, so the mobile session was never
broken. The CPE's own scheduler is therefore not dependable.

**Inspected in the UI on 2026-08-02, and the configuration is already correct:**

```
Regelmäßiger Neustart: ON
Neustarttyp:           Gerät        (full device reboot, not WLAN-only)
Geplante Zeit:         02 : 00
Woche:                 Mo Di Mi Do Fr Sa So   (all seven days checked)
```

So Saturday's miss was an **execution** failure by the CPE firmware, not a
misconfiguration — there is nothing to correct. The CPE clock was checked as the
obvious suspect and is fine: it read `02/08/26 17:36:48` against 17:37:0x on the
Mac, OpenWrt and Pi-hole, roughly 20 s of drift. Timezone is `(UTC+01:00)
Europa/Wien` with DST applied correctly.

**There is no fixed-interval option.** The scheduler offers only a weekly
day-of-week picker plus a time of day, so "every N hours" cannot be expressed.
Daily at 02:00 on all seven days is already the closest available setting.

Options for making it dependable, in increasing order of reliability:

1. **The CPE's built-in schedule** — what is in use, and what missed. Whether it
   offers a fixed *interval* rather than a fixed *time* needs the UI, now known
   to be reachable from any LAN browser (above).
2. **Drive it over HTTP from OpenWrt or Pi-hole** on any cron interval. The UI
   is reachable and the SPA's API is a normal HTTP endpoint, so a scripted login
   plus reboot call is feasible; it needs the admin session flow working out
   first, and would have to tolerate the gateway address changing.
3. **A switched plug** — the only method that also recovers a wedged CPE, and
   the one that does not depend on the CPE's own software being healthy.

Worth noting the reboot is no longer load-bearing for DNS: the relay covers the
hijack either way, so the only remaining reason to reboot is the memory leak.
One missed night caused no harm.

**Every night since (2–5 August) fired on time**, so 1 August stands as an
isolated skip rather than a broken schedule — but a scheduler that silently
missed one night without warning is still not something to depend on.

| Night | WAN down | Recovered | New WAN | 02:30 lottery |
|---|---|---|---|---|
| 1 Aug | — | — | *reboot never ran* | HIJACKED |
| 2 Aug | 02:02:09 | 02:04:00 | `10.203.179.122` | HIJACKED |
| 3 Aug | 02:02:09 | 02:04:00 | `100.95.117.205` | HIJACKED |
| 4 Aug | 02:02:09 | 02:04:00 | `10.181.99.5` | HIJACKED |
| 5 Aug | 02:02:09 | 02:04:00 | `10.202.253.37` | HIJACKED |

The timing is identical to the second every night: down at 02:02:09, back at
02:04:00. OpenWrt's own uptime keeps climbing across all of them (8 d on
5 August), confirming only the CPE cycles. The address alternates freely between
`10.x` and `100.x`, which is normal carrier behaviour and not a state change.

**Running tally: 10 of 11 sessions hijacked.** CLEAN is now clearly the rare
draw, and the relay is permanent infrastructure rather than a stopgap — every
one of these nights would have been a multi-hour DNS outage without it.

**One anomaly, on 4 August only:** the watchdog logged `DNS-DOWN` at 02:00:20,
recovering at 02:04:01 alongside the WAN.

```
2026-08-04 02:00:20 DNS-DOWN resolver=192.168.1.198 (ping OK; ifup wan will NOT help …)
2026-08-04 02:02:09 DOWN wan=100.95.117.205 stale-lease?(bouncing)
2026-08-04 02:04:00 RECOVERED wan=10.181.99.5
2026-08-04 02:04:01 DNS-RECOVERED via 192.168.1.198
```

This is not a false positive — the watchdog only reaches that branch after ICMP
to 1.1.1.1/8.8.8.8/9.9.9.9 succeeds, so for those four minutes ICMP genuinely
worked while name resolution did not. The likely mechanism is that **the relay
forwards over TCP**, and the CPE tearing down its mobile session kills
established TCP flows while ICMP still passes. It was confirmed *not* to be the
old failure mode: zero concurrent-query cap warnings in the entire Pi-hole log,
no SERVFAILs, and the relay's journal silent for the window.

So LAN DNS is unavailable for the ~2–4 minute reboot window — which was always
true, but invisible before the probe existed to look. It did not recur on the
5th, so the exact timing depends on how each teardown happens to land. At 02:00
nobody notices; a small upstream cache in the relay would paper over it if it
ever matters, but it is not worth the moving part.

---

### 5.8 The watchdog probes DNS separately

The original watchdog only compared the WAN lease against the last known good
address, so it saw nothing wrong during the 28 July site-wide DNS
outage — 1.1.1.1 answered pings the whole time. It now checks the DNS layer
separately, and treats it as a distinct class because `ifup wan` cannot fix it:

```
2026-07-28 11:10:12 DNS-RECOVERED via 192.168.1.198
… DNS-DOWN resolver=192.168.1.198 (ping OK; ifup wan will NOT help …)
```

Getting a working probe took two attempts. This OpenWrt build has **no
`nslookup`, no `timeout`**, and only the minimal busybox `nc` (TCP only, no
`-u`/`-w`), so the first version exited 127 every run and logged false
`DNS-DOWN` entries. A TCP-based probe would have been worthless anyway — TCP 53
kept working right through the outage. The working approach:

1. Point OpenWrt's own dnsmasq at Pi-hole
   (`dhcp.@dnsmasq[0].server=192.168.1.198`, `noresolv=1`). It had been
   forwarding to the carrier resolvers over the blocked UDP 53, so the router
   itself could not resolve names either.
2. Probe with `ping -c1 -W4 one.one.one.one` — the only tool present that
   resolves at all. The name must resolve over UDP 53 via Pi-hole before a
   packet is sent, and the ICMP loop above has already proven connectivity, so
   a failure is attributable to DNS.

Verified in both directions: the probe logs `DNS-RECOVERED` when healthy, stays
silent on subsequent ticks, and a negative test against an unresolvable name
produced the `DNS-DOWN` line as intended.

#### Probe corrected 2026-07-31 — it had two defects

Its first real firing was a **false alarm**:

```
2026-07-30 20:08:04 DNS-DOWN resolver=192.168.1.198 (ping OK; ifup wan will NOT help …)
2026-07-30 20:10:00 DNS-RECOVERED via 192.168.1.198
```

Pi-hole was serving normally throughout — replies per minute across 20:00–20:15
never dipped (`20:08 fwd=26 reply=70`), and neither `pihole-FTL` nor
`dns-tcp-relay` restarted or logged anything. Two defects were responsible:

1. **A single ICMP packet decided the verdict.** `ping -c1` to a hostname was
   used as a DNS test, so one dropped echo reply read as a DNS outage. Now three
   attempts two seconds apart, and only a clean sweep of failures counts.
2. **The probe usually never reached Pi-hole.** OpenWrt's own dnsmasq cached the
   answer — Pi-hole's log contains **zero** `one.one.one.one` lookups for that
   window, so the "DNS check" had been testing a local cache entry. OpenWrt's
   cache is now disabled (`dhcp.@dnsmasq[0].cachesize=0`), which costs nothing
   here because LAN clients resolve against Pi-hole directly and OpenWrt's own
   lookups are rare (NTP is pinned to IP literals).

Confirmed after the change: every probe now appears in Pi-hole's log as
`query[A] one.one.one.one from 192.168.1.1`.

A proper `dig` would be the honest fix, but this build has **828 KB** free on
`/overlay` and no `opkg` (OpenWrt 25.x uses `apk`), so ping remains the only
tool available that resolves at all. The two `DNS-DOWN`/`DNS-RECOVERED` entries
from 20:08 are left in `wan-events.log` as an accurate record of the misfire.

**FTL database.** `/etc/pihole/pihole-FTL.db` had reached **4.1 GB** (normal is
under 100 MB), making FTL take ~20 s to start and forcing housekeeping to delete
~1500 rows every 10 minutes. `MAXDBDAYS=30` is now set in
`/etc/pihole/pihole-FTL.conf` to bound future growth.

Clearing the existing bulk needed care: a live `sqlite3 .backup` fails with
`database is locked` while FTL holds the file, and an in-place `DELETE` +
`VACUUM` would have kept DNS down for minutes. Instead FTL was stopped, the file
**moved** aside (instant, same filesystem) and FTL restarted on a fresh
database — **about one second of downtime**. FTL now starts in 1 s instead of
20 s.

The retired 4.1 GB file was initially kept for offline trimming, but the
`DELETE` over millions of rows proved far slower than the history was worth and
it was **deleted outright**, freeing 4.1 GB (disk use 6.7 GB → 2.6 GB). Pi-hole's
query history therefore starts fresh from 2026-07-28; `MAXDBDAYS=30` keeps it
bounded from here.

Two traps worth remembering from the cleanup. In Pi-hole v5.18 `queries` is a
**view** over `query_storage`, so `DELETE FROM queries` fails with
`cannot modify queries because it is a view`. And `pkill -f <script>` run over
SSH **kills its own session**, because the remote shell's command line contains
the pattern — kill by explicit PID instead.

### 5.9 CPE admin UI reachable from the LAN (2026-08-02)

`http://tclwifi.net` now works from any LAN client. The obstacle was never
reachability but naming: the CPE only serves its UI for that Host header, and it
sits at OpenWrt's WAN gateway address, which changes on every re-registration —
nightly in practice.

`/usr/local/bin/tclwifi-dns.sh` on Pi-hole keeps a local DNS record pointing at
the current address, run from `/etc/cron.d/tclwifi-dns` at **03:00** — after the
02:02 reboot and its ~02:04 recovery.

Pi-hole cannot read the gateway from OpenWrt (no key in that direction), so the
CPE is discovered as **hop 2 of a traceroute**: hop 1 is OpenWrt, hop 2 is the
CPE. The address is then validated before publication — it must not be a
`192.168.*`/loopback address, and must answer HTTP 301 or 200 on port 80 — so a
failed probe leaves the existing record untouched rather than publishing
nonsense. Pi-hole is restarted only when the value actually changes, and every
change is recorded in `/var/log/tclwifi-dns.log`:

```
2026-08-02 15:39:46 updated tclwifi.net -> 10.203.179.1 (was unset)
2026-08-02 15:41:01 updated tclwifi.net -> 10.203.179.1 (was 10.99.99.99)
```

Tested three ways: first run published the record and the SPA loaded from a LAN
client (HTTP 200, 1701 bytes); a second run was a correct no-op with no restart;
and a deliberately planted stale record (`10.99.99.99`, simulating the nightly
address change) was detected and corrected, after which resolution and the UI
worked again.

**Restart guard (added 2026-12-24).** A backup file left in `/etc/dnsmasq.d/`
made the config invalid, and this script's 03:00 restart then took down DNS and
DHCP for the whole site until about 09:05, while the log said `restartdns OK`.
The script now runs `pihole-FTL dnsmasq-test` before touching anything. If that
fails it logs the error, leaves the record and the running Pi-hole alone, and
tries again the next night. After a restart it logs `restartdns OK` only once
Pi-hole itself answers `tclwifi.net` with the new address, otherwise `FAIL`.
Failures are only logged, not notified. Tested with a broken config, a valid
change and a no-op run. Never keep backups in `/etc/dnsmasq.d/`: dnsmasq reads
every file there. Use `/root/pihole-backups/`, which also holds the previous
version of this script.

One caveat worth remembering: `pihole restartdns` takes a second or two, and
queries during that window fail. An immediate post-restart check reported a
false failure here — the same race seen after the timezone change in §5.6.
Re-test after a short pause before concluding anything is broken.

**Bug found on its first live run (3 August): cron fired it at 04:00, not
03:00.** The crontab is unambiguous —

```
0 3 * * * root /usr/local/bin/tclwifi-dns.sh
```

— but the log says `2026-08-03 04:00:01 updated tclwifi.net -> 100.95.117.1`.
The timestamp comes from the script's own `date`, which is correct, so the
daemon fired an hour late. Cause: `cron` caches the timezone at start-up, and
this Pi-hole's timezone was corrected (§5.6 era) *without* restarting cron, so
the daemon was still running on CET while the system had moved to CEST. Fixed
with `sudo systemctl restart cron`; confirm the next run lands at 03:00.

The general lesson: **after changing a system's timezone, restart cron.** Any
other cron job on that host was firing an hour late too, silently.

**Second bug, same run, worse: the record was written but never went live.** The
04:00 run logged a successful update to `100.95.117.1`, yet `dig tclwifi.net`
still answered `10.203.179.1` five hours later, and Firefox hung on a white
screen. FTL's `ActiveEnterTimestamp` was still the previous afternoon's manual
test — `pihole restartdns` had not run.

Cause: `/etc/cron.d` jobs run with `PATH=/usr/bin:/bin`, but `pihole` lives in
**`/usr/local/bin`**. The call could not be found, and

```sh
pihole restartdns >/dev/null 2>&1
```

discarded the error. The script then logged `updated …` unconditionally, so the
log actively asserted success. Both faults are now fixed — an explicit `PATH`,
the absolute path to the binary, and the outcome logged either way:

```sh
log "updated $NAME -> $GW (was ${CURRENT:-unset})"
if /usr/local/bin/pihole restartdns >/dev/null 2>&1; then
    log "restartdns OK"
else
    log "FAIL: restartdns returned $? - record written but NOT live"
fi
```

Verified by running the script under a stripped `env -i PATH=/usr/bin:/bin`
environment against a planted stale record: detected, corrected, `restartdns OK`
logged, and `dig` immediately returned the right address.

Two lessons worth carrying: **never write a success line before the action that
makes it true**, and **never silence a command's stderr without checking its
exit status** — together they turned a one-line failure into a silent one.
Testing interactively hid it, because an interactive shell has
`/usr/local/bin` on `PATH`; only cron did not.

**Both fixes confirmed on their next two live runs (4 and 5 August):**

```
2026-08-04 03:00:02 updated tclwifi.net -> 10.181.99.1 (was 100.95.117.1)
2026-08-04 03:00:02 restartdns OK
2026-08-05 03:00:01 updated tclwifi.net -> 10.202.253.1 (was 10.181.99.1)
2026-08-05 03:00:01 restartdns OK
```

03:00, not 04:00 — the cron timezone restart held — and `restartdns OK` proves
the reload actually ran, with `dig` returning the new address each morning. The
record now tracks the nightly gateway change unattended.

Note this only refreshes at 03:00. If the CPE re-registers at another time (a
manual power cycle, say), the record is stale until the next run — rerun the
script by hand, or check the current gateway with `ip route` on OpenWrt.

---

## 6. Verification

### 6.1 Service health

```
gateway 192.168.1.1  →  <openwrt-lan-mac>   (OpenWrt, not the CPE)
orf.at        ttfb 0.172s   code 200
github.com    ttfb 0.753s   code 200
throughput    8.2–11.7 MB/s (5G variance)
Pi-hole DNS   answering; FTL active, listening 0.0.0.0:53 and [::]:53
reachable     OpenWrt .1, HA .5, pi 52, Pi-hole .198, mm .167
```

Before/after on the original symptom:

| Metric | Before | After |
|---|---|---|
| orf.at TTFB | 0.162 s | 0.172 s |
| `curl -6` | 15 s timeout | n/a (no IPv6) |
| `nameserver[0]` | `fe80::<cpe-wifi>` (dead) | `192.168.1.198` |

### 6.2 IPv6 leak audit

| Host | Global IPv6 | v6 default route | Bogus v6 DNS |
|---|---|---|---|
| Mac `.103` | none | none | none |
| mm `.167` | none | none | none |
| pi 52 mediastack | none | none | none |
| pi 71 exbac | none | none | none |
| HA OS `.5` | none | none | none |
| Pi-hole `.198` | none (5 flushed) | none | none |
| OpenWrt | link-local only | link-local only | — |

OpenWrt additionally confirmed: `odhcpd` disabled and not running,
`dhcp.lan.ra`/`dhcpv6` disabled, `ula_prefix` unset, no `wan6` interface,
`net.ipv6.conf.all.forwarding = 0`, and no IPv6 routes beyond link-local.

The strongest evidence is indirect: Pi-hole is the one host still running a live
IPv6 stack that accepts RAs, and it has acquired **no** current-prefix address
since the cutover. Its five stale addresses were all from older prefixes
(`a07e:1830`, `a072:cbed`, `c040:216b`, `a073:13cb`, `a00d:944`) — none matching
the CPE's then-current `c072:3b1b`. No RA is reaching the LAN.

**Re-audited 2026-07-27**, after three CPE reboots, three CGNAT IP changes
(`10.40.255.243` → `10.205.103.130` → `100.74.13.244`), the §5.4a outage and a
power cycle of both boxes: all rows above still hold. OpenWrt `br-lan` carries
link-local only, forwarding is `0`, `odhcpd` disabled, no ULA; Pi-hole — the RA
sensor — still shows no global address; the Mac has no global address, no v6
prefix in `ndp -p`, and no LAN v6 default route (only `utun*` VPN defaults, which
are expected). The configuration survives CPE reboots and power loss.

---

## 7. Operational notes

- **SSH to OpenWrt:** `ssh owrt` (or `ssh 192.168.1.1`), key-based. This only
  works because the `owrt` block sits **above** the `192.168.1.*` wildcard in
  `ssh_config` — that wildcard sets `IdentityFile ~/.ssh/id_rsa`, and specifying
  IdentityFile explicitly makes ssh offer only that key and discard the defaults.
- Dropbear reads **`/etc/dropbear/authorized_keys`**, not `~/.ssh/authorized_keys`;
  `/root/.ssh` does not exist. The box has no
  RTC: its clock is wrong until NTP corrects it after boot, so file timestamps
  and early boot log lines mislead (see §5.6).
- For disruptive changes over SSH, write a script to `/tmp` and launch it with
  `setsid … &` so it completes if the session drops.
- **Reaching the site from off-LAN** (e.g. from a phone hotspot, when
  `192.168.1.0/24` is unreachable): SSH to `<user>@<tunnel-host>` — a
  tunnel to a Pi on the LAN — then hop onward. Pi-hole is
  reachable key-based from there (`ssh pi@192.168.1.198`); OpenWrt needs an
  explicit `ssh -i ~/.ssh/id_ed25519 root@192.168.1.1`, the same first-match
  identity trap as on the Mac. The tunnels kept working through both
  outages, which makes them the dependable way in.
- OpenWrt has **no `base64`, `openssl`, `xxd` or `od`**, so scripts cannot be
  shipped there encoded — pipe them in over stdin
  (`ssh … 'cat > /tmp/x.sh' < x.sh`) instead.
- Beware `set -e` with `uci -q delete`: it still exits non-zero when the option
  does not exist, which silently aborted a config script at its first line.
- **Pi-hole log timestamps changed timezone on 2026-07-29 at 09:27 local.** The
  host had been left on `Europe/London`, so everything it logged before that
  moment is **BST — add 1 h for site-local time**; anything after is
  `Europe/Vienna` (CEST) and needs no conversion. This tripped up the first
  reading of the 27 July outage window. Fixed with
  `timedatectl set-timezone Europe/Vienna`, followed by
  `systemctl restart pihole-FTL` so FTL's own log picks up the change. Every
  BST-labelled table in §5.7a and §5.7d is historical and stays as recorded.
- Credentials for the CPE and OpenWrt are intentionally **not recorded in this
  file**.

### Known gotcha — NetworkManager wipes resolv.conf

On pi 52, `nmcli dev reapply` after changing `ipv6.method` emptied
`/etc/resolv.conf` to just its header comment, causing a total DNS outage, even
though `nmcli -g IP4.DNS dev show` still listed `192.168.1.198`.
`systemctl reload NetworkManager` did **not** repair it; `nmcli con up <conn>`
did. Always confirm `getent hosts deb.debian.org` before disconnecting. On a
dual-homed host, change the non-SSH interface first.

---

## 8. Rollback

1. CPE admin at `http://tclwifi.net` → disable IP-Durchleitung.
2. Unplug OpenWrt; cable CPE LAN2 straight back to the unmanaged switch.
3. Turn the CPE's DHCP server back **off**, or it will fight Pi-hole.
4. Last resort only: factory reset the CPE — this also wipes the APN profile.

Do **not** recreate the old IPv4-only `noIPv6` APN profile. That was the original
broken state: no IPv6 upstream, but the RA still being sent — strictly worse than
the current configuration.

---

## 9. Open items

- **Smart plug on the CPE.** The only real fix for the wedged-CPE outage in
  §5.4a — a Home Assistant rule power-cycling the CPE after the internet has been
  down more than ~8 min. Without it, that failure mode always needs a human.
  Lower priority now that §5.4b shows the common stale-lease case self-heals.
- **The UDP 53 block is a workaround, not a cure (§5.7).** Worth re-testing
  periodically (`udp53` to 1.1.1.1) to see whether the carrier lifts it, and
  worth replacing the relay with proper DoH/DoT if it proves permanent.
- **Watching for recurrence.** `/root/wan-events.log` on OpenWrt accumulates
  every transition — now including `DNS-DOWN` / `DNS-RECOVERED`. Review it after
  any suspected outage and correlate against Twingate's connector up/down times,
  which are cloud-side and in real local time.
- Consider whether the CPE's daily 02:00 reboot is itself provoking the wedge.
  If the outages cluster at 02:0x, re-timing or removing that reboot may beat it,
  though the memory leak it exists to clear then returns.
- Confirm CPE admin access via `http://tclwifi.net` **before** it is next needed.
- NAS and any remaining Aigen Pis were never individually checked. They are
  protected by sitting behind OpenWrt, so no action is required.
- HA Vienna is a different site behind a different router and was never affected.

---

## 10. Reference — hardware

| Device | Detail |
|---|---|
| CPE | TCL 5G CPE HH515L, fw `HH515L_TI_02.01_06`, hw `HH515L-V1.0`, ISP HoT (AT) |
| Router | OpenWrt 25.12.1 `r32768-b21cfa8f8c`, LAN MAC `<openwrt-lan-mac>` |
| APs | 3x TP-Link Deco, bridge mode |
| Switch | unmanaged |
| DHCP/DNS | Pi-hole `192.168.1.198`, pool `.20–.190`, gateway option `192.168.1.1` |

Alternative considered but not adopted: MikroTik hEX RB750Gr3 (~€60) inline as a
transparent bridge with
`/interface bridge filter add chain=forward mac-protocol=ipv6 action=drop`.
Not the RB750r2 — its ports are 10/100 against a ~93 Mbit line. RouterOS bridge
filter has no ICMP-type matcher, hence matching the whole ethertype.
