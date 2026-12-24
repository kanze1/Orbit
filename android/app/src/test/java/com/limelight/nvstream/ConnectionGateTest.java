package com.limelight.nvstream;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class ConnectionGateTest {
    private final List<String> events = new CopyOnWriteArrayList<>();
    private final ConnectionGate gate = new ConnectionGate(() -> events.add("interrupt"),
            () -> events.add("stop"), () -> events.add("cleanup"));
    private final ConnectionGate.Session first = gate.new Session();
    private final ConnectionGate.Session next = gate.new Session();
    private final Runnable quit = () -> events.add("quit");

    private void connect(ConnectionGate.Session session) throws InterruptedException {
        session.start(() -> events.add("prepare"), () -> events.add("setup"), () -> {
            events.add("start");
            return 0;
        });
    }

    private static FutureTask<Void> async(Callable<Void> work) {
        FutureTask<Void> task = new FutureTask<>(work);
        Thread worker = new Thread(task);
        worker.setDaemon(true);
        worker.start();
        return task;
    }

    // A subsequent synchronized operation on gate can proceed only when
    // acquire() has actually dropped the monitor to wait for the current owner.
    private FutureTask<Void> queueNext() throws InterruptedException {
        CountDownLatch entered = new CountDownLatch(1);
        FutureTask<Void> task = async(() -> {
            synchronized (gate) {
                entered.countDown();
                connect(next);
            }
            return null;
        });
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        return task;
    }

    @Test public void cancelledBeforeStartCannotStartLater() throws Exception {
        first.stop(quit);
        connect(first);
        assertTrue(events.isEmpty());
        connect(next);
        first.stop(quit);
        next.stop(null);
        assertEquals(Arrays.asList("prepare", "setup", "start", "stop", "cleanup"), events);
    }

    @Test public void waitingSessionCanCancelWithoutStoppingTheOwnerOrSendingCommands() throws Exception {
        connect(first);
        FutureTask<Void> pending = queueNext();
        next.stop(quit);
        pending.get(5, TimeUnit.SECONDS);
        connect(next);
        first.stop(quit);
        first.stop(quit);
        assertEquals(Arrays.asList("prepare", "setup", "start", "stop", "cleanup", "quit"), events);
    }

    @Test public void cancellingDuringHostRequestPreventsFollowupLaunchAndNativeStart() throws Exception {
        first.start(() -> {
            assertTrue(first.preparing());
            first.stop(quit);
            assertFalse(first.preparing());
            return true;
        }, () -> fail("setup"), () -> 0);
        assertTrue(events.isEmpty());
        connect(next);
        next.stop(null);
        assertEquals(Arrays.asList("prepare", "setup", "start", "stop", "cleanup"), events);
    }

    @Test public void preparationAndNativeFailuresReleaseExactlyOnce() throws Exception {
        first.start(() -> false, () -> fail("setup"), () -> 0);
        next.start(() -> true, () -> events.add("setup"), () -> -1);
        ConnectionGate.Session current = gate.new Session();
        connect(current);
        first.stop(quit);
        next.stop(quit);
        current.stop(null);
        assertEquals(Arrays.asList("setup", "cleanup", "prepare", "setup", "start", "stop", "cleanup"), events);
    }

    @Test public void lateNativeSuccessIsStoppedBeforeAnotherSessionMayStart() throws Exception {
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch returnFromNative = new CountDownLatch(1);
        FutureTask<Void> worker = async(() -> {
            first.start(() -> true, () -> events.add("setup"), () -> {
                starting.countDown();
                try {
                    assertTrue(returnFromNative.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return 0;
            });
            return null;
        });
        assertTrue(starting.await(5, TimeUnit.SECONDS));
        first.stop(quit);
        first.stop(quit);
        FutureTask<Void> pending = queueNext();
        synchronized (gate) {
            assertEquals(Arrays.asList("setup", "interrupt"), events);
        }
        returnFromNative.countDown();
        worker.get(5, TimeUnit.SECONDS);
        pending.get(5, TimeUnit.SECONDS);
        first.stop(quit);
        next.stop(null);
        assertEquals(Arrays.asList("setup", "interrupt", "stop", "cleanup",
                "prepare", "setup", "start", "stop", "cleanup"), events);
    }

    @Test public void failedNativeStartAfterInterruptDoesNotStopTwiceOrQuit() throws Exception {
        first.start(() -> true, () -> events.add("setup"), () -> {
            first.stop(quit);
            return -1;
        });
        first.stop(quit);
        assertEquals(Arrays.asList("setup", "interrupt", "cleanup"), events);
    }

    @Test public void ownerRetainedThroughQuitEvenWhenItThrows() throws Exception {
        connect(first);
        FutureTask<Void> pending = queueNext();
        assertThrows(IllegalStateException.class, () -> first.stop(() -> {
            first.stop(quit);
            events.add("quit");
            synchronized (gate) {
                assertEquals(Arrays.asList("prepare", "setup", "start", "stop", "cleanup", "quit"), events);
            }
            throw new IllegalStateException();
        }));
        pending.get(5, TimeUnit.SECONDS);
        next.stop(null);
        assertEquals(Arrays.asList("prepare", "setup", "start", "stop", "cleanup", "quit",
                "prepare", "setup", "start", "stop", "cleanup"), events);
    }

    @Test public void failedNativeStopStillCleansUpAndNeverQuits() throws Exception {
        ConnectionGate failing = new ConnectionGate(() -> fail("interrupt"),
                () -> { throw new IllegalStateException(); }, () -> events.add("cleanup"));
        ConnectionGate.Session broken = failing.new Session();
        connect(broken);
        assertThrows(IllegalStateException.class, () -> broken.stop(quit));
        broken.stop(quit);
        failing.new Session().start(() -> {
            events.add("next");
            return false;
        }, () -> fail("setup"), () -> 0);
        assertEquals(Arrays.asList("prepare", "setup", "start", "cleanup", "next"), events);
    }
}
