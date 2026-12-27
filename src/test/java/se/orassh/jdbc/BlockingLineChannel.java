package se.orassh.jdbc;

import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** A channel whose {@link #poll} waits for lines, like the real one: tests feed it from another thread. */
final class BlockingLineChannel implements LineChannel {

    private final LinkedBlockingQueue<String> incoming = new LinkedBlockingQueue<>();
    private final List<String> afterCtrlC;
    volatile int ctrlC;

    BlockingLineChannel(String... afterCtrlC) {
        this.afterCtrlC = List.of(afterCtrlC);
    }

    void feed(String... lines) {
        incoming.addAll(List.of(lines));
    }

    @Override
    public String poll(long deadlineNanos) {
        try {
            if (deadlineNanos < 0) {
                return incoming.take();
            }
            long left = deadlineNanos - System.nanoTime();
            return incoming.poll(Math.max(left, 0), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    @Override
    public void sendRaw(String text) {
        if (text.equals("\u0003")) {
            ctrlC++;
            incoming.addAll(afterCtrlC);
        }
    }

    @Override public void send(String line) { }
    @Override public List<String> readUntil(String marker, long timeoutNanos) { return List.of(); }
    @Override public void setWindow(int count) { }
    @Override public void discardPending() { }
    @Override public boolean timedOut() { return false; }
    @Override public int exitStatus() { return -1; }
}
