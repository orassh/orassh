package se.orassh.jdbc;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Lets one statement at a time use a {@code sqlplus} session, in the order they asked. A waiting
 * statement can be cancelled or time out, and when the statement in front is a half-read result the
 * queue asks it to read away the rest, so that the waiting one is not held up for ever.
 */
final class StatementQueue {

    /** A statement that keeps the session until its result is read: it can be asked to read ahead. */
    interface Holder {
        /** Reads the rest of the result away in the background, and releases the queue when done. */
        void requestSpill();

        /** True when the holder no longer has anything to read away. */
        boolean isOver();
    }

    /** One statement's place in the queue. Cancelling it makes {@link #acquire} throw. */
    final class Wait {
        private final long deadlineNanos;
        private final boolean wantsSession;
        private volatile boolean cancelled;

        private Wait(long timeoutMillis, boolean wantsSession) {
            this.deadlineNanos = timeoutMillis > 0 ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis) : 0;
            this.wantsSession = wantsSession;
        }

        /** Leaves the queue with an exception; does nothing to the statement that is running. */
        void cancel() {
            cancelled = true;
            wake();
        }
    }

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final ArrayDeque<Wait> waiting = new ArrayDeque<>();
    private boolean busy;
    private boolean closed;
    private Holder holder;
    private Holder asked;

    /** A place in the queue that gives up after {@code timeoutMillis} (0 waits for ever). */
    Wait newWait(long timeoutMillis) {
        return new Wait(timeoutMillis, true);
    }

    /** Like {@link #newWait} for a caller that only wants to use the session when it is free, not to hurry the holder. */
    Wait newPatientWait(long timeoutMillis) {
        return new Wait(timeoutMillis, false);
    }

    /** Waits for the session. Throws if cancelled, timed out or the queue is closed. */
    void acquire(Wait wait) throws SQLException {
        lock.lock();
        try {
            failIfClosed();
            waiting.add(wait);
            try {
                awaitTurn(wait);
            } finally {
                waiting.remove(wait);
                changed.signalAll();
            }
        } finally {
            lock.unlock();
        }
    }

    private void awaitTurn(Wait wait) throws SQLException {
        while (true) {
            failIfClosed();
            if (wait.cancelled) {
                throw new SQLException("The statement was cancelled while it waited for the connection", "HY008");
            }
            if (!busy && waiting.peek() == wait) {
                busy = true;
                return;
            }
            askHolderToStepAside();
            awaitChange(wait);
        }
    }

    private void awaitChange(Wait wait) throws SQLException {
        try {
            if (wait.deadlineNanos == 0) {
                changed.await();
                return;
            }
            long left = wait.deadlineNanos - System.nanoTime();
            if (left <= 0) {
                throw new SQLTimeoutException("Timed out waiting for the previous statement on this connection", "HYT00");
            }
            changed.await(left, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for the connection", SqlStates.LOST, e);
        }
    }

    private void askHolderToStepAside() {
        if (busy && holder != null && holder != asked && anyoneWantsSession()) {
            asked = holder;
            holder.requestSpill();
        }
    }

    private boolean anyoneWantsSession() {
        for (Wait w : waiting) {
            if (w.wantsSession && !w.cancelled) {
                return true;
            }
        }
        return false;
    }

    /** The running statement keeps the session until a result is read: waiting ones may ask it to read ahead. */
    void holding(Holder h) {
        lock.lock();
        try {
            if (busy && !h.isOver()) {
                holder = h;
                changed.signalAll();
            }
        } finally {
            lock.unlock();
        }
    }

    /** The running statement is over: the next in line may start. */
    void release() {
        lock.lock();
        try {
            busy = false;
            holder = null;
            asked = null;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** Everyone waiting gets an exception, and so does everyone who asks later. */
    void close() {
        lock.lock();
        try {
            closed = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    private void wake() {
        lock.lock();
        try {
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    private void failIfClosed() throws SQLException {
        if (closed) {
            throw new SQLException("Connection is closed", "08003");
        }
    }
}
