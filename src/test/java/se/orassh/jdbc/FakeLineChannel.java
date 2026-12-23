package se.orassh.jdbc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Replays recorded sqlplus output and remembers what was sent. */
final class FakeLineChannel implements LineChannel {

    final List<String> sent = new ArrayList<>();
    private final List<List<String>> replies = new ArrayList<>();
    final List<String> sentRaw = new ArrayList<>();
    final List<Integer> windows = new ArrayList<>();
    int discards;
    private final ArrayDeque<String> incoming = new ArrayDeque<>();
    private final List<String> afterCtrlC = new ArrayList<>();
    private boolean endsWithEof;
    private boolean timedOut;
    private int exitStatus = -1;

    /** The next {@link #readUntil} returns these lines (cut after the marker, like the real one). */
    FakeLineChannel reply(String... lines) {
        replies.add(List.of(lines));
        return this;
    }

    FakeLineChannel endsWithTimeout() {
        timedOut = true;
        return this;
    }

    FakeLineChannel exitsWith(int status) {
        exitStatus = status;
        return this;
    }

    /** Lines that {@link #poll} hands out, one at a time. */
    FakeLineChannel incoming(String... lines) {
        incoming.addAll(List.of(lines));
        return this;
    }

    /** Lines that only arrive once Ctrl-C has been sent, like sqlplus answering an interrupt. */
    FakeLineChannel afterCtrlC(String... lines) {
        afterCtrlC.addAll(List.of(lines));
        return this;
    }

    /** {@link #poll} returns EOF, not null, when the incoming lines are used up. */
    FakeLineChannel thenEof() {
        endsWithEof = true;
        return this;
    }

    @Override
    public void sendRaw(String text) {
        sentRaw.add(text);
        if (text.equals("\u0003")) {
            incoming.addAll(afterCtrlC);
        }
    }

    @Override
    public String poll(long deadlineNanos) {
        if (!incoming.isEmpty()) {
            return incoming.poll();
        }
        return endsWithEof ? EOF : null;
    }

    @Override
    public void setWindow(int count) {
        windows.add(count);
    }

    @Override
    public void discardPending() {
        discards++;
    }

    @Override
    public void send(String line) {
        sent.add(line);
    }

    @Override
    public List<String> readUntil(String marker, long timeoutNanos) {
        return replies.isEmpty() ? List.of() : replies.remove(0);
    }

    @Override
    public boolean timedOut() {
        return timedOut;
    }

    @Override
    public int exitStatus() {
        return exitStatus;
    }
}
