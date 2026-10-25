# 2.4 + 5 GHz common-MLD trial

`dualband_2g4_5g.sh` starts:
- A: 5 GHz channel 36 / 80 MHz, common MLD link0;
- B: 2.4 GHz channel 6 / 20 MHz, first independent AP, then link1 via
  `hu-mlo-nl add-link`.

Runs under normal SCC=3, no module reload, no 5.8/SCC=0 path. The script holds
for 10 minutes or until `$STAGE/stop` exists.

Current status: both AP links ENABLED (A 5180/80, B 2437/20); host
NetworkManager still stops at the SAE secret prompt before 4-way.
