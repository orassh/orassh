#!/usr/bin/env bash
# Local test environment that you log in to with the keys in your own ssh-agent.
#
#   testenv/agent.sh [start]   start the test environment (or reuse a running one), add the public keys
#                              from ssh-agent (ssh-add -L) to oracle's authorized_keys and print how to connect
#   testenv/agent.sh check     connect through the driver jar in target/ with only the ssh-agent
#                              (no key files), run a query and print the result
#   testenv/agent.sh stop      remove the container
#
# Needs Docker, a running ssh-agent with at least one key (ssh-add) and, for check, Java 16 or later
# and a built jar (./mvnw package -DskipTests).
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
testenv="$here/testenv.sh"
NAME="${ORASSH_TESTENV_NAME:-orassh-testenv}"

keys() {
  if [[ -z "${SSH_AUTH_SOCK:-}" ]]; then
    echo "SSH_AUTH_SOCK is not set: no ssh-agent to use" >&2; exit 1
  fi
  if ! ssh-add -L 2>/dev/null; then
    echo "ssh-agent has no keys: add one with ssh-add" >&2; exit 1
  fi
}

running() {
  docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null | grep -q true
}

# SYS and SYSTEM get the random password that testenv.sh hands the container.
db_password() {
  docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$NAME" | sed -n 's/^ORACLE_PASSWORD=//p'
}

url() {
  echo "jdbc:orassh://oracle@$("$testenv" host):$("$testenv" port)/FREEPDB1?ssh.strictHostKey=no"
}

case "${1:-start}" in
  start)
    pub="$(keys)"
    if running; then
      echo "Reusing the running test environment $NAME"
    else
      echo "Starting the test environment (the first time downloads about 1 GB and takes a few minutes)..."
      "$testenv" start
    fi
    # Only keys that are not already there, so a second run adds nothing.
    while IFS= read -r key; do
      [[ -n "$key" ]] || continue
      if ! docker exec -u oracle "$NAME" grep -qxF "$key" /opt/oracle/.ssh/authorized_keys 2>/dev/null; then
        printf '%s\n' "$key" | "$testenv" authorize
      fi
    done <<< "$pub"
    host="$("$testenv" host)"; port="$("$testenv" port)"
    ssh -o BatchMode=yes -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR \
      -p "$port" "oracle@$host" true
    cat <<EOF

ssh login with your ssh-agent works. Connect with:

  URL       $(url)
  User      system
  Password  $(db_password)

  or as sysdba without a password:
  URL       jdbc:orassh://oracle@$host:$port|FREE?ssh.strictHostKey=no
  User      / as sysdba

  ssh       ssh -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -p $port oracle@$host

The port changes every time the environment is started. Stop it with: testenv/agent.sh stop
EOF
    ;;
  check)
    running || { echo "the test environment is not running: start it with testenv/agent.sh" >&2; exit 1; }
    keys >/dev/null
    jar="$(ls "$here"/../target/orassh-*.jar 2>/dev/null | grep -v -e '-sources' -e 'original-' | head -n1 || true)"
    [[ -n "$jar" ]] || { echo "no jar in target/: build it with ./mvnw package -DskipTests" >&2; exit 1; }
    src="$(mktemp -d)/AgentCheck.java"
    cat > "$src" <<'EOF'
import java.sql.*;
import java.util.Properties;

public class AgentCheck {
    public static void main(String[] a) throws Exception {
        Properties p = new Properties();
        p.setProperty("user", "system");
        p.setProperty("password", a[1]);
        try (Connection c = DriverManager.getConnection(a[0], p);
             ResultSet r = c.createStatement().executeQuery(
                     "select sys_context('userenv','session_user') u, sys_context('userenv','con_name') c from dual")) {
            r.next();
            System.out.println("Logged in through ssh-agent as " + r.getString(1) + " in " + r.getString(2));
        }
    }
}
EOF
    # A home without ~/.ssh: the driver finds no key files, so only ssh-agent can log in.
    nohome="$(mktemp -d)"
    java -Duser.home="$nohome" -cp "$jar" "$src" "$(url)" "$(db_password)"
    rm -rf "$nohome" "$(dirname "$src")"
    ;;
  stop)
    "$testenv" stop
    ;;
  *)
    echo "usage: $0 [start|check|stop]" >&2; exit 2
    ;;
esac
