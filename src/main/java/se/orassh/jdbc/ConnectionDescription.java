package se.orassh.jdbc;

/** The one line that says where a connection goes. Never the values of properties. */
final class ConnectionDescription {

    private ConnectionDescription() {
    }

    static String of(ConnectionUrl url) {
        StringBuilder text = new StringBuilder("Connecting to ").append(url.host()).append(':').append(url.port())
                .append(" as ssh user ").append(url.sshUser())
                .append(", database user ").append(url.user());
        if (url.sid() != null) {
            text.append(", SID ").append(url.sid());
        }
        if (url.service() != null) {
            text.append(", service ").append(url.service());
        }
        return text.toString();
    }
}
