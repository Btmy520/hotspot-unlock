# Independent two-AP control runner

`run_two_ap.py` dispatches one manually reviewed, Root-only research control.
It uses the prepared `run.sh`, `ap-a.conf`, and `ap-b.conf` in a private session.
It does not generate credentials, prepare a new session, or automatically retry
an experiment. It is outside the App and does not implement an MLO/HBS switch.

The existing `../run_first_link.py` provides the reviewed device transport,
upload checks, guard invocation, JSON sanitization, and final baseline reader.
Keep that helper beside this directory when copying the research sources.
The caller must supply the reviewed Java guard DEX; guard/host timeouts are
owned by the shared helper rather than duplicated in this runner.

```sh
python3 run_two_ap.py --serial SERIAL --guard-dex /absolute/path/to/classes.dex
```

`SERIAL` must be the explicitly selected USB device token. Before any device
operation, the runner checks the exact metadata key set, canonical UUID, fixed
`hu-mlo-UUID` stage/vendor paths, two distinct experiment interface names, and
36/149 channels at width 20 MHz. Extra metadata fields, including credentials,
are refused instead of being copied into evidence. The local directory must
be mode `0700`, both configurations mode `0600`, and the script must contain
exactly the reviewed stage/session/interface assignments. Uploads are hashed.

Each attempt uses a fresh `checks/runs/UUID` directory. Existing directories are
refused. Every collector records `present`, `absent`, or `invalid`; absence is
confirmed separately from symlinks, read errors, and timeouts. No previous
session supplies replacement evidence. Kernel records must belong to the
recorded interface for that side.

The `initial` and `failure` snapshots are also collected for diagnosis. They
retain their phase names and interface binding and never replace sample `1`
or `2` in a successful assessment. The log classifier retains the fixed
`permission_denied` and `selinux_denial` categories while discarding raw text.

The assessment requires both distinct AP interfaces to have matching native
state and kernel frequency/20 MHz channel geometry in each of two samples.
Missing, conflicting, malformed, wrong-interface, non-Root, or non-AP evidence
cannot yield a successful control. These are successive observations rather
than an atomic radio snapshot or throughput proof. `client_mlo` and `hbs`
remain `not_verified`, including when the independent two-AP control succeeds.

After dispatch, both final interface baselines are read even when collection
fails, the guard times out, or the first baseline check fails. These are only
observations: the runner does not stop uncertain processes, remove interfaces,
or retry the guard. A host timeout does not prove remote completion. The native
script and supervising operator retain their documented ownership and cleanup
responsibilities. Exit zero additionally requires the guard's configuration
and checkpoint preservation checks and complete evidence/final-baseline checks.

Host checks are reproducible with `python3 test_run_two_ap.py`: 15 tests cover
metadata privacy and paths, private inputs and script identity, unique run
directories, missing/invalid evidence, interface binding, complete samples,
channel and native-state checks, single dispatch on timeout, and final checks
after failures. All subprocess calls are blocked in these tests. The tests do
not execute ADB, the generator, or the device experiment. Any later device
control results belong to their own UUID evidence and are separate from these
host checks.
