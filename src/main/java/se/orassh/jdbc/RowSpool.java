package se.orassh.jdbc;

import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayDeque;

/**
 * Rows of a result that were read away to let the next statement run, kept in order: in memory up
 * to a limit, after that in a temporary file that only the user can read. The file is deleted when
 * the spool is closed.
 */
final class RowSpool implements AutoCloseable {

    /** Characters of row text kept in memory (about 16 MiB) before the rest goes to a file. */
    static final long DEFAULT_MEMORY_LIMIT = 8L * 1024 * 1024;

    private final long memoryLimit;
    private final Path directory;
    private final Runnable onClose;
    private final ArrayDeque<String> inMemory = new ArrayDeque<>();
    private long memoryUsed;
    private RandomAccessFile file;
    private Path path;
    private long readPosition;
    private long writePosition;
    private boolean closed;

    RowSpool(long memoryLimit, Path directory, Runnable onClose) {
        this.memoryLimit = memoryLimit;
        this.directory = directory;
        this.onClose = onClose;
    }

    synchronized void add(String row) throws IOException {
        if (closed) {
            return;
        }
        if (file == null && memoryUsed + row.length() <= memoryLimit) {
            inMemory.add(row);
            memoryUsed += row.length();
            return;
        }
        appendToFile(row);
    }

    /** The next row in the order they were added, or null when none is left. */
    synchronized String poll() throws IOException {
        if (closed) {
            return null;
        }
        if (!inMemory.isEmpty()) {
            return inMemory.poll();
        }
        if (file == null || readPosition >= writePosition) {
            return null;
        }
        return readFromFile();
    }

    /** True when rows went to a file. */
    synchronized boolean usesFile() {
        return path != null;
    }

    synchronized Path file() {
        return path;
    }

    private void appendToFile(String row) throws IOException {
        if (file == null) {
            path = createPrivateFile();
            file = new RandomAccessFile(path.toFile(), "rw");
        }
        byte[] bytes = row.getBytes(StandardCharsets.UTF_8);
        file.seek(writePosition);
        file.writeInt(bytes.length);
        file.write(bytes);
        writePosition = file.getFilePointer();
    }

    private String readFromFile() throws IOException {
        file.seek(readPosition);
        int length = file.readInt();
        byte[] bytes = new byte[length];
        try {
            file.readFully(bytes);
        } catch (EOFException e) {
            throw new IOException("The spool file is cut short", e);
        }
        readPosition = file.getFilePointer();
        if (readPosition >= writePosition) {
            deleteFile(); // everything is read: nothing is left on the disk
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private Path createPrivateFile() throws IOException {
        Path created;
        try {
            created = Files.createTempFile(directory, "orassh-rows-", ".tmp",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException notPosix) {
            created = Files.createTempFile(directory, "orassh-rows-", ".tmp");
            created.toFile().setReadable(false, false);
            created.toFile().setReadable(true, true);
            created.toFile().setWritable(false, false);
            created.toFile().setWritable(true, true);
        }
        created.toFile().deleteOnExit();
        return created;
    }

    private void deleteFile() {
        if (file == null) {
            return;
        }
        try {
            file.close();
        } catch (IOException ignored) {
            // the file is deleted anyway
        }
        file = null;
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // deleteOnExit is the last resort
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            inMemory.clear();
            deleteFile();
        }
        onClose.run();
    }
}
