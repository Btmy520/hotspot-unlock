# Audited configuration contracts

The manifests bind the parser's fixed key/range assumptions to QCA module SHA
`e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`
and loaded Build-ID `1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe`.

`scc-control-manifest.json` includes the original metadata, SCC initialization
mapping, exact instruction bytes, debugfs path/format and limits of the examined
entry tables. `enable-sbs-metadata.json` preserves the boolean metadata entry and
relocations. No instruction offset is a userspace setter or a live memory address.

Full offline ELF/Capstone reports, disassembly, relocation tables and extraction
scripts accompany the 2026-10-24 Root-policy delivery under `audit/`. They are
research evidence, not product activation code. The module binary itself is not
redistributed. The live read is recorded separately in `checks/final-live-policy.json`.

The policy control report under `docs/tasks/` records the interpretation and
remaining gaps. No runtime SCC/SBS setter or recovery contract has been verified.
