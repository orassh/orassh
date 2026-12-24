package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.List;

/** Logs, at trace level, every line that goes to and comes from sqlplus. */
final class LoggingLineChannel implements LineChannel {

    private final LineChannel inner;
    private final ConnectionLog log;

    LoggingLineChannel(LineChannel inner, ConnectionLog log) {
        this.inner = inner;
        this.log = log;
    }

    @Override
    public void send(String line) throws SQLException {
        log.trace(() -> "> " + line);
        inner.send(line);
    }

    @Override
    public void sendRaw(String text) throws SQLException {
        log.trace(() -> "> " + printable(text));
        inner.sendRaw(text);
    }

    /** Lines of sent text each get the marker; Ctrl-C is shown as {@code ^C}. */
    private static String printable(String text) {
        String shown = text.replace("\u0003", "^C").replaceAll("\\R$", "");
        return shown.replaceAll("\\R", "\n> ");
    }

    @Override
    public List<String> readUntil(String marker, long timeoutNanos) throws SQLException {
        List<String> lines = inner.readUntil(marker, timeoutNanos);
        for (String line : lines) {
            log.trace(() -> "< " + line);
        }
        return lines;
    }

    @Override
    public String poll(long deadlineNanos) throws SQLException {
        String line = inner.poll(deadlineNanos);
        if (line != null && line != EOF) {
            log.trace(() -> "< " + line);
        }
        return line;
    }

    @Override
    public void setWindow(int count) {
        inner.setWindow(count);
    }

    @Override
    public void discardPending() {
        inner.discardPending();
    }

    @Override
    public boolean timedOut() {
        return inner.timedOut();
    }

    @Override
    public int exitStatus() {
        return inner.exitStatus();
    }
}
