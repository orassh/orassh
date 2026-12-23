package se.orassh.jdbc;

import java.sql.SQLException;

import static se.orassh.jdbc.ConnectionUrl.invalid;

/**
 * The address part of a URL: {@code //[user@]host[:port][|SID][/service][?query]}, without the
 * {@code jdbc:orassh:} prefix. Nothing is looked up; the query is kept raw.
 */
final class UrlAddress {

    static final int DEFAULT_PORT = 22;

    final String urlUser;
    final String host;
    final int port;
    final String sid;
    final String service;
    final String query;

    private UrlAddress(String urlUser, String host, int port, String sid, String service, String query) {
        this.urlUser = urlUser;
        this.host = host;
        this.port = port;
        this.sid = sid;
        this.service = service;
        this.query = query;
    }

    /** @param afterPrefix the URL after {@code jdbc:orassh:}, starting with {@code //} */
    static UrlAddress parse(String afterPrefix) throws SQLException {
        if (!afterPrefix.startsWith("//")) {
            throw invalid(ConnectionUrl.FORMAT);
        }
        String rest = afterPrefix.substring(2);

        String query = textAfter(rest, '?');
        rest = textBefore(rest, '?');
        String path = textAfter(rest, '/');
        String authority = textBefore(rest, '/');

        String userInfo = null;
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            userInfo = authority.substring(0, at);
            authority = authority.substring(at + 1);
        }

        String sidText = textAfter(authority, '|');
        authority = textBefore(authority, '|');
        String sid = decodeSid(sidText);

        String[] hostAndPort = splitHostAndPort(authority);
        String host = decodeHost(hostAndPort[0]);
        int port = hostAndPort[1] == null ? DEFAULT_PORT : parsePort(hostAndPort[1]);

        String urlUser = decodeUser(userInfo);
        String service = path == null || path.isEmpty() ? null : PercentDecoding.decode(path);
        return new UrlAddress(urlUser, host, port, sid, service, query);
    }

    /** The text after the first {@code separator}, or null if there is none. */
    private static String textAfter(String text, char separator) {
        int i = text.indexOf(separator);
        return i < 0 ? null : text.substring(i + 1);
    }

    private static String textBefore(String text, char separator) {
        int i = text.indexOf(separator);
        return i < 0 ? text : text.substring(0, i);
    }

    private static String decodeSid(String sidText) throws SQLException {
        if (sidText == null) {
            return null;
        }
        if (sidText.isEmpty()) {
            throw invalid("SID is empty");
        }
        return PercentDecoding.decode(sidText);
    }

    /** Returns {host, portText} where portText is null if absent; handles {@code [::1]:22}. */
    private static String[] splitHostAndPort(String authority) throws SQLException {
        if (authority.startsWith("[")) {
            return splitBracketedHost(authority);
        }
        int colon = authority.indexOf(':');
        if (colon < 0) {
            return new String[] {authority, null};
        }
        return new String[] {authority.substring(0, colon), authority.substring(colon + 1)};
    }

    private static String[] splitBracketedHost(String authority) throws SQLException {
        int close = authority.indexOf(']');
        if (close < 0) {
            throw invalid("host is missing");
        }
        String after = authority.substring(close + 1);
        if (after.startsWith(":")) {
            return new String[] {authority.substring(1, close), after.substring(1)};
        }
        if (!after.isEmpty()) {
            throw invalid(ConnectionUrl.FORMAT);
        }
        return new String[] {authority.substring(1, close), null};
    }

    private static String decodeHost(String host) throws SQLException {
        if (host.isEmpty()) {
            throw invalid("host is missing");
        }
        return PercentDecoding.decode(host);
    }

    private static String decodeUser(String userInfo) throws SQLException {
        if (userInfo != null && userInfo.indexOf(':') >= 0) {
            throw invalid("do not put a password in the URL, use the ssh.password property");
        }
        return userInfo == null || userInfo.isEmpty() ? null : PercentDecoding.decode(userInfo);
    }

    private static int parsePort(String text) throws SQLException {
        int port = -1;
        if (!text.isEmpty() && text.length() <= 5 && text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            port = Integer.parseInt(text);
        }
        if (port < 1 || port > 65535) {
            throw invalid("port must be 1-65535, was \"" + text + "\"");
        }
        return port;
    }
}
