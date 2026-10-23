package com.btmy.wifi7hotspot;

import java.util.Arrays;
import java.util.Collections;

/** Regression cases for live PHY data, source evidence, reconnects and freshness. */
public final class HotspotCardStateTest {
    private static int checks;
    private static HotspotCardState.Peer peer(String mac, long seconds, long tx, long rx) {
        return new HotspotCardState.Peer("wlan2", mac, seconds, 1729400, 2594200,
                tx, rx, "wifi7", "eht_association_and_frames");
    }
    public static void main(String[] args) {
        liveAndIdleDirections();
        staleAndFailedSamples();
        selectAndReconnect();
        protocolRequiresEvidence();
        System.out.println("PASS: " + checks + " live card assertions");
    }
    private static void liveAndIdleDirections() {
        HotspotCardState state = new HotspotCardState();
        state.update(Collections.singletonList(peer("a", 30, 10, 20)), 10000, 100);
        check(!state.selected().txUpdated && !state.selected().rxUpdated, "first sample has no activity history");
        state.update(Collections.singletonList(peer("a", 31, 11, 20)), 11000, 100);
        check(state.selected().txUpdated, "TX advanced");
        check(!state.selected().rxUpdated, "RX idle must not be claimed updated");
        check(state.selected().txKbps == 1729400, "retain measured decimal PHY precision");
        state.update(Collections.singletonList(peer("a", 32, 11, 21)), 12000, 100);
        check(!state.selected().txUpdated && state.selected().rxUpdated, "directions independent");
        state.update(Collections.singletonList(peer("a", 33, 2, 1)), 13000, 100);
        check(!state.selected().txUpdated && !state.selected().rxUpdated, "counter reset is not traffic");
    }
    private static void staleAndFailedSamples() {
        HotspotCardState state = new HotspotCardState();
        state.update(Collections.singletonList(peer("a", 30, 10, 20)), 10000, 1000);
        check(!state.expire(11999), "valid until sample deadline");
        check(state.expire(12000), "transport age deducted from freshness");
        check(state.selected() == null && state.peers().isEmpty(), "expired rates removed");
        state.update(Collections.singletonList(peer("a", 31, 11, 21)), 13000, 3000);
        check(state.status() == HotspotCardState.Status.EXPIRED, "delayed callback cannot revive a sample");
        state.update(Collections.singletonList(peer("a", 31, 11, 21)), 14000, 0);
        state.clear(HotspotCardState.Status.ROOT_REQUIRED);
        check(state.selected() == null, "privilege loss clears measurements");
        state.update(Collections.emptyList(), 15000, 10);
        check(state.status() == HotspotCardState.Status.NO_CLIENT, "empty current association list");
        state.clear(HotspotCardState.Status.UNAVAILABLE);
        check(state.peers().isEmpty(), "failed query retains nothing");
    }
    private static void selectAndReconnect() {
        HotspotCardState state = new HotspotCardState();
        state.update(Arrays.asList(peer("a", 30, 10, 20), peer("b", 20, 30, 40)), 10000, 100);
        check("a".equals(state.selected().mac), "initial peer");
        state.select("wlan2/b");
        state.update(Arrays.asList(peer("b", 21, 31, 41), peer("a", 31, 11, 21)), 11000, 100);
        check("b".equals(state.selected().mac), "selection survives reordering");
        check(state.selected().txUpdated, "counter history belongs to MAC");
        state.update(Collections.singletonList(peer("b", 1, 35, 45)), 12000, 100);
        check(!state.selected().txUpdated, "reassociation invalidates counters even if they grow");
        state.update(Collections.singletonList(peer("a", 33, 20, 30)), 13000, 100);
        check("a".equals(state.selected().mac), "disconnected selected peer removed");
        check(!state.selected().txUpdated, "do not reuse removed peer history");
    }
    private static void protocolRequiresEvidence() {
        HotspotCardState.Peer unknown = new HotspotCardState.Peer("wlan2", "a", 1,
                2402000, 2402000, 1, 1, "wifi6", "framework");
        check(unknown.protocol.isEmpty(), "Framework report cannot decide client protocol");
        HotspotCardState.Peer eht = peer("a", 1, 1, 1);
        check("wifi7".equals(eht.protocol), "EHT evidence accepted");
        HotspotCardState.Peer missing = new HotspotCardState.Peer("wlan2", "a", 1,
                0, 0, -1, -1, "", "");
        check(missing.txKbps == 0 && missing.rxKbps == 0, "no theoretical rate fallback");
    }
    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
}
