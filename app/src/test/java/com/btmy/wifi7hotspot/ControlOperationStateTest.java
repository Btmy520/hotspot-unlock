package com.btmy.wifi7hotspot;

/** Host-only operation ownership, conservative completion and frequency-source tests. */
public final class ControlOperationStateTest {
    private static int checks;
    public static void main(String[] args) {
        preparationAndElapsed();
        recreationAndBackground();
        changedIdentityAndStaleCallbacks();
        failuresKeepFacts();
        independentStopObservation();
        userCancellationReleasesLockAndDropsStaleCallbacks();
        frequencyNeverComesFromChannel();
        System.out.println("PASS: " + checks + " control/status assertions");
    }
    private static void preparationAndElapsed() {
        ControlOperationState state = new ControlOperationState();
        Object identity = new Object();
        check(state.kind() == null && !state.isBusy() && state.elapsedSeconds(10000) == 0, "initial facts unknown");
        long request = state.begin(ControlOperationState.Kind.APPLY, identity, 1000, true);
        check(state.phase() == ControlOperationState.Phase.PREPARING && state.isBusy(), "preparation has its own phase");
        check(!state.completed(request, identity, 0, 1500), "asset success is not control success");
        check(state.prepared(request, identity, true, ControlOperationState.Failure.NONE, 2000), "prepared request may submit");
        check(state.phase() == ControlOperationState.Phase.EXECUTING, "control begins after preparation");
        check(state.elapsedSeconds(6000) == 5, "elapsed includes preparation without implying progress");
        check(state.elapsedSeconds(500) == 0, "clock anomalies never make negative elapsed");
        check(state.isBusy() && state.outcome() == ControlOperationState.Outcome.NONE, "elapsed time alone cannot declare completion");
        check(state.completed(request, identity, 0, 7000), "terminal success accepted");
        check(!state.isBusy() && state.elapsedSeconds(99000) == 6, "completed duration stops growing");
        check(state.stopReadback() == ControlOperationState.StopReadback.NONE, "apply success carries no runtime verdict");
        long failure = state.begin(ControlOperationState.Kind.STOP, identity, 10000, true);
        check(!state.prepared(failure, identity, false, ControlOperationState.Failure.OTHER, 11000), "failed assets do not submit stop");
        check(state.outcome() == ControlOperationState.Outcome.PREPARATION_FAILED && !state.isBusy(), "preparation failure is distinct from control effects");
        check(!state.completed(failure, identity, 0, 12000), "late success cannot revive failed preparation");
        long timeout = state.begin(ControlOperationState.Kind.APPLY, identity, 20000, true);
        state.failed(timeout, identity, ControlOperationState.Failure.TIMEOUT, 50000);
        check(state.outcome() == ControlOperationState.Outcome.PREPARATION_FAILED, "preparation timeout does not imply submitted radio command");
    }
    private static void recreationAndBackground() {
        ControlOperationState processState = new ControlOperationState();
        ControlOperationState recreatedActivity = processState;
        Object identity = new Object();
        long request = processState.begin(ControlOperationState.Kind.APPLY, identity, 0, false);
        processState.backgrounded();
        check(recreatedActivity.isBusy() && recreatedActivity.owns(request), "new Activity sees shared busy lock");
        try {
            recreatedActivity.begin(ControlOperationState.Kind.STOP, identity, 1000, false);
            throw new AssertionError("recreated Activity submitted overlapping operation");
        } catch (IllegalStateException expected) { checks++; }
        check(processState.completed(request, identity, 0, 3000), "background completion remains an operation fact");
        check(recreatedActivity.outcome() == ControlOperationState.Outcome.COMMAND_OK, "new Activity sees former owner completion");
        check(recreatedActivity.stopReadback() == ControlOperationState.StopReadback.NONE, "completion alone creates no running state");
        long prepared = processState.begin(ControlOperationState.Kind.APPLY, identity, 4000, true);
        processState.backgrounded();
        check(processState.prepared(prepared, identity, true, ControlOperationState.Failure.NONE, 4500), "background does not cancel authorized continuation");
        check(processState.completed(prepared, identity, 0, 5000), "background continuation completes exactly once");
        check(!processState.completed(prepared, identity, 0, 6000), "duplicate terminal callback ignored");
    }
    private static void changedIdentityAndStaleCallbacks() {
        ControlOperationState state = new ControlOperationState();
        Object first = new Object();
        Object next = new Object();
        long request = state.begin(ControlOperationState.Kind.APPLY, first, 0, false);
        state.observeIdentity(next);
        check(state.isBusy(), "permission loss does not release executing work lock early");
        check(state.outcome() == ControlOperationState.Outcome.UNCONFIRMED, "permission loss cannot claim stop or success");
        state.completed(request, next, 0, 1000);
        check(!state.isBusy() && state.outcome() == ControlOperationState.Outcome.UNCONFIRMED, "old zero exit releases lock without restoring success");
        long newer = state.begin(ControlOperationState.Kind.APPLY, next, 2000, false);
        check(!state.completed(request, first, 0, 3000) && state.isBusy(), "old callback cannot terminate newer operation");
        state.failed(newer, next, ControlOperationState.Failure.TIMEOUT, 4000);
        state.observeIdentity(new Object());
        check(state.outcome() == ControlOperationState.Outcome.UNCONFIRMED
                && state.failure() == ControlOperationState.Failure.TIMEOUT, "rendering disconnected privilege preserves timeout fact");
        long prep = state.begin(ControlOperationState.Kind.APPLY, next, 5000, true);
        state.observeIdentity(first);
        check(state.isBusy() && state.outcome() == ControlOperationState.Outcome.PREPARATION_FAILED, "lost preparation keeps lock but records no submitted control");
        check(!state.prepared(prep, first, true, ControlOperationState.Failure.NONE, 6000), "stale deployment cannot launch command");
        check(!state.isBusy(), "deployment terminal callback releases preparation lock");
    }
    private static void failuresKeepFacts() {
        ControlOperationState state = new ControlOperationState();
        Object identity = new Object();
        long failed = state.begin(ControlOperationState.Kind.STOP, identity, 0, false);
        state.completed(failed, identity, 1, 1000);
        check(state.outcome() == ControlOperationState.Outcome.COMMAND_FAILED && state.exitCode() == 1, "nonzero is a retained failure fact");
        check(!state.observedStop(failed, identity, false), "subsequent snapshot cannot erase command failure");
        long changed = state.begin(ControlOperationState.Kind.APPLY, identity, 2000, false);
        Object other = new Object();
        state.observeIdentity(other);
        state.completed(changed, other, 2, 3000);
        check(state.outcome() == ControlOperationState.Outcome.COMMAND_FAILED && state.exitCode() == 2, "explicit nonzero stays failed even after channel change");
        for (ControlOperationState.Failure reason : new ControlOperationState.Failure[]{ControlOperationState.Failure.TIMEOUT,
                ControlOperationState.Failure.CHANNEL_CHANGED, ControlOperationState.Failure.OTHER}) {
            long token = state.begin(ControlOperationState.Kind.APPLY, identity, 4000, false);
            state.failed(token, identity, reason, 5000);
            check(state.outcome() == ControlOperationState.Outcome.UNCONFIRMED && state.failure() == reason,
                    "missing completion remains unconfirmed: " + reason);
            check(!state.completed(token, identity, 0, 6000), "late completion cannot overwrite terminal uncertainty");
        }
    }
    private static void independentStopObservation() {
        ControlOperationState state = new ControlOperationState();
        Object identity = new Object();
        long request = state.begin(ControlOperationState.Kind.STOP, identity, 0, false);
        check(!state.observedStop(request, identity, false), "runtime query before stop completion does not annotate success");
        state.completed(request, identity, 0, 1000);
        check(state.stopReadback() == ControlOperationState.StopReadback.PENDING, "exit zero awaits independent snapshot");
        check(!state.observedStop(request, new Object(), false), "different privilege cannot supply matching readback");
        check(state.observedStop(request, identity, false), "independent readback accepted");
        check(state.stopReadback() == ControlOperationState.StopReadback.SNAPSHOT_NO_ACTIVE, "false means no active record in snapshot, not verified radio shutdown");
        check(!state.observedStop(request, identity, true), "later periodic sample does not rewrite historical readback");
        long running = state.begin(ControlOperationState.Kind.STOP, identity, 2000, false);
        state.completed(running, identity, 0, 3000);
        state.observedStop(running, identity, true);
        check(state.stopReadback() == ControlOperationState.StopReadback.SYSTEM_RUNNING, "snapshot can still report running after stop success");
        long unknown = state.begin(ControlOperationState.Kind.STOP, identity, 4000, false);
        state.completed(unknown, identity, 0, 5000);
        state.observedStop(unknown, identity, null);
        check(state.stopReadback() == ControlOperationState.StopReadback.UNKNOWN, "failed readback is not stopped");
        long paused = state.begin(ControlOperationState.Kind.STOP, identity, 6000, false);
        state.completed(paused, identity, 0, 7000);
        state.backgrounded();
        check(!state.observedStop(paused, identity, false), "backgrounded readback cannot revive old runtime data");
        check(state.outcome() == ControlOperationState.Outcome.COMMAND_OK, "backgrounding preserves command fact");
        long completedInBackground = state.begin(ControlOperationState.Kind.STOP, identity, 8000, false);
        state.backgrounded();
        state.completed(completedInBackground, identity, 0, 9000);
        check(state.stopReadback() == ControlOperationState.StopReadback.PENDING, "foreground owner may freshly read completion from background");
    }
    private static void userCancellationReleasesLockAndDropsStaleCallbacks() {
        ControlOperationState state = new ControlOperationState();
        Object identity = new Object();
        check(!state.cancel(1000), "idle state cannot be cancelled");
        long apply = state.begin(ControlOperationState.Kind.APPLY, identity, 1000, false);
        check(state.cancel(2500), "busy apply may be cancelled by the user");
        check(!state.isBusy() && !state.owns(apply), "cancel unlocks immediately and invalidates old token");
        check(!state.completed(apply, identity, 0, 3000), "stale completion after cancel is ignored");
        check(!state.failed(apply, identity, ControlOperationState.Failure.OTHER, 3000), "stale failure after cancel is ignored");
        long stop = state.begin(ControlOperationState.Kind.STOP, identity, 3500, false);
        check(state.isBusy() && state.owns(stop) && state.kind() == ControlOperationState.Kind.STOP,
                "follow-up stop can start immediately after cancel");
        check(state.completed(stop, identity, 0, 4000), "follow-up stop completes normally");
    }
    private static void frequencyNeverComesFromChannel() {
        check(FrameworkChannelState.bandFromFrequency(0) == FrameworkChannelState.Band.UNKNOWN, "missing frequency cannot infer 2.4 GHz from a primary channel");
        check(FrameworkChannelState.bandFromFrequency(-1) == FrameworkChannelState.Band.UNKNOWN, "negative frequency is unknown");
        check(FrameworkChannelState.bandFromFrequency(1234) == FrameworkChannelState.Band.UNKNOWN, "unrecognized frequency is not 2.4 GHz");
        check(FrameworkChannelState.bandFromFrequency(2412) == FrameworkChannelState.Band.GHZ_24, "observed 2.4 GHz");
        check(FrameworkChannelState.bandFromFrequency(5745) == FrameworkChannelState.Band.GHZ_5, "observed 5 GHz");
        check(FrameworkChannelState.bandFromFrequency(5935) == FrameworkChannelState.Band.GHZ_6, "special 6 GHz channel 2 frequency");
        check(FrameworkChannelState.bandFromFrequency(5955) == FrameworkChannelState.Band.GHZ_6, "observed regular 6 GHz");
    }
    private static void check(boolean value, String description) {
        checks++;
        if (!value) throw new AssertionError(description);
    }
}
