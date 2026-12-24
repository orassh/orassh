#!/usr/bin/env bash
# Test environment: Oracle Free with sshd in one container.
# Used by CI and for local runs alike.
#
#   testenv/testenv.sh start        build the image, start the container, wait until the database answers, FREEPDB1 is open and the listener serves it
#   testenv/testenv.sh authorize [user]   add the public key on stdin to the user's authorized_keys (default oracle)
#   testenv/testenv.sh host         print the host sshd is reachable on
#   testenv/testenv.sh port         print the host port mapped to sshd
#   testenv/testenv.sh stop         remove the container (safe to run when it is not running)
#
# ORASSH_TESTENV_NAME (container name), ORASSH_TESTENV_IMAGE and ORASSH_TESTENV_TIMEOUT can be overridden through the environment.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NAME="${ORASSH_TESTENV_NAME:-orassh-testenv}"
IMAGE="${ORASSH_TESTENV_IMAGE:-orassh-testenv:local}"
TIMEOUT="${ORASSH_TESTENV_TIMEOUT:-600}"

# With a remote Docker daemon (DOCKER_HOST=tcp://host:port) the published port is on that host.
if [[ "${DOCKER_HOST:-}" =~ ^tcp://([^:/]+) ]]; then
  HOST="${BASH_REMATCH[1]}"; BIND=""
else
  HOST="127.0.0.1"; BIND="127.0.0.1:"
fi

case "${1:-}" in
  start)
    docker rm -f "$NAME" >/dev/null 2>&1 || true
    docker build -q -t "$IMAGE" "$here" >/dev/null
    docker run -d --name "$NAME" --user root -p "${BIND}:22" \
      -e ORACLE_PASSWORD="$(head -c 18 /dev/urandom | base64 | tr -dc 'A-Za-z0-9')x1" \
      "$IMAGE" >/dev/null
    deadline=$((SECONDS + TIMEOUT))
    until docker exec -u oracle "$NAME" bash -lc "printf 'select open_mode from v\$pdbs;\n' | sqlplus -s -L / as sysdba | grep -q 'READ WRITE' && lsnrctl status | grep -qi 'service \"freepdb1\"'" >/dev/null 2>&1; do
      if ! docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null | grep -q true; then
        echo "container stopped" >&2; docker logs "$NAME" >&2 || true; exit 1
      fi
      if (( SECONDS > deadline )); then
        echo "database did not answer within ${TIMEOUT}s" >&2; docker logs "$NAME" >&2 || true
        docker rm -f "$NAME" >/dev/null 2>&1 || true; exit 1
      fi
      sleep 3
    done
    ;;
  authorize)
    key="$(cat)"
    account="${2:-oracle}"
    printf '%s\n' "$key" | docker exec -i -u root -e ACCOUNT="$account" "$NAME" bash -c '
      home="$(getent passwd "$ACCOUNT" | cut -d: -f6)"
      mkdir -p "$home/.ssh" && cat >> "$home/.ssh/authorized_keys"
      chown -R "$ACCOUNT": "$home/.ssh" && chmod 700 "$home/.ssh" && chmod 600 "$home/.ssh/authorized_keys"'
    ;;
  host)
    echo "$HOST"
    ;;
  port)
    docker port "$NAME" 22/tcp | head -n1 | sed 's/.*://'
    ;;
  stop)
    docker rm -f "$NAME" >/dev/null 2>&1 || true
    ;;
  *)
    echo "usage: $0 start|authorize [user]|host|port|stop" >&2; exit 2
    ;;
esac
