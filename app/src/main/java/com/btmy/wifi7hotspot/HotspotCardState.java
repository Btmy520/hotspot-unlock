package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Client samples and freshness rules, independent of Android views and AP estimates. */
final class HotspotCardState {
    static final long MAX_AGE_MS = 3000;
    enum Status { READY, NO_AP, NO_CLIENT, ROOT_REQUIRED, UNAVAILABLE, EXPIRED }

    /** Measurements for one association; activity flags are calculated when accepting a snapshot. */
    static final class Peer {
        final String key;
        final String mac;
        final String interfaceName;
        final long connectedSeconds;
        final long txKbps;
        final long rxKbps;
        final long txPackets;
        final long rxPackets;
        final String protocol;
        final String protocolEvidence;
        boolean txUpdated;
        boolean rxUpdated;

        Peer(String interfaceName, String mac, long connectedSeconds, long txKbps,
                long rxKbps, long txPackets, long rxPackets, String protocol, String evidence) {
            this.interfaceName = interfaceName;
            this.mac = mac;
            this.key = interfaceName + "/" + mac;
            this.connectedSeconds = connectedSeconds;
            this.txKbps = Math.max(0, txKbps);
            this.rxKbps = Math.max(0, rxKbps);
            this.txPackets = txPackets;
            this.rxPackets = rxPackets;
            boolean validEvidence = "kernel_rate".equals(evidence)
                    || ("wifi7".equals(protocol) && "eht_association_and_frames".equals(evidence));
            this.protocol = validEvidence ? protocol : "";
            this.protocolEvidence = validEvidence ? evidence : "";
        }
    }

    private Status status = Status.UNAVAILABLE;
    private List<Peer> peers = Collections.emptyList();
    private String selectedKey = "";
    private long receivedAtMs;
    private long expiresAtMs;

    Status status() { return status; }
    List<Peer> peers() { return peers; }

    Peer selected() {
        if (status != Status.READY) return null;
        for (Peer peer : peers) if (peer.key.equals(selectedKey)) return peer;
        return null;
    }

    void select(String key) {
        for (Peer peer : peers) if (peer.key.equals(key)) { selectedKey = key; return; }
    }

    /** sourceAge includes transport/queue time, so delayed results never revive stale rates. */
    void update(List<Peer> next, long nowMs, long sourceAgeMs) {
        if (sourceAgeMs < 0 || sourceAgeMs >= MAX_AGE_MS) { clear(Status.EXPIRED); return; }
        long gapMs = nowMs - receivedAtMs;
        boolean previousFresh = status == Status.READY && nowMs < expiresAtMs
                && gapMs >= 0 && gapMs < MAX_AGE_MS;
        for (Peer peer : next) {
            if (!previousFresh) continue;
            for (Peer old : peers) {
                long associationDelta = peer.connectedSeconds - old.connectedSeconds;
                if (!peer.key.equals(old.key) || associationDelta < 0
                        || associationDelta > gapMs / 1000 + 2) continue;
                peer.txUpdated = peer.txKbps > 0 && old.txPackets >= 0 && peer.txPackets > old.txPackets;
                peer.rxUpdated = peer.rxKbps > 0 && old.rxPackets >= 0 && peer.rxPackets > old.rxPackets;
            }
        }
        peers = Collections.unmodifiableList(new ArrayList<>(next));
        status = peers.isEmpty() ? Status.NO_CLIENT : Status.READY;
        receivedAtMs = nowMs;
        expiresAtMs = nowMs + MAX_AGE_MS - sourceAgeMs;
        if (selected() == null) selectedKey = peers.isEmpty() ? "" : peers.get(0).key;
    }

    boolean expire(long nowMs) {
        if ((status == Status.READY || status == Status.NO_CLIENT) && nowMs >= expiresAtMs) {
            clear(Status.EXPIRED);
            return true;
        }
        return false;
    }

    void clear(Status reason) {
        status = reason;
        peers = Collections.emptyList();
        selectedKey = "";
        expiresAtMs = 0;
    }
}
