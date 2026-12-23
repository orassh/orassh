package se.orassh.jdbc;

import java.util.ArrayList;
import java.util.List;

/** Replays recorded sqlplus output and remembers what was sent. */
final class FakeLineChannel implements LineChannel {

    final List<String> sent = new ArrayList<>();
    private final List<List<String>> replies = new ArrayList<>();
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
