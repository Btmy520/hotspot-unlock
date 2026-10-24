"""Prepare two same-MLD, separate-control 5 GHz links; never execute them."""

import argparse
import json
from pathlib import Path
import prepare_first_link as first


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--second-width", type=int, choices=(20, 80), default=80)
    options = parser.parse_args()
    first.TEMPLATE = first.BASE / "dual_link.sh.in"
    metadata = first.prepare_session()
    local = Path(metadata["local"])
    second = (local / "link-a.conf").read_text()
    second = second.replace("/link-a\n", "/link-b\n")
    second = second.replace("channel=36\n", "channel=149\n")
    second = second.replace("_centr_freq_seg0_idx=42\n", "_centr_freq_seg0_idx=155\n")
    if options.second_width == 20:
        # A normal 20 MHz link needs no secondary HT channel. This is a
        # controlled comparison for the observed HT_SCAN stall at 80 MHz.
        second = second.replace("ht_capab=[HT40+]\n", "")
        second = second.replace("_oper_chwidth=1\n", "_oper_chwidth=0\n")
        second = second.replace("_centr_freq_seg0_idx=155\n", "_centr_freq_seg0_idx=149\n")
    # Both links intentionally retain the same fresh credential and mld_id.
    first.write_new_private(local / "link-b.conf", second)
    metadata["scope"] = "dual_5g_mld_link_attempt"
    metadata["second_channel"] = 149
    metadata["second_width_mhz"] = options.second_width
    first.publish_metadata(metadata)
    print(json.dumps(metadata))


if __name__ == "__main__":
    main()
