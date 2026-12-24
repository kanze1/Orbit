package com.limelight.nvstream;

import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

/** One process-wide native connection, including its host-side start and quit commands. */
final class ConnectionGate {
    private enum State { NEW, WAITING, PREPARING, STARTING, ACTIVE, STOPPING, CLOSED }

    private final Runnable interruptNative, stopNative, cleanupBridge;
    private Session owner;

    ConnectionGate(Runnable interruptNative, Runnable stopNative, Runnable cleanupBridge) {
        this.interruptNative = interruptNative;
        this.stopNative = stopNative;
        this.cleanupBridge = cleanupBridge;
    }

    // All state transitions use the gate monitor. Never hold it across network
    // operations or native start/stop, which may block or call back into Java.
    final class Session {
        private State state = State.NEW;

        private boolean acquire() throws InterruptedException {
            synchronized (ConnectionGate.this) {
                if (state != State.NEW) return false;
                state = State.WAITING;
                try {
                    while (owner != null && state == State.WAITING) ConnectionGate.this.wait();
                } catch (InterruptedException e) {
                    state = State.CLOSED;
                    throw e;
                }
                if (state != State.WAITING) return false;
                owner = this;
                state = State.PREPARING;
                return true;
            }
        }

        // Recheck at each command boundary. An already issued request may
        // finish after cancellation, but cannot authorize a subsequent launch.
        boolean preparing() {
            synchronized (ConnectionGate.this) {
                return state == State.PREPARING;
            }
        }

        void start(BooleanSupplier prepare, Runnable setup, IntSupplier startNative) throws InterruptedException {
            if (!acquire()) return;
            boolean installed = false, connected = false, handedOff = false;
            try {
                if (!prepare.getAsBoolean()) return;
                synchronized (ConnectionGate.this) {
                    if (state != State.PREPARING) return;
                    installed = true;
                    setup.run();
                    state = State.STARTING;
                }

                // LiStartConnection unwinds its own native resources on nonzero return.
                connected = startNative.getAsInt() == 0;
                synchronized (ConnectionGate.this) {
                    if (connected && state == State.STARTING) {
                        state = State.ACTIVE;
                        handedOff = true;
                    }
                }
            } finally {
                // Until ACTIVE, only this worker may tear down the bridge. A
                // late native success after interrupt must also be stopped.
                if (!handedOff) finish(installed, connected, null);
            }
        }

        void stop(Runnable afterStop) {
            synchronized (ConnectionGate.this) {
                switch (state) {
                    case NEW:
                    case WAITING:
                        state = State.CLOSED;
                        ConnectionGate.this.notifyAll();
                        return;
                    case PREPARING:
                        state = State.STOPPING;
                        return;
                    case STARTING:
                        state = State.STOPPING;
                        // A synchronous flag update, serialized with ownership transfer.
                        interruptNative.run();
                        return;
                    case ACTIVE:
                        state = State.STOPPING;
                        break;
                    default:
                        return;
                }
            }
            finish(true, true, afterStop);
        }

        private void finish(boolean installed, boolean connected, Runnable afterStop) {
            synchronized (ConnectionGate.this) {
                state = State.STOPPING;
            }
            try {
                try {
                    if (connected) stopNative.run();
                } finally {
                    if (installed) cleanupBridge.run();
                }
                if (afterStop != null) afterStop.run();
            } finally {
                synchronized (ConnectionGate.this) {
                    state = State.CLOSED;
                    owner = null;
                    ConnectionGate.this.notifyAll();
                }
            }
        }
    }
}
