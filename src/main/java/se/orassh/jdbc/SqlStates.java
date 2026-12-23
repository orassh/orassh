package se.orassh.jdbc;

/** The SQLState values the driver reports for connection and login failures. */
final class SqlStates {

    static final String UNREACHABLE = "08001";
    static final String LOST = "08006";
    static final String REJECTED = "08004";
    static final String AUTH = "28000";

    private SqlStates() {
    }
}
