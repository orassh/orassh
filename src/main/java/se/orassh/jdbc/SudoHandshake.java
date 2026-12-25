package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads what comes before sqlplus starts when the command runs under {@code sudo}: answers the
 * password question once, and turns a refusal into a clear exception.
 */
final class SudoHandshake {

    private final LineChannel channel;
    private final ConnectionUrl url;
    private final List<String> lines = new ArrayList<>();
    private int questions;
    private boolean started;

    SudoHandshake(LineChannel channel, ConnectionUrl url) {
        this.channel = channel;
        this.url = url;
    }

    /**
     * Reads up to the terminal marker, or to the end of the stream when sqlplus failed after sudo
     * had let us in. The lines are those of the login profile and of the setup, without our own markers.
     */
    List<String> readUntilTerminal(long deadlineNanos) throws SQLException {
        while (true) {
            String raw = channel.poll(deadlineNanos);
            if (raw == null) {
                throw new SQLException("Timed out waiting for sudo on " + url.host(), SqlStates.UNREACHABLE);
            }
            if (raw == LineChannel.EOF) {
                return endOfStream();
            }
            String line = raw.trim();
            if (line.equals(SqlplusCommand.TTY_MARKER)) {
                lines.add(line);
                return lines;
            }
            take(line);
        }
    }

    private void take(String line) throws SQLException {
        if (line.isEmpty()) {
            return;
        }
        if (line.equals(SudoCommand.STARTED_MARKER)) {
            started = true;
        } else if (line.equals(SudoCommand.PROMPT)) {
            answerQuestion();
        } else {
            lines.add(line);
        }
    }

    /** The password goes only to the question, once: a second question means that it was wrong. */
    private void answerQuestion() throws SQLException {
        questions++;
        String password = url.sudoPassword();
        if (password == null || password.isEmpty()) {
            throw new SQLException("sudo on " + url.host() + " asks for a password for " + url.sudo()
                    + ", but none was given (use sudopassword|databasepassword)", SqlStates.AUTH);
        }
        if (questions > 1) {
            throw new SQLException("The sudo password for " + url.sudo() + " on " + url.host() + " was not accepted",
                    SqlStates.AUTH);
        }
        channel.sendRaw(password + "\n");
    }

    private List<String> endOfStream() throws SQLException {
        if (lines.contains(SudoCommand.NO_SUDO_MARKER)) {
            throw new SQLException("sudo was not found on " + url.host(), SqlStates.UNREACHABLE);
        }
        if (lines.contains(SudoCommand.NO_BASE64_MARKER)) {
            throw new SQLException("base64 was not found on " + url.host() + ", which sudo needs", SqlStates.UNREACHABLE);
        }
        if (!started) {
            String text = String.join(" ", lines);
            throw new SQLException("sudo to " + url.sudo() + " on " + url.host() + " was refused; is the SSH user"
                    + " allowed to run sudo as " + url.sudo() + "?" + (text.isEmpty() ? "" : " " + text),
                    SqlStates.AUTH);
        }
        return lines;
    }
}
