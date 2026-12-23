#!/bin/bash
# Start sshd as root, then hand over to the database image's own entrypoint as oracle.
set -e
/usr/sbin/sshd -D -e &
exec runuser -u oracle -- container-entrypoint.sh "$@"
