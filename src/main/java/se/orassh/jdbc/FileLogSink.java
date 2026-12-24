package se.orassh.jdbc;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.logging.Logger;

/** Appends lines, with the time in front, to a file on this computer. */
final class FileLogSink implements LogSink {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private final Writer out;
    private final ZoneId zone;
    private boolean closed;

    private FileLogSink(Writer out, ZoneId zone) {
        this.out = out;
        this.zone = zone;
    }

    /**
     * Opens the file for appending. A file that cannot be opened must not stop the connection:
     * the reason goes to {@code warnings} and the result is null.
     */
    static FileLogSink open(String spec, String userHome, ZoneId zone, Logger warnings) {
        try {
            Path path = Paths.get(expandHome(spec, userHome));
            Writer out = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return new FileLogSink(out, zone);
        } catch (IOException | InvalidPathException e) {
            warnings.warning("Cannot write log file " + spec + ": " + e.getMessage());
            return null;
        }
    }

    /** {@code ~} and {@code ~/x} start in the home directory. */
    static String expandHome(String path, String userHome) {
        if (path.equals("~")) {
            return userHome;
        }
        if (path.startsWith("~/") || path.startsWith("~\\")) {
            return userHome + path.substring(1);
        }
        return path;
    }

    @Override
    public synchronized void write(LogLevel level, long epochMillis, String body) {
        if (closed) {
            return;
        }
        try {
            out.write(TIME.format(Instant.ofEpochMilli(epochMillis).atZone(zone)) + " " + body + "\n");
            out.flush();
        } catch (IOException ignored) {
            // a broken log must not break the connection
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        try {
            out.close();
        } catch (IOException ignored) {
            // nothing more to do
        }
    }
}
