# orassh

JDBC driver for Oracle databases over SSH.

orassh lets JDBC clients such as IntelliJ IDEA work with a database
that can only be reached through an SSH login and the `sqlplus`
command-line client. No port forwarding and no direct network access
to the database listener is needed.

## Status

Early development. Version 0.1 is the first release: a standalone jar
you add to a database client (see [Download](#download)).

## Download

Each release has one file, `orassh-<version>.jar`, with the driver and
its SSH library inside. It needs Java 11 or later and nothing else.
Download it from the [Releases](https://github.com/orassh/orassh/releases)
page, or with `curl`:

    curl -LO https://github.com/orassh/orassh/releases/download/v0.1.0/orassh-0.1.0.jar

Then add it to your database client as described in
[Using orassh in a database client](#using-orassh-in-a-database-client).

## How it works

The driver opens an SSH session to the remote host, starts `sqlplus`
there, sends SQL to it and turns the text output into JDBC result
sets. To the client it looks like an ordinary JDBC connection (see
[Connection URL](#connection-url)):

    jdbc:orassh://user@host/SERVICE

## Connection URL

    jdbc:orassh://[sshuser@]host[:port]/database[?property=value&property=value]

`sqlplus` runs on the SSH host, so the URL names the SSH host, not the
database listener.

- `host` is required. `port` is the SSH port (default 22). Write IPv6
  addresses in brackets: `[::1]`.
- `sshuser` is the SSH login. If it is left out, the `ssh.user` property
  is used; if both are missing the URL is rejected.
- `database` is what is passed to `sqlplus` after the `@`. What it means
  is set by `dbType`: `service` (default, a service name), `sid`, or `tns`
  (an alias in `tnsnames.ora` on the host).
- Values after `=` are URL-encoded (`%40` for `@`).
- Do not put a password in the URL, because URLs end up in logs and
  history. `user:password@` is rejected; use the properties below.

Examples:

    jdbc:orassh://oracle@db1.example.com/ORCLPDB1
    jdbc:orassh://oracle@db1.example.com:2222/ORCL?dbType=sid
    jdbc:orassh://oracle@db1.example.com/PROD?dbType=tns&ssh.keyFile=/home/me/.ssh/id_ed25519

### Properties

Set them in the URL query, in the `Properties` passed to the driver, or
in the Advanced tab of an IntelliJ data source. If a property is given in
both places, the `Properties` value wins. Unknown properties are rejected
(`Unknown property: <name>`), so a typo is not silently ignored.

| Name | Meaning | Default |
|---|---|---|
| `user`, `password` | Database user and password (standard JDBC) | required |
| `ssh.user` | SSH user, if not in the URL | none |
| `ssh.password` | SSH password | none |
| `ssh.keyFile` | Path to the private key | `~/.ssh/id_ed25519`, then `~/.ssh/id_rsa`, if present |
| `ssh.keyPassphrase` | Passphrase of the key | none |
| `ssh.strictHostKey` | `yes`: the host must be in `~/.ssh/known_hosts`; `no`: accept any host key | `yes` |
| `dbType` | `service`, `sid` or `tns` | `service` |
| `sqlplus.path` | Path to `sqlplus` on the host | `sqlplus` (from `PATH`) |
| `env.<NAME>` | Environment variable set before `sqlplus` starts, for example `env.ORACLE_HOME`, `env.TNS_ADMIN`, `env.NLS_LANG` | none |

A malformed URL makes `connect` throw an `SQLException` with SQLState
`08001`. `Driver.acceptsURL` is true for every URL that starts with
`jdbc:orassh:` (case-sensitive), so a broken URL gets a real error
message instead of "no suitable driver".

## Connecting

`DriverManager.getConnection` opens the SSH session, starts `sqlplus` in
a terminal (PTY) on the host with echo off, and logs in to the database.
The database password is sent over the encrypted SSH channel and never
appears on a command line. `close()` ends `sqlplus` and the SSH session;
`isValid(timeout)` runs a trivial query and is `false` once the
connection is lost. Prepared and callable statements are not implemented
yet.

Failures are `SQLException`s:

| Case | SQLState | Message starts with |
|---|---|---|
| Host cannot be reached (DNS, refused, timeout) | `08001` | `Cannot reach host:port over SSH` |
| Unknown SSH host key | `08001` | `SSH host key for host:port is not trusted` |
| Wrong SSH key or password | `28000` | `SSH login to host:port as user was rejected` |
| `sqlplus` not found on the host | `08001` | `sqlplus was not found on host` |
| Wrong database user or password, locked account | `28000` | `Database login as user failed: ORA-...` |
| Database or listener down, unknown service | `08001` | `Database is not available: ORA-...` |
| Other login error from the database | `08004` | `Database login as user failed: ORA-...` |
| Connection lost | `08006` | `The connection to ... was lost` |

The Oracle error number is available with `getErrorCode()`.

## Running SQL

`Connection.createStatement()` gives a `Statement` that sends its SQL to
`sqlplus` and reads the answer as CSV.

- **Queries:** `SELECT` and `WITH` through `executeQuery` give a forward-only,
  read-only `ResultSet`. Text, numbers and dates are supported. `NULL` is
  `null`; Oracle itself does not tell an empty string from `NULL`. A
  column's type comes from its first row: a number is `NUMERIC`, text that
  looks like `YYYY-MM-DD HH24:MI:SS[.FF]` is `TIMESTAMP` (`getDate`,
  `getTime` and `getTimestamp` read it), anything else is `VARCHAR`. The
  driver sets the session's `NLS_DATE_FORMAT`, `NLS_TIMESTAMP_FORMAT` and
  `NLS_NUMERIC_CHARACTERS` to get a format it can read; an `ALTER SESSION`
  that changes them changes how dates and numbers are read.
- **Changes:** `INSERT`, `UPDATE`, `DELETE` and `MERGE` through
  `executeUpdate` give the number of rows. `CREATE`, `ALTER` (including
  `ALTER SESSION`), `DROP` and other DDL give 0. `COMMIT` and `ROLLBACK`
  work as SQL, and as `Connection.commit()`, `rollback()` and
  `setAutoCommit`. Auto-commit is on by default.
- **Errors:** an `ORA-` or `SP2-` error becomes an `SQLException` with the
  Oracle number in `getErrorCode()`.
- **Not allowed:** `sqlplus` commands such as `HOST`, `!`, `SPOOL`, `EXIT`
  and `SET` throw an `SQLException` and nothing is run. So does a second
  statement after a semicolon, a line with only `/`, and a line longer than
  4000 characters. PL/SQL blocks, `CREATE PROCEDURE` and similar, and
  `CallableStatement` throw `SQLFeatureNotSupportedException`: they come later.

### Fetching in batches

The result is read as it is needed. Each batch is `min(fetchSize, 500)` rows,
and 500 when no fetch size is set (0): a lower value is followed, a higher
one stops at 500. The number is sent to `sqlplus` as `SET ARRAYSIZE` before
the query, and `sqlplus` is held back while the driver has that many lines
waiting, so a big result is never held in memory. `ResultSet.getFetchSize()`
returns the size in use.

### One statement at a time

A `sqlplus` session has one active statement. A new statement on the same
`Connection` waits until the one before it is read to the end or closed
(also from another thread), and everything stays in the same session and
transaction. Do not open a second statement on one thread before the first
`ResultSet` is read or closed: it waits for ever.

`Statement.cancel()`, `setQueryTimeout` (an `SQLTimeoutException`) and
`close()` on a half-read `ResultSet` interrupt the statement with Ctrl-C.
`sqlplus` answers `ORA-01013`, the driver reads away the rest of the output,
and the session is ready for the next statement.

## Metadata

`Connection.getMetaData()` gives what a database client needs to show the
database. Everything is read from the `ALL_*` views, so the login sees what
it may see and nothing needs DBA rights. Oracle has no catalogs in the JDBC
sense: the `catalog` argument is ignored and `catalog` columns are `null`;
a schema is an Oracle user. Patterns (`%`, `_`, `\` as escape) work as in
JDBC, `null` means all, and names are matched as they are stored (capitals).

| Method | Gives |
|---|---|
| `getSchemas()`, `getSchemas(catalog, pattern)` | `TABLE_SCHEM`, `TABLE_CATALOG` (`ALL_USERS`) |
| `getCatalogs()` | nothing |
| `getTableTypes()` | `SYSTEM TABLE`, `TABLE`, `VIEW` |
| `getTables(catalog, schemaPattern, tablePattern, types)` | tables and views with `REMARKS`; tables and views owned by `SYS` and `SYSTEM` are `SYSTEM TABLE`; `types == null` is all |
| `getColumns(catalog, schemaPattern, tablePattern, columnPattern)` | the JDBC columns from `ALL_TAB_COLUMNS`, in table order |
| `getPrimaryKeys(catalog, schema, table)` | `COLUMN_NAME`, `KEY_SEQ`, `PK_NAME` |
| `getIndexInfo(catalog, schema, table, unique, approximate)` | indexes and their columns; `TYPE` is always `tableIndexOther`; `unique` leaves out non-unique indexes |
| `getTypeInfo()` | `VARCHAR2`, `NUMBER`, `DATE`, `TIMESTAMP` |
| `getImportedKeys`, `getExportedKeys`, `getCrossReference` | not implemented yet: `SQLFeatureNotSupportedException` |
| procedures, functions, user-defined types, privileges | empty answers |

A table that does not exist, or one the login may not see, gives an empty
answer, not an error. Metadata queries run in the same session as other
statements, so they wait for an open `ResultSet` to be read or closed, and
they leave no transaction open. The answers are read in full before they are
returned. A closed connection throws `SQLException` with SQLState `08003`.

`ResultSet.getMetaData()` gives the column name or alias as `sqlplus` writes
it, and the type. For a query of the form `SELECT * FROM [schema.]table` or
`SELECT col, col FROM [schema.]table [WHERE ...]` (no aliases, no joins) the
type name, size, nullability, table and schema come from `ALL_TAB_COLUMNS`:
`NUMBER(10,2)` is precision 10 and scale 2, a `NUMBER` without either is
precision 0 and scale -127, text has the declared length. For other queries
the size is taken from the values read so far, nullability is unknown, and
the table and schema names are empty. A column index outside the result
throws `SQLException` with SQLState `S1002` and the text
`Invalid column index: 5`.

## Using orassh in a database client

Download `orassh-<version>.jar` from the [Releases](https://github.com/orassh/orassh/releases)
page (for example `https://github.com/orassh/orassh/releases/download/v0.1.0/orassh-0.1.0.jar`),
or build it with `./mvnw package`: `target/orassh-<version>.jar`
holds the driver and its one dependency.

IntelliJ IDEA / DataGrip:

1. *Database → + → Driver* (or *Data Source → Drivers*). Name: `orassh`.
2. Under *Driver Files* add the orassh jar (`orassh-<version>.jar`, the standalone jar from the build).
3. *Class*: `se.orassh.jdbc.Driver`.
4. *URL template*: `jdbc:orassh://{host::localhost}[:{port::22}]/{database}[?<&,{:identifier}={:param}>]`.
   The template has no user part: IntelliJ fills `{user}` from the *User* field, and that is the database user, not the SSH user.
5. Create a *Data Source* with that driver and fill in:
   - *Host* = the SSH host, *Port* = the SSH port (22).
   - *User* and *Password* = the **database** user and password (properties `user`, `password`).
   - *Database* = the name passed to `sqlplus`. What it means is set by `dbType`: a service name (default), a SID, or a `tnsnames.ora` alias.
   - Tab *Advanced*: `ssh.user` is **required** (the SSH login). `ssh.keyFile`, `ssh.password`, `ssh.keyPassphrase`, `ssh.strictHostKey`, `dbType` (`service`, `sid` or `tns`) and the other properties from the [property table](#properties) are optional, with the same names.
6. *Test Connection*, then the *Schemas* tab: pick which schemas to show.

Without `ssh.user` the URL is rejected (`SQLException`, SQLState `08001`)
and *Test Connection* shows the error.

Other clients (DBeaver, SQuirreL) need the same three things: the jar, the
class name and the URL (without a user part, with `ssh.user` as a property).

## Building and testing

Java 11 or later and Maven (the wrapper is included) are needed:

    ./mvnw verify

The unit tests run without network or database. The end-to-end tests
(`*E2E`) need Docker: they start Oracle Free with `sshd` in one container
with `testenv/testenv.sh`, log in over SSH with a key pair generated for
the run, and remove the container when the tests are done, also when a
test fails. The first run downloads the image (about 1 GB) and takes a
few minutes. CI runs the same script.

To start and stop the environment by hand:

    testenv/testenv.sh start
    testenv/testenv.sh stop

## Trademarks

Oracle and SQL*Plus are trademarks of Oracle Corporation. This project
is not affiliated with or endorsed by Oracle.

## License

Copyright 2026 Thomas Podal

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE).
