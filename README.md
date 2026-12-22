# orassh

JDBC driver for Oracle databases over SSH.

orassh lets JDBC clients such as IntelliJ IDEA work with a database
that can only be reached through an SSH login and the `sqlplus`
command-line client. No port forwarding and no direct network access
to the database listener is needed.

## Status

Early development. There is no usable release yet.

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
  `sqlplus`. Without it, `sqlplus` must be found anyway (in `PATH` or
  through `sqlplus.path`).
- `/servicename` is what `CONNECT` goes to (`//localhost/servicename`).
  With `dbType=tns` it is an alias in `tnsnames.ora` instead.
- Values after `=` are URL-encoded (`%40` for `@`).
- Do not put a password in the URL, because URLs end up in logs and
  history. `user:password@` is rejected; use the properties below.

Three forms are allowed:

| Form | Meaning |
|---|---|
| `host/servicename` | `CONNECT` to `//localhost/servicename`, without `oraenv` |
| `host\|SID/servicename` | `. oraenv` for the SID, then `CONNECT` to `//localhost/servicename` |
| `host\|SID` | Only for the user `/ as sysdba`: local login without a listener |

With a SID and an ordinary user the service name is required, otherwise
you would end up in the CDB root. `dbType=sid` no longer exists.

Examples:

    jdbc:orassh://oracle@db1.example.com/ORCLPDB1
    jdbc:orassh://oracle@db1.example.com:2222|ORCL/ORCLPDB1?env.NLS_LANG=AMERICAN_AMERICA.AL32UTF8
    jdbc:orassh://oracle@db1.example.com|ORCL            (user: / as sysdba)
    jdbc:orassh://oracle@db1.example.com/PROD?dbType=tns&ssh.keyFile=/home/me/.ssh/id_ed25519

### Database user and password

| User | Password | Run in `sqlplus` |
|---|---|---|
| `scott` | `tiger` | `CONNECT scott/"tiger"@//localhost/svc` |
| `sys as sysdba` | `tiger` | `CONNECT sys/"tiger"@//localhost/svc AS SYSDBA` |
| `/ as sysdba` | empty | `CONNECT / AS SYSDBA` |

- `as sysdba` is recognised at the end of the user name, in any case.
- `/ as sysdba` needs the form `host|SID`, and the user on the server (or
  the `sudo` user) must be in the `dba` group.
- The password is quoted with `"`, so a password containing `"` is
  rejected.

### sudo

`sudo=oracle` runs `oraenv` and `sqlplus` as that user. The passwords are
then stacked in the password field, `databasepassword|sudopassword`:

| Case | Password field |
|---|---|
| Without `sudo` | `tiger` |
| With `sudo` | `tiger\|sshpassword` |
| `/ as sysdba` with `sudo` | `\|sshpassword` |

The field is split only when `sudo` is set, and at the last `|`. The
database password may therefore contain `|`, but the sudo password may not.

### Environment

With a SID the driver runs `export ORACLE_SID=SID ORAENV_ASK=NO; . oraenv`
before `sqlplus`. `env.*` properties are set after that, so they win over
`oraenv`.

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
| `ssh.strictHostKey` | `yes`: the host must be in `~/.ssh/known_hosts`; `no`: accept any host key | `yes` |
| `dbType` | `service` or `tns` | `service` |
| `sudo` | User that `oraenv` and `sqlplus` run as | none |
| `sqlplus.path` | Path to `sqlplus` on the host | `sqlplus` (from `PATH`) |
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
connection is lost. Statements and metadata are not implemented yet.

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
