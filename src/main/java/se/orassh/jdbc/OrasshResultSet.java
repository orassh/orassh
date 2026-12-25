package se.orassh.jdbc;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.regex.Pattern;

/**
 * Rows read from {@code sqlplus} as they are needed. Text, numbers and dates are supported: the
 * fetch size decides how many rows {@code sqlplus} runs ahead of the reader, so a big result is never
 * held in memory. A column's type is taken from the first row: unquoted output is a number, quoted
 * output that looks like {@code YYYY-MM-DD HH24:MI:SS[.FF]} is a timestamp, anything else is text.
 */
final class OrasshResultSet extends UnsupportedResultSet {

    private static final Pattern TIMESTAMP = Pattern.compile("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?");

    private final Execution exec;
    private final OrasshStatement statement;
    private final CsvRow header;
    private final String[] names;
    private final int fetchRows;
    private final int maxRows;
    private final Runnable onDone;
    private final String headerText;
    private final int[] types;
    private final java.util.Map<String, ColumnInfo> catalog;
    private int[] longest;
    private int[] mostDecimals;

    private CsvRow pending;
    private CsvRow current;
    private boolean closed;
    private boolean exhausted;
    private boolean wasNull;
    private int rowsInPage;
    private long rowNumber;

    /** Reads the first row (if there is one) so the column types are known. */
    OrasshResultSet(Execution exec, OrasshStatement statement, String headerLine,
                    int fetchSize, int maxRows, Runnable onDone,
                    java.util.Map<String, ColumnInfo> catalog) throws SQLException {
        this.exec = exec;
        this.catalog = catalog == null ? java.util.Collections.emptyMap() : catalog;
        this.statement = statement;
        this.headerText = headerLine;
        // sqlplus prints no header at all when a query gives no rows: the result is then empty
        this.header = headerLine == null ? CsvRow.parse("") : CsvRow.parse(headerLine);
        this.names = new String[header.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = header.get(i) == null ? "" : header.get(i);
        }
        this.fetchRows = SqlplusSession.rowsPerFetch(fetchSize);
        this.maxRows = maxRows;
        this.onDone = onDone;
        this.types = new int[names.length];
        java.util.Arrays.fill(types, Types.VARCHAR);
        this.longest = new int[names.length];
        this.mostDecimals = new int[names.length];
        if (headerLine == null) {
            exhausted = true;
            finish();
            return;
        }
        try {
            pending = read();
        } catch (SQLException | RuntimeException e) {
            finish();
            throw e;
        }
        if (pending != null) {
            for (int i = 0; i < types.length && i < pending.size(); i++) {
                types[i] = typeOf(pending, i);
            }
        }
    }

    private static int typeOf(CsvRow row, int i) {
        String v = row.get(i);
        if (!row.isQuoted(i)) {
            return v == null ? Types.VARCHAR : Types.NUMERIC;
        }
        return TIMESTAMP.matcher(v).matches() ? Types.TIMESTAMP : Types.VARCHAR;
    }

    // ---- reading -----------------------------------------------------------------------------

    /** The next row, or null at the end. */
    private CsvRow read() throws SQLException {
        while (true) {
            String line = exec.next();
            if (line == null) {
                exhausted = true;
                finish();
                return null;
            }
            SQLException error = SqlplusSession.errorOf(line, exec.isTimedOut());
            if (error != null) {
                // a statement that fails part-way: read away the rest, then report it
                while (exec.next() != null) {
                    // nothing: the rest of the output is of no use
                }
                finish();
                exhausted = true;
                throw error;
            }
            if (rowsInPage == SqlplusSession.PAGE_SIZE) {
                rowsInPage = 0;
                if (line.equals(headerText)) {
                    continue; // sqlplus starts a new page with the header again
                }
            }
            if (line.isEmpty() && names.length != 1) {
                continue;
            }
            String text = line;
            while (!CsvRow.isComplete(text)) {
                String more = exec.next();
                if (more == null) {
                    break;
                }
                text = text + "\n" + more;
            }
            rowsInPage++;
            CsvRow row = CsvRow.parse(text);
            observe(row);
            return row;
        }
    }

    /** Remembers how wide the values are, for the column sizes when the catalog does not tell. */
    private void observe(CsvRow row) {
        for (int i = 0; i < names.length && i < row.size(); i++) {
            String v = row.get(i);
            if (v == null) {
                continue;
            }
            longest[i] = Math.max(longest[i], v.length());
            int dot = v.indexOf('.');
            if (dot >= 0) {
                mostDecimals[i] = Math.max(mostDecimals[i], v.length() - dot - 1);
            }
        }
    }

    private void finish() {
        try {
            exec.logDone(rowNumber);
            exec.close();
        } finally {
            onDone.run();
        }
    }

    @Override
    public boolean next() throws SQLException {
        checkOpen();
        if (maxRows > 0 && rowNumber >= maxRows) {
            current = null;
            exhausted = true;
            finish();
            return false;
        }
        CsvRow row = pending != null ? pending : (exhausted ? null : read());
        pending = null;
        current = row;
        if (row == null) {
            return false;
        }
        rowNumber++;
        return true;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        current = null;
        pending = null;
        finish();
    }

    @Override public boolean isClosed() { return closed; }

    private void checkOpen() throws SQLException {
        if (closed) {
            throw new SQLException("The result set is closed", "HY010");
        }
    }

    private String value(int column) throws SQLException {
        checkOpen();
        if (current == null) {
            throw new SQLException("The result set is not on a row", "24000");
        }
        if (column < 1 || column > current.size() || column > names.length) {
            throw new SQLException("Invalid column index: " + column, "S1002");
        }
        String v = current.get(column - 1);
        wasNull = v == null;
        return v;
    }

    private CsvRow row() { return current; }

    @Override public boolean wasNull() throws SQLException { checkOpen(); return wasNull; }

    // ---- values ------------------------------------------------------------------------------

    @Override public String getString(int c) throws SQLException { return value(c); }

    private BigDecimal number(int c) throws SQLException {
        String v = value(c);
        if (v == null) {
            return null;
        }
        try {
            return new BigDecimal(v.trim());
        } catch (NumberFormatException e) {
            throw new SQLException("Not a number in column " + c + ": " + v, "22018", e);
        }
    }

    @Override public BigDecimal getBigDecimal(int c) throws SQLException { return number(c); }

    @Override
    @SuppressWarnings("deprecation")
    public BigDecimal getBigDecimal(int c, int scale) throws SQLException {
        BigDecimal n = number(c);
        return n == null ? null : n.setScale(scale, java.math.RoundingMode.HALF_UP);
    }

    @Override public byte getByte(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.byteValueExact(); }
    @Override public short getShort(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.shortValueExact(); }
    @Override public int getInt(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : exact(c, n, Integer.MIN_VALUE, Integer.MAX_VALUE).intValue(); }
    @Override public long getLong(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : exact(c, n, Long.MIN_VALUE, Long.MAX_VALUE).longValue(); }
    @Override public float getFloat(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.floatValue(); }
    @Override public double getDouble(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.doubleValue(); }

    private static BigDecimal exact(int c, BigDecimal n, long min, long max) throws SQLException {
        BigDecimal whole = n.setScale(0, java.math.RoundingMode.DOWN);
        if (whole.compareTo(BigDecimal.valueOf(min)) < 0 || whole.compareTo(BigDecimal.valueOf(max)) > 0) {
            throw new SQLException("Number out of range in column " + c + ": " + n, "22003");
        }
        return whole;
    }

    @Override
    public boolean getBoolean(int c) throws SQLException {
        String v = value(c);
        if (v == null) {
            return false;
        }
        String t = v.trim();
        if (t.equalsIgnoreCase("true") || t.equalsIgnoreCase("y") || t.equalsIgnoreCase("yes")) {
            return true;
        }
        if (t.equalsIgnoreCase("false") || t.equalsIgnoreCase("n") || t.equalsIgnoreCase("no")) {
            return false;
        }
        return number(c).signum() != 0;
    }

    @Override
    public Timestamp getTimestamp(int c) throws SQLException {
        String v = value(c);
        if (v == null) {
            return null;
        }
        try {
            return Timestamp.valueOf(v.trim());
        } catch (IllegalArgumentException e) {
            try {
                return Timestamp.valueOf(Date.valueOf(v.trim()).toLocalDate().atStartOfDay());
            } catch (IllegalArgumentException e2) {
                throw new SQLException("Not a date or time in column " + c + ": " + v, "22007", e);
            }
        }
    }

    @Override
    public Date getDate(int c) throws SQLException {
        Timestamp t = getTimestamp(c);
        return t == null ? null : Date.valueOf(t.toLocalDateTime().toLocalDate());
    }

    @Override
    public Time getTime(int c) throws SQLException {
        Timestamp t = getTimestamp(c);
        return t == null ? null : Time.valueOf(t.toLocalDateTime().toLocalTime());
    }

    @Override
    public Object getObject(int c) throws SQLException {
        String v = value(c);
        if (v == null) {
            return null;
        }
        CsvRow r = row();
        if (!r.isQuoted(c - 1)) {
            return number(c);
        }
        if (TIMESTAMP.matcher(v).matches()) {
            return getTimestamp(c);
        }
        return v;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getObject(int c, Class<T> type) throws SQLException {
        if (type == String.class) { return (T) getString(c); }
        if (type == BigDecimal.class) { return (T) getBigDecimal(c); }
        if (type == Integer.class) { int v = getInt(c); return wasNull ? null : (T) Integer.valueOf(v); }
        if (type == Long.class) { long v = getLong(c); return wasNull ? null : (T) Long.valueOf(v); }
        if (type == Double.class) { double v = getDouble(c); return wasNull ? null : (T) Double.valueOf(v); }
        if (type == Boolean.class) { boolean v = getBoolean(c); return wasNull ? null : (T) Boolean.valueOf(v); }
        if (type == Timestamp.class) { return (T) getTimestamp(c); }
        if (type == Date.class) { return (T) getDate(c); }
        if (type == Time.class) { return (T) getTime(c); }
        if (type == Object.class) { return (T) getObject(c); }
        throw unsupported("getObject as " + type.getName());
    }

    // ---- by name -----------------------------------------------------------------------------

    @Override
    public int findColumn(String label) throws SQLException {
        checkOpen();
        for (int i = 0; i < names.length; i++) {
            if (names[i].equalsIgnoreCase(label)) {
                return i + 1;
            }
        }
        throw new SQLException("No column named " + label, "S0022");
    }

    @Override public String getString(String l) throws SQLException { return getString(findColumn(l)); }
    @Override public boolean getBoolean(String l) throws SQLException { return getBoolean(findColumn(l)); }
    @Override public byte getByte(String l) throws SQLException { return getByte(findColumn(l)); }
    @Override public short getShort(String l) throws SQLException { return getShort(findColumn(l)); }
    @Override public int getInt(String l) throws SQLException { return getInt(findColumn(l)); }
    @Override public long getLong(String l) throws SQLException { return getLong(findColumn(l)); }
    @Override public float getFloat(String l) throws SQLException { return getFloat(findColumn(l)); }
    @Override public double getDouble(String l) throws SQLException { return getDouble(findColumn(l)); }
    @Override public BigDecimal getBigDecimal(String l) throws SQLException { return getBigDecimal(findColumn(l)); }
    @Override public Date getDate(String l) throws SQLException { return getDate(findColumn(l)); }
    @Override public Time getTime(String l) throws SQLException { return getTime(findColumn(l)); }
    @Override public Timestamp getTimestamp(String l) throws SQLException { return getTimestamp(findColumn(l)); }
    @Override public Object getObject(String l) throws SQLException { return getObject(findColumn(l)); }
    @Override public <T> T getObject(String l, Class<T> type) throws SQLException { return getObject(findColumn(l), type); }

    // ---- state -------------------------------------------------------------------------------

    @Override public int getRow() throws SQLException { checkOpen(); return current == null ? 0 : (int) rowNumber; }
    @Override public boolean isBeforeFirst() throws SQLException { checkOpen(); return rowNumber == 0 && pending != null; }
    @Override public boolean isAfterLast() throws SQLException { checkOpen(); return current == null && rowNumber > 0 && exhausted; }
    @Override public boolean isFirst() throws SQLException { checkOpen(); return current != null && rowNumber == 1; }
    @Override public int getFetchDirection() { return FETCH_FORWARD; }
    @Override public void setFetchDirection(int direction) throws SQLException {
        if (direction != FETCH_FORWARD) { throw unsupported("fetch direction"); }
    }
    /** The rows {@code sqlplus} fetches at a time: the fetch size, but at most 500. */
    @Override public int getFetchSize() { return fetchRows; }
    @Override public void setFetchSize(int rows) throws SQLException {
        if (rows < 0) { throw new SQLException("Fetch size must not be negative", "HY024"); }
    }
    @Override public int getType() { return TYPE_FORWARD_ONLY; }
    @Override public int getConcurrency() { return CONCUR_READ_ONLY; }
    @Override public int getHoldability() { return HOLD_CURSORS_OVER_COMMIT; }
    @Override public Statement getStatement() { return statement; }
    @Override public SQLWarning getWarnings() { return null; }
    @Override public void clearWarnings() { }
    @Override public String getCursorName() throws SQLException { throw unsupported("cursor names"); }

    @Override
    public ResultSetMetaData getMetaData() throws SQLException {
        checkOpen();
        ColumnInfo[] info = new ColumnInfo[names.length];
        for (int i = 0; i < info.length; i++) {
            ColumnInfo known = catalog.get(names[i]);
            if (known != null) {
                info[i] = known;
            } else if (types[i] == Types.NUMERIC) {
                info[i] = ColumnInfo.unknown(Math.max(1, longest[i] - (mostDecimals[i] > 0 ? 1 : 0)), mostDecimals[i], Math.max(1, longest[i]));
            } else if (types[i] == Types.TIMESTAMP) {
                info[i] = ColumnInfo.unknown(29, 0, 29);
            } else {
                info[i] = ColumnInfo.unknown(Math.max(1, longest[i]), 0, Math.max(1, longest[i]));
            }
        }
        return new OrasshResultSetMetaData(names, types, info);
    }
}
