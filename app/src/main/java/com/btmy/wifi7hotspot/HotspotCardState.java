package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Client samples and freshness rules, independent of Android views and AP estimates.
 * 中文：已连接客户端样本与时效性规则状态机，独立于 Android 视图与热点状态估算。
 */
final class HotspotCardState {
    /** Maximum freshness window in milliseconds for a peer snapshot. 中文：客户端快照的最大有效时长（毫秒）。 */
    static final long MAX_AGE_MS = 3000;
    /**
     * Freshness and availability status of client snapshots ({@code READY}, {@code NO_AP},
     * {@code NO_CLIENT}, {@code ROOT_REQUIRED}, {@code UNAVAILABLE}, {@code EXPIRED}).
     * 中文：客户端采样状态枚举（就绪、无热点、无客户端、需要 Root、不可用、已过期）。
     */
    enum Status { READY, NO_AP, NO_CLIENT, ROOT_REQUIRED, UNAVAILABLE, EXPIRED }

    /**
     * Measurements for one association; activity flags are calculated when accepting a snapshot.
     * 中文：单个已连接客户端的关联测量快照，收发活跃标记在接收快照时计算。
     */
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

    /** Returns the current client-snapshot status. 中文：返回当前客户端采样状态。 */
    Status status() { return status; }
    /** Returns the unmodifiable list of currently observed peers. 中文：返回当前观测到的客户端不可变列表。 */
    List<Peer> peers() { return peers; }

    /** Returns the selected peer when ready, or {@code null}. 中文：就绪时返回当前选中的客户端，否则为 {@code null}。 */
    Peer selected() {
        if (status != Status.READY) return null;
        for (Peer peer : peers) if (peer.key.equals(selectedKey)) return peer;
        return null;
    }

    /** Selects an observed peer by its composite key if present. 中文：按复合键选中当前列表中的指定客户端。 */
    void select(String key) {
        for (Peer peer : peers) if (peer.key.equals(key)) { selectedKey = key; return; }
    }

    /**
     * Accepts a fresh peer list; {@code sourceAgeMs} includes transport/queue time so delayed results never
     * revive stale rates.
     * 中文：接收新的客户端快照；{@code sourceAgeMs} 计入传输与排队耗时，防止延迟结果覆盖过期速率。
     */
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

    /** Expires active snapshots once {@code nowMs} reaches the deadline. 中文：到达过期时间后使当前活跃快照失效。 */
    boolean expire(long nowMs) {
        if ((status == Status.READY || status == Status.NO_CLIENT) && nowMs >= expiresAtMs) {
            clear(Status.EXPIRED);
            return true;
        }
        return false;
    }

    /** Clears all peer samples and records {@code reason}. 中文：清空客户端样本并将状态设为 {@code reason}。 */
    void clear(Status reason) {
        status = reason;
        peers = Collections.emptyList();
        selectedKey = "";
        expiresAtMs = 0;
    }
}
