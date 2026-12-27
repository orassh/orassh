# orassh

JDBC driver for Oracle databases over SSH.

orassh lets JDBC clients such as IntelliJ IDEA work with a database
that can only be reached through an SSH login and the `sqlplus`
command-line client. No port forwarding and no direct network access
to the database listener is needed.

## Status

Early development. Version 0.1 is the first release: a standalone jar
you add to a database client (see [Download](#download)).

New in 0.1.2:

- A half-read result no longer blocks the next statement, and a statement
  waiting in the queue can be cancelled.
- `host|SID/container` with `/ as sysdba` selects the container.
- `internal_logon=sysdba` is accepted as the sysdba role.

New in 0.1.1:

- `oraenv` runs for the SID in the URL (`host|SID/servicename`).
- `sudo=oracle` logs in as another user with `sudo`.
- `log.level` and `log.file` control the driver log.
- CI builds the jar and the IntelliJ plugin zip as artifacts.

## Download

Each release has `orassh-<version>.jar`, with the driver and
its SSH library inside, and `orassh-<version>.zip`, the
[IntelliJ plugin](#intellij-plugin). The jar needs Java 11 or later and
nothing else. Download it from the [Releases](https://github.com/orassh/orassh/releases)
page, or with `curl`:

    curl -LO https://github.com/orassh/orassh/releases/download/v0.1.2/orassh-0.1.2.jar

Then add it to your database client as described in
[Using orassh in a database client](#using-orassh-in-a-database-client).

## How it works

The driver opens an SSH session to the remote host, starts `sqlplus`
there, sends SQL to it and turns the text output into JDBC result
sets. To the client it looks like an ordinary JDBC connection (see
[Connection URL](#connection-url)):

    jdbc:orassh://user@host/SERVICE

## Connection URL

    jdbc:orassh://[sshuser@]host[:port][|SID][/servicename][?property=value&property=value]

`sqlplus` runs on the SSH host, so the URL names the SSH host, not the
database listener. The listener is always reached as `localhost:1521`
from the host; there is no setting for another address.

- `host` is required. `port` is the SSH port (default 22). Write IPv6
  addresses in brackets: `[::1]`.
- `sshuser` is the SSH login. If it is left out, the `ssh.user` property
  is used; if both are missing the URL is rejected.
- `|SID` is optional. With it the driver runs `oraenv` for that SID before
  `sqlplus` (see [Environment](#environment)). Without it, `sqlplus` must be
  found anyway: in `PATH`, through `sqlplus.path` or through `env.ORACLE_HOME`.
- `/servicename` is what `CONNECT` goes to (`//localhost/servicename`).
  With `dbType=tns` it is an alias in `tnsnames.ora` instead.
- Values after `=` are URL-encoded (`%40` for `@`).
- Do not put a password in the URL, because URLs end up in logs and
  history. `user:password@` is rejected; use the properties below.

Four forms are allowed:

| Form | Meaning |
|---|---|
| `host/servicename` | `CONNECT` to `//localhost/servicename`, without `oraenv` |
| `host\|SID/servicename` | `. oraenv` for the SID, then `CONNECT` to `//localhost/servicename` |
| `host\|SID` | Only for the user `/ as sysdba`: local login without a listener, in the root container |
| `host\|SID/container` | Only for the user `/ as sysdba`: as above, then `ALTER SESSION SET CONTAINER=container` |

The name after the slash is the *container* name for `/ as sysdba` (it is
not looked up through a listener) and the *service name* for every other
user.

With a SID and an ordinary user the service name is required, otherwise
you would end up in the CDB root. `dbType=sid` no longer exists.

Examples:

    jdbc:orassh://oracle@db1.example.com/ORCLPDB1
    jdbc:orassh://oracle@db1.example.com:2222|ORCL/ORCLPDB1?env.NLS_LANG=AMERICAN_AMERICA.AL32UTF8
    jdbc:orassh://oracle@db1.example.com|ORCL            (user: / as sysdba, root container)
    jdbc:orassh://oracle@db1.example.com|ORCL/PDB1       (user: / as sysdba, container PDB1)
    jdbc:orassh://oracle@db1.example.com/PROD?dbType=tns&ssh.keyFile=/home/me/.ssh/id_ed25519

### Database user and password

| User | Password | Run in `sqlplus` |
|---|---|---|
| `scott` | `tiger` | `CONNECT scott/"tiger"@//localhost/svc` |
| `sys as sysdba` | `tiger` | `CONNECT sys/"tiger"@//localhost/svc AS SYSDBA` |
| `/ as sysdba` | empty | `CONNECT / AS SYSDBA` |
| `/ as sysdba` with `host\|SID/PDB1` | empty | `CONNECT / AS SYSDBA`, then `ALTER SESSION SET CONTAINER=PDB1` |
| `/` with `internal_logon=sysdba` | empty | `CONNECT / AS SYSDBA` (same as `/ as sysdba`) |
| `sys` with `internal_logon=sysdba` | `tiger` | `CONNECT sys/"tiger"@//localhost/svc AS SYSDBA` |

- `as sysdba` is recognised at the end of the user name, in any case.
- The property `internal_logon=sysdba` (any case) means the same as `as sysdba`
  at the end of the user name. It is what database clients such as the
  IntelliJ database tool send when you choose the role *sysdba* and type `/`
  as the user. It may be given in the URL or in `Properties`, and together
  with `as sysdba` in the user name. An empty value counts as missing. Other
  roles, such as `sysoper`, are refused with an `SQLException`.
- The user `/` without the role is refused: use `/ as sysdba` or
  `internal_logon=sysdba`. The password may be empty for `/` with the role.
- `/ as sysdba` needs the form `host|SID` or `host|SID/container`, and the
  user on the server (or the `sudo` user) must be in the `dba` group. With a
  container name the session is moved there right after login, before the
  `nls_*` settings are made, so they apply in the container. The name may
  contain only letters, digits, `_`, `$` and `#`, and start with a letter.
  If the container does not exist, or the switch fails, the login fails with
  an `SQLException` that has the Oracle error code and the container name:
  the connection is never left in the root.
- `host/name` without a SID, and `dbType=tns`, are still refused for
  `/ as sysdba`.
- The password is quoted with `"`, so a password containing `"` is
  rejected.

### sudo

On a typical Oracle server you log in over SSH with your own account and
become `oracle` with `sudo`. `sudo=oracle` does that for `oraenv` and
`sqlplus`, in all three URL forms, for example
`jdbc:orassh://me@host|SID/servicename?sudo=oracle`. The command is
`sudo -iu oracle`, so the profile of that user is read, followed by the
same steps as without `sudo`: `. oraenv` (with a SID), `env.*`, `sqlplus`.
What the profile prints is not part of the login.

The sudo password and the database password are stacked in the password
field, `sudopassword|databasepassword`:

| Case | Password field |
|---|---|
| Without `sudo` | `tiger` |
| With `sudo` | `sudopw\|tiger` |
| `/ as sysdba` with `sudo` | `sudopw\|` |
| With `sudo` and no sudo password (`NOPASSWD`) | `\|tiger` |
| `/ as sysdba` with `sudo` and no sudo password | `\|` or empty |

The field is split only when `sudo` is set, and at the first `|`. The
database password may therefore contain `|`, but the sudo password may not.

The sudo password is sent only when `sudo` asks for it (with its own
prompt, so that it is recognised in any language), with echo off and never
on a command line. If `sudo` asks again, the password was wrong and the
login stops: it is not sent a second time.

### Environment

With a SID the driver runs this on the host, in this order, before anything
is sent to the database:

1. `export ORACLE_SID=SID ORAENV_ASK=NO; . oraenv </dev/null`. If
   `env.ORACLE_SID` is set it is used as the SID instead.
2. The `env.*` properties, so they win over `oraenv`. Examples are
   `env.ORACLE_HOME`, `env.TNS_ADMIN` and `env.NLS_LANG`.
3. `sqlplus`.

`oraenv` is looked for in `PATH` and then in `/usr/local/bin`, because a
non-interactive SSH shell often has neither `ORACLE_HOME` nor
`/usr/local/bin` set up. Whatever `oraenv` prints is discarded, so it does
not disturb the login or end up in a result. The SID and the `env.*` values
are quoted for the shell.

Without a SID (`host/servicename`) `oraenv` is not run: `sqlplus` must be
in `PATH`, or you set `sqlplus.path` or `env.ORACLE_HOME` (see below).

The login fails with an `SQLException` (SQLState `08001`) that names the
host and the SID when `oraenv` is not found, when the SID is not in
`/etc/oratab` or `oraenv` gives no `ORACLE_HOME` with `bin/sqlplus`, and
when `sqlplus` is still not found. The last message suggests `env.ORACLE_HOME`
or `sqlplus.path`.

**Hosts without `oraenv`:** leave out the SID and set either

- `env.ORACLE_HOME=/u01/app/oracle/product/19c/dbhome_1`: the driver then
  puts `$ORACLE_HOME/bin` first in `PATH`, or
- `sqlplus.path=/u01/app/oracle/product/19c/dbhome_1/bin/sqlplus`, together
  with `env.ORACLE_HOME`, because `sqlplus` needs it to find its message files.

### Properties

Set them in the URL query, in the `Properties` passed to the driver, or
in the Advanced tab of an IntelliJ data source. If a property is given in
both places, the `Properties` value wins. Unknown properties are rejected
(`Unknown property: <name>`), so a typo is not silently ignored.

| Name | Meaning | Default |
|---|---|---|
| `user`, `password` | Database user and password, see above | required (`password` is empty for `/ as sysdba`) |
| `ssh.user` | SSH user, if not in the URL | none |
| `ssh.password` | SSH password | none |
| `ssh.keyFile` | Path to the private key | `~/.ssh/id_ed25519`, then `~/.ssh/id_rsa`, if present |
| `ssh.keyPassphrase` | Passphrase of the key | none |
| `ssh.agent` | `yes`: also offer the keys in the ssh-agent at `SSH_AUTH_SOCK` (before the default key files, after `ssh.keyFile`; needs Java 16 or later); `no`: only key files and password | `yes` |
| `ssh.strictHostKey` | `yes`: the host must be in `~/.ssh/known_hosts`; `no`: accept any host key | `yes` |
| `dbType` | `service` or `tns` | `service` |
| `internal_logon` | Role for the login: `sysdba` (see above); same as `as sysdba` in the user name | none |
| `sudo` | User that `oraenv` and `sqlplus` run as | none |
| `sqlplus.path` | Path to `sqlplus` on the host | `sqlplus` (from `PATH`, or `$ORACLE_HOME/bin` when `env.ORACLE_HOME` is set) |
| `log.level` | `off`, `error`, `info`, `debug` or `trace`; see [Logging](#logging) | `off` |
| `log.file` | Log file on this computer, for example `~/orassh.log`; appended to | none |
| `env.<NAME>` | Environment variable, for example `env.ORACLE_HOME`, `env.TNS_ADMIN`, `env.NLS_LANG` | none |

A malformed URL or property set makes `connect` throw an `SQLException`
with SQLState `08001`, before any SSH connection is opened.
`Driver.acceptsURL` is true for every URL that starts with
`jdbc:orassh:` (case-sensitive), so a broken URL gets a real error
message instead of "no suitable driver".

## Connecting

`DriverManager.getConnection` opens the SSH session, starts `sqlplus` in
a terminal (PTY) on the host with echo off, and logs in to the database.
The database password is sent over the encrypted SSH channel and never
appears on a command line. `close()` ends `sqlplus` and the SSH session;
`isValid(timeout)` runs a trivial query and is `false` once the
connection is lost. Callable statements are not implemented yet.

Failures are `SQLException`s:

| Case | SQLState | Message starts with |
|---|---|---|
| Host cannot be reached (DNS, refused, timeout) | `08001` | `Cannot reach host:port over SSH` |
| Unknown SSH host key | `08001` | `SSH host key for host:port is not trusted` |
| Wrong SSH key or password | `28000` | `SSH login to host:port as user was rejected` |
| `sqlplus` not found on the host | `08001` | `sqlplus was not found on host` |
| `oraenv` not found, or the SID not in `/etc/oratab` | `08001` | `oraenv was not found on host` / `oraenv on host gave no ORACLE_HOME` |
| Wrong sudo password | `28000` | `The sudo password for user on host was not accepted` |
| `sudo` asks for a password but none was given | `28000` | `sudo on host asks for a password for user, but none was given` |
| The SSH user may not run `sudo` as that user | `28000` | `sudo to user on host was refused` |
| `sudo` not found on the host | `08001` | `sudo was not found on host` |
| Wrong database user or password, locked account | `28000` | `Database login as user failed: ORA-...` |
| Database or listener down, unknown service | `08001` | `Database is not available: ORA-...` |
| Other login error from the database | `08004` | `Database login as user failed: ORA-...` |
| Connection lost | `08006` | `The connection to ... was lost` |
| Unknown `log.level` | `08001` | `Invalid value for log.level: "verbose". Use off, error, info, debug or trace` |

The Oracle error number is available with `getErrorCode()`.

## Logging

Set `log.level` to see what the driver does, for example when a
connection fails: `log.level=debug` and `log.file=~/orassh.log` in the
data source properties or in the URL
(`jdbc:orassh://user@host/SVC?log.level=debug&log.file=%7E/orassh.log`).
The default is `off`, and then nothing is built or written.

Every line has the time, the level, a four-character id of the connection
(so that two connections can be told apart) and the text:

```
2026-12-24 10:15:03.123 DEBUG [c3f9] SQL: select * from emp where ename = 'KING'
```

The levels add up, so `debug` also shows `info` and `error`:

| Level | What is logged |
|---|---|
| `error` | Every error that becomes an `SQLException`, with the cause |
| `info` | The connection (host, port, SSH user, database user, SID and service), how the SSH login went, the time it took to connect, and close |
| `debug` | The shell command that starts `sqlplus`, what the host prints before it (for example from `oraenv`), every SQL statement with its parameters filled in, rows and time per statement, cancel and timeout |
| `trace` | Every line to and from `sqlplus`, and the log of JSch (the SSH library) |

Passwords (`password`, `ssh.password`, `ssh.keyPassphrase`, the sudo part
of the password and the one in the `connect` line) are replaced by `***`
on every level. SQL statements and their parameters are **not** secrets and
are logged as they are on `debug`: do not log at `debug` if your
statements contain sensitive values.

Without `log.file`, the lines go to `java.util.logging`, the logger
`se.orassh` (`Driver.getParentLogger()`; errors as `SEVERE`, the other
levels as `INFO`, with the level in the text). With `log.file` they go to
the file as well; `~` is your home directory and the file is appended to,
never overwritten. If the file cannot be opened the connection is made
anyway, and a warning goes to `java.util.logging`.

In IntelliJ the lines are in `idea.log` (*Help → Show Log in Files*) and in
the file from `log.file`; follow it with `tail -f ~/orassh.log`.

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
- **SHOW:** the `sqlplus` command `SHOW` (`SHOW PDBS`, `SHOW USER`,
  `SHOW CON_NAME`, `SHOW PARAMETER name` and the rest) runs through
  `executeQuery` or `execute` and gives a `ResultSet`. Output with a header,
  like `SHOW PDBS` or `SHOW PARAMETER`, gives its columns; other output,
  like `SHOW USER`, gives one text column, `OUTPUT`, with a row per line.
  It must be on one line. An unknown option or a missing privilege (`SHOW
  PDBS` needs SYSDBA) is an `SQLException` with the `SP2-` or `ORA-` number.
- **Not allowed:** other `sqlplus` commands, such as `HOST`, `!`, `SPOOL`, `EXIT`
  and `SET`, throw an `SQLException` and nothing is run. So does a second
  statement after a semicolon, a line with only `/`, and a line longer than
  4000 characters. PL/SQL blocks, `CREATE PROCEDURE` and similar, and
  `CallableStatement` throw `SQLFeatureNotSupportedException`: they come later.

### Prepared statements

`prepareStatement` works like `createStatement`, with `?` parameters. `sqlplus`
has no bind variables, so the driver puts each parameter into the SQL text as
a literal: text in quotes with `'` doubled, numbers, `DATE`/`TIMESTAMP`
literals, or `NULL`. Line breaks and other control characters in a text
parameter are written as `CHR(n)` joined with `||`, so a parameter never
reaches `sqlplus` as a line of its own. A line of the SQL longer than 4000
characters is refused. Streams, LOBs, arrays and refs throw
`SQLFeatureNotSupportedException`.

### Fetching in batches

The result is read as it is needed. Each batch is `min(fetchSize, 500)` rows,
and 500 when no fetch size is set (0): a lower value is followed, a higher
one stops at 500. The number is sent to `sqlplus` as `SET ARRAYSIZE` before
the query, and `sqlplus` is held back while the driver has that many lines
waiting, so a big result is not held in memory (except when the rest of it is
read away for a waiting statement, see below). `ResultSet.getFetchSize()`
returns the size in use.

### One statement at a time

A `sqlplus` session runs one statement at a time, and everything stays in the
same session and transaction. Statements on one `Connection` go through a
queue in the order they came, also the driver's own commands (`commit`,
`rollback`, `set autocommit`) and the metadata queries.

A half-read `ResultSet` does not hold the queue up. When another statement
is waiting, the driver reads the rest of the open result away (in the
background) and lets the next statement run. The open `ResultSet` is read on
as usual, with the same rows in the same order. Without a waiting statement
nothing changes: the result is fetched in batches as above. Another thread
can read the result while the rest is read away; no row is lost or repeated.

The rows that are read away are kept in memory up to 8 Mi characters of row
text per result (about 16 MiB). Above that they go to a temporary file on the
client, in the directory `java.io.tmpdir`, that only the user can read. The
file is deleted when the result is read to the end or closed, and when the
connection is closed.

A statement that waits can be cancelled: `Statement.cancel()` makes it leave
the queue with an `SQLException` (`HY008`) and does not touch the statement
that is running. `setQueryTimeout` counts the waiting time too (an
`SQLTimeoutException`). `Connection.close()` wakes every statement that
waits with an `SQLException` (`08003`).

`Statement.cancel()`, `setQueryTimeout` (an `SQLTimeoutException`) and
`close()` on a result that is half read, also while its rest is read away,
interrupt the statement with Ctrl-C. `sqlplus` answers `ORA-01013`, the
driver reads away the rest of the output, and the session is ready for the
next statement. A waiting statement then comes through.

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

## IntelliJ plugin

For IntelliJ IDEA Ultimate and DataGrip (anything with Database Tools) the
plugin adds **orassh** to the list of data sources: no jar, class name or
URL template to fill in.

1. Download `orassh-<version>.zip` from the [Releases](https://github.com/orassh/orassh/releases) page.
2. *Settings → Plugins → ⚙ → Install Plugin from Disk…*, pick the zip and restart the IDE.
3. *Database → + → Data Source → orassh*, then fill in host, database, user and password.

The properties from the [property table](#properties) are in the *Advanced*
tab with their descriptions and defaults. To set an environment variable
(`env.ORACLE_HOME`, `env.TNS_ADMIN`, `env.NLS_LANG`) add a property with that
name there. If you added the driver by hand before, remove it when you install
the plugin, so there is only one driver called orassh.

Other clients (DBeaver, plain JDBC) use the standalone jar as before; see below.
The plugin is built in `intellij/`: `./mvnw package`, then `./gradlew test verifyPlugin`
in that directory (JDK 21).

## Using orassh in a database client

Download `orassh-<version>.jar` from the [Releases](https://github.com/orassh/orassh/releases)
page (for example `https://github.com/orassh/orassh/releases/download/v0.1.2/orassh-0.1.2.jar`),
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
   - *Database* = the service name (default), or a `tnsnames.ora` alias when `dbType=tns`.
   - Tab *Advanced*: set `ssh.user` (the SSH login) unless the URL has an `sshuser@` part, which this template does not. `ssh.keyFile`, `ssh.password`, `ssh.keyPassphrase`, `ssh.agent`, `ssh.strictHostKey`, `dbType` (`service` or `tns`), `sudo` and the other properties from the [property table](#properties) are optional, with the same names.
6. *Test Connection*, then the *Schemas* tab: pick which schemas to show.

If neither `sshuser@` in the URL nor `ssh.user` is set, the URL is rejected
(`SQLException`, SQLState `08001`) and *Test Connection* shows the error.

With `sudo` set, the *Password* field holds two passwords,
`sudopassword|databasepassword`: see [sudo](#sudo).

The client template covers the usual case, a service name. A SID
(`host|SID/servicename`) and the user `/ as sysdba` or `/` with the role *sysdba* (`host|SID`, `host|SID/container`) need a full
URL as described in [Connection URL](#connection-url), not the client
template.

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

Every build in CI has the standalone jar (`orassh-jar`) and the IntelliJ
plugin zip (`orassh-intellij-plugin`) as artifacts, so a change can be tried
before it is released: *Actions → the run → Artifacts*, or `gh run download`.

To start and stop the environment by hand:

    testenv/testenv.sh start
    testenv/testenv.sh stop

## Trademarks

Oracle and SQL*Plus are trademarks of Oracle Corporation. This project
is not affiliated with or endorsed by Oracle.

## License

Copyright 2026 Thomas Podal

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE).
