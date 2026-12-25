package se.orassh.jdbc;

import java.util.function.Consumer;

/**
 * Hands JSch's own log to the connection log: its debug and info lines show at trace, warnings at
 * info, errors at error. It also tells which authentication method worked, for the info line.
 */
final class JschLogBridge implements com.jcraft.jsch.Logger {

    private static final String SUCCEEDED = "Authentication succeeded (";

    private final ConnectionLog log;
    private final Consumer<String> authenticated;

    JschLogBridge(ConnectionLog log, Consumer<String> authenticated) {
        this.log = log;
        this.authenticated = authenticated;
    }

    /** Always on while logging, so that the authentication line is seen even below trace. */
    @Override
    public boolean isEnabled(int level) {
        return log.enabled(LogLevel.ERROR);
    }

    @Override
    public void log(int level, String message) {
        if (message.startsWith(SUCCEEDED)) {
            authenticated.accept(message.substring(SUCCEEDED.length()).replaceAll("\\)\\.?\\s*$", ""));
        }
        log.log(mapped(level), () -> "JSch: " + message);
    }

    static LogLevel mapped(int jschLevel) {
        switch (jschLevel) {
            case com.jcraft.jsch.Logger.WARN: return LogLevel.INFO;
            case com.jcraft.jsch.Logger.ERROR:
            case com.jcraft.jsch.Logger.FATAL: return LogLevel.ERROR;
            default: return LogLevel.TRACE;
        }
    }
}
