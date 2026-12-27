package se.orassh.jdbc;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Makes the spools of one connection and closes the ones still open when the connection ends. */
final class RowSpools {

    private final long memoryLimit;
    private final Path directory;
    private final Set<RowSpool> open = ConcurrentHashMap.newKeySet();

    RowSpools(long memoryLimit, Path directory) {
        this.memoryLimit = memoryLimit;
        this.directory = directory;
    }

    static RowSpools standard() {
        return new RowSpools(RowSpool.DEFAULT_MEMORY_LIMIT, Path.of(System.getProperty("java.io.tmpdir")));
    }

    RowSpool create() {
        RowSpool[] made = new RowSpool[1];
        made[0] = new RowSpool(memoryLimit, directory, () -> open.remove(made[0]));
        open.add(made[0]);
        return made[0];
    }

    void closeAll() {
        for (RowSpool s : open) {
            s.close();
        }
    }
}
