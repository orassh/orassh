package se.orassh.jdbc;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A statement that sends its SQL to {@code sqlplus}. The connection runs one statement at a time,
 * in the order they came: a new one waits for its turn, and a half-read result in front of it is
 * read away so that it comes.
 */
class OrasshStatement extends UnsupportedStatement {

    private static final Pattern ROWS = Pattern.compile("(?i)(\\d+) rows? (created|updated|deleted|merged|inserted)\\.?");
    private static final ScheduledThreadPoolExecutor TIMER = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "orassh-query-timeout");
        t.setDaemon(true);
        return t;
    });

    static {
        TIMER.setRemoveOnCancelPolicy(true);
    }

    private final OrasshConnection connection;
    private final SqlplusSession session;
    private volatile Execution running;
    /** The place in the connection's queue while this statement waits for its turn. */
    private volatile StatementQueue.Wait waiting;
    private ScheduledFuture<?> timeoutTask;
    private OrasshResultSet resultSet;
    private long updateCount = -1;
    private int fetchSize;
    private int maxRows;
    private int queryTimeout;
    private boolean closed;
    private boolean closeOnCompletion;
    /** False for the driver's own catalog queries, so they do not look up their own columns. */
    boolean lookupColumns = true;
    /** A place in the queue that the caller already holds (the column lookup of another statement), or null. */
    StatementQueue.Wait presetWait;

    OrasshStatement(OrasshConnection connection, SqlplusSession session) {
        this.connection = connection;
        this.session = session;
    }

    private void checkOpen() throws SQLException {
        if (closed) {
            throw new SQLException("The statement is closed", "HY010");
        }
        if (session.isClosed()) {
            throw new SQLException("The connection is closed", "08003");
        }
    }

    // ---- running -----------------------------------------------------------------------------

    @Override
    public ResultSet executeQuery(String sql) throws SQLException {
        checkOpen();
        SqlText text = SqlText.parse(sql);
        if (text.kind != SqlText.Kind.QUERY && text.kind != SqlText.Kind.SHOW) {
            throw new SQLException("executeQuery needs a SELECT, WITH or SHOW statement", "07005");
        }
        run(text);
        return resultSet;
    }

    @Override
    public int executeUpdate(String sql) throws SQLException {
        long n = executeLargeUpdate(sql);
        return n > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) n;
    }

    @Override
    public long executeLargeUpdate(String sql) throws SQLException {
        checkOpen();
        SqlText text = SqlText.parse(sql);
        if (text.kind == SqlText.Kind.QUERY || text.kind == SqlText.Kind.SHOW) {
            throw new SQLException("executeUpdate cannot run a query or SHOW: use executeQuery", "07005");
        }
        run(text);
        return updateCount;
    }

    @Override
    public boolean execute(String sql) throws SQLException {
        checkOpen();
        SqlText text = SqlText.parse(sql);
        run(text);
        return resultSet != null;
    }

    /**
     * The output of a SHOW command as CSV lines, header first. Output that starts with a CSV
     * header (every field quoted, like {@code SHOW PDBS} or {@code SHOW PARAMETER}) is kept as it is;
     * anything else ({@code SHOW USER}, {@code SHOW SGA}) becomes one text column, {@code OUTPUT},
     * with a row per non-blank line.
     */
    static List<String> showRows(List<String> output) {
        List<String> lines = new ArrayList<>();
        for (String l : output) {
            if (!l.trim().isEmpty()) {
                lines.add(l);
            }
        }
        if (!lines.isEmpty() && isHeader(lines.get(0))) {
            return lines;
        }
        List<String> rows = new ArrayList<>();
        rows.add("\"OUTPUT\"");
        for (String l : lines) {
            String t = l.replaceAll("\\s+$", "");
            rows.add('"' + t.replace("\"", "\"\"") + '"');
        }
        return rows;
    }

    private static boolean isHeader(String line) {
        String t = line.trim();
        if (!t.startsWith("\"") || !CsvRow.isComplete(t)) {
            return false;
        }
        CsvRow row = CsvRow.parse(t);
        for (int i = 0; i < row.size(); i++) {
            if (!row.isQuoted(i) || row.get(i) == null || row.get(i).isEmpty()) {
                return false;
            }
        }
        return row.size() > 0;
    }

    private void run(SqlText text) throws SQLException {
        closeResultSet();
        updateCount = -1;
        StatementQueue.Wait wait = presetWait != null ? presetWait : session.newWait(queryTimeout * 1000L);
        Execution exec;
        java.util.Map<String, ColumnInfo> columns;
        waiting = wait; // cancel() reaches the statement while it waits, also for its column lookup
        try {
            columns = lookupColumns && text.kind == SqlText.Kind.QUERY
                    ? ColumnLookup.load(connection, text.sql, wait) : null;
            exec = session.begin(text, fetchSize, wait);
        } finally {
            waiting = null;
        }
        running = exec;
        if (queryTimeout > 0) {
            timeoutTask = TIMER.schedule(() -> {
                session.log().debug(() -> "Timeout after " + queryTimeout + " s");
                exec.setTimedOut();
                exec.cancel();
            }, queryTimeout, TimeUnit.SECONDS);
        }
        boolean handedOver = false;
        try {
            String first = exec.awaitBegin();
            if (text.kind == SqlText.Kind.SHOW) {
                List<String> out = new ArrayList<>();
                for (String l = first; l != null; l = exec.next()) {
                    out.add(l);
                }
                exec.throwError(out);
                List<String> rows = showRows(out);
                exec.replay(rows.subList(1, rows.size()));
                resultSet = new OrasshResultSet(exec, this, rows.get(0), fetchSize, maxRows, this::done, null,
                        session.spools());
                handedOver = true;
                session.holding(resultSet);
            } else if (text.kind == SqlText.Kind.QUERY) {
                if (first != null && !first.startsWith("\"")) {
                    List<String> out = new ArrayList<>();
                    for (String l = first; l != null; l = exec.next()) {
                        out.add(l);
                    }
                    exec.throwError(out);
                    throw new SQLException("sqlplus gave no result: " + String.join(" ", out), "HY000");
                }
                resultSet = new OrasshResultSet(exec, this, first, fetchSize, maxRows, this::done, columns,
                        session.spools());
                handedOver = true;
                session.holding(resultSet);
            } else {
                List<String> out = new ArrayList<>();
                for (String l = first; l != null; l = exec.next()) {
                    out.add(l);
                }
                exec.throwError(out);
                long rows = 0;
                for (String l : out) {
                    Matcher m = ROWS.matcher(l.trim());
                    if (m.matches()) {
                        rows = Long.parseLong(m.group(1));
                    }
                }
                updateCount = rows;
                exec.logDone(rows);
            }
        } finally {
            if (!handedOver) {
                exec.close();
                done();
            }
        }
    }

    /** The execution is over: stops the timer. Called once the result is read or closed. */
    private void done() {
        ScheduledFuture<?> t = timeoutTask;
        timeoutTask = null;
        if (t != null) {
            t.cancel(false);
        }
        running = null;
        if (closeOnCompletion && resultSet != null && resultSet.isClosed()) {
            closed = true;
        }
    }

    private void closeResultSet() {
        OrasshResultSet rs = resultSet;
        resultSet = null;
        if (rs != null) {
            rs.close();
        }
    }

    @Override
    public void cancel() throws SQLException {
        checkOpen();
        StatementQueue.Wait w = waiting;
        if (w != null) {
            w.cancel(); // leaves the queue; what is running is not touched
        }
        Execution e = running;
        if (e != null) {
            e.cancel();
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        StatementQueue.Wait w = waiting;
        if (w != null) {
            w.cancel();
        }
        closeResultSet();
    }

    // ---- results -----------------------------------------------------------------------------

    @Override public ResultSet getResultSet() throws SQLException { checkOpen(); return resultSet; }
    @Override public int getUpdateCount() throws SQLException { checkOpen(); return (int) Math.min(updateCount, Integer.MAX_VALUE); }
    @Override public long getLargeUpdateCount() throws SQLException { checkOpen(); return updateCount; }

    @Override
    public boolean getMoreResults() throws SQLException {
        checkOpen();
        closeResultSet();
        updateCount = -1;
        return false;
    }

    @Override public boolean getMoreResults(int current) throws SQLException { return getMoreResults(); }

    // ---- settings ----------------------------------------------------------------------------

    @Override public int getFetchSize() throws SQLException { checkOpen(); return fetchSize; }
    @Override public void setFetchSize(int rows) throws SQLException {
        checkOpen();
        if (rows < 0) { throw new SQLException("Fetch size must not be negative", "HY024"); }
        fetchSize = rows;
    }
    @Override public int getMaxRows() throws SQLException { checkOpen(); return maxRows; }
    @Override public void setMaxRows(int max) throws SQLException {
        checkOpen();
        if (max < 0) { throw new SQLException("Max rows must not be negative", "HY024"); }
        maxRows = max;
    }
    @Override public int getQueryTimeout() throws SQLException { checkOpen(); return queryTimeout; }
    @Override public void setQueryTimeout(int seconds) throws SQLException {
        checkOpen();
        if (seconds < 0) { throw new SQLException("Query timeout must not be negative", "HY024"); }
        queryTimeout = seconds;
    }
    @Override public Connection getConnection() { return connection; }
    @Override public boolean isClosed() { return closed; }
    @Override public SQLWarning getWarnings() throws SQLException { checkOpen(); return null; }
    @Override public void clearWarnings() throws SQLException { checkOpen(); }
    @Override public void setEscapeProcessing(boolean enable) throws SQLException { checkOpen(); }
    @Override public int getFetchDirection() { return ResultSet.FETCH_FORWARD; }
    @Override public void setFetchDirection(int direction) throws SQLException {
        if (direction != ResultSet.FETCH_FORWARD) { throw unsupported("fetch direction"); }
    }
    @Override public int getResultSetConcurrency() { return ResultSet.CONCUR_READ_ONLY; }
    @Override public int getResultSetType() { return ResultSet.TYPE_FORWARD_ONLY; }
    @Override public int getResultSetHoldability() { return ResultSet.HOLD_CURSORS_OVER_COMMIT; }
    @Override public boolean isPoolable() { return false; }
    @Override public void setPoolable(boolean poolable) { }
    @Override public void closeOnCompletion() { closeOnCompletion = true; }
    @Override public boolean isCloseOnCompletion() { return closeOnCompletion; }
}
