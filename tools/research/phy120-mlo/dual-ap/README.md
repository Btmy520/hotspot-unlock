# Independent dual-5-GHz AP control

This is one bounded Root research comparison, not an App activation backend.
Two different freshly created netdevs use channel 36/20 MHz and 149/20 MHz.
Both belong to `phy0`; each has its own captured ifindex and physical-device
identity. Two distinct interfaces do not imply two physical radios.

`prepare_two_ap.py` only generates local inputs. It does not run ADB or start an
AP. `two_ap.sh.in` is based on the reviewed dual-link lifecycle, with explicit
per-interface ownership and evidence collection. The parent runner wraps the
rendered script in `NativeSessionGuard` and checks its checkpoint afterward.

Upload only `run.sh`, `ap-a.conf`, and `ap-b.conf` from the generated private
session directory to its metadata `stage`. The generator prints only metadata:
`id`, `stage`, `session`, `local`, `interface_a`, `interface_b`, `channel_a`,
`channel_b`, `width`, and fixed scope
`independent_dual_5g_ap_control`. Configs contain different fresh SSIDs and the
same fresh random password; they are mode 0600 and are never stdout evidence.

The hostapd configs explicitly set `mld_ap=0` and `ieee80211be=0`, omit `mld_id`,
and use independent control directories. That says nothing about vendor-internal
adapter MLO flags. Do not describe successful execution as MLO or HBS.

The script starts only with no framework AP, no AP interface and no hostapd. It
creates two interfaces, records their identities, launches exactly one owned
vendor hostapd, and configures each AP in sequence. It requires native ENABLED
and the expected kernel frequency for the first AP before starting the second.
After the second start it captures both interfaces twice, one second apart.

Every stage emits a JSON line using fixed labels. Fixed evidence names are:

- `owned-ifindex-a`, `owned-ifindex-b`, `owned-process`.
- `status-{a,b}-{1,2}-safe.out` and `kernel-{a,b}-{1,2}-safe.out`.
- `status-{a,b}-initial-safe.out` and `kernel-{a,b}-initial-safe.out`.
- On failure: `status-{a,b}-failure-safe.out` and `kernel-{a,b}-failure-safe.out`.
- `logcat-safe.out` contains only fixed classifications.
- `trial-summary-safe.json` records the two-sample outcome, baseline restoration,
  and explicit `mlo_verified:false`, `hbs_verified:false`.

The read-only kernel helper verifies its requested ifindex and wiphy before
returning typed numeric/boolean fields. The runner must additionally require
each sample's actual top-level 5180/5745 MHz, 20 MHz width, independent ifindices,
the expected two native states and a successful final checkpoint comparison.
Command OK alone does not satisfy this comparison.

Failure still captures both APs. Cleanup sends TERM only to the exact spawned
hostapd PID/start-time identity, then independently validates and removes B and
A. It never invokes wildcard process termination, framework setters, country
override, DFS bypass or SELinux policy changes. If another AP/daemon or changed
ownership is observed, it reports cleanup failure rather than deleting an
unowned object. Private session files remain for the supervising runner's
review and retention handling.

Each external probe/control command has a four-second timeout, and each AP has
at most three settling samples. Supervising guard termination must leave enough
time for two failure snapshots and ownership-checked cleanup. The supervising
runner uses a 120-second main deadline and 75-second termination grace. Cleanup
has up to 66 seconds of explicit command deadlines: snapshots 16, logs 8,
process-ownership checks and TERM wait 10, two deletes 24, final baseline 8.
Simple bounded `/proc`/`/sys` identity reads and parsing add a small overhead.
Log inspection appends only the last 256 KiB of vendor daemon output.

Host checks: `python3 -m unittest test_prepare_two_ap.py` and
`bash -n two_ap.sh.in`. These do not contact a phone. The creation-order test
stubs device helpers and catches accidental reuse of the first interface after
shared shell identity helpers select a different side.
