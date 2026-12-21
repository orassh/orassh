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
sets. To the client it looks like an ordinary JDBC connection:

    jdbc:orassh://user@host/SERVICE

## Trademarks

Oracle and SQL*Plus are trademarks of Oracle Corporation. This project
is not affiliated with or endorsed by Oracle.

## License

Copyright 2026 Thomas Podal

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE).
