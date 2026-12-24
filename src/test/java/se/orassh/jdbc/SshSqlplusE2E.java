package se.orassh.jdbc;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Logs in over SSH with a per-run key and runs a query in sqlplus. */
class SshSqlplusE2E {

    @Test
    void selectOneFromDual() throws Exception {
        TestEnvironment env = TestEnvironment.get();

        JSch jsch = new JSch();
        jsch.addIdentity("test", env.privateKey, null, null);
        Session session = jsch.getSession(env.user, env.sshHost, env.sshPort);
        session.setConfig("StrictHostKeyChecking", "no"); // throw-away container, new host key every run
        session.connect(30_000);
        try {
            ChannelExec channel = (ChannelExec) session.openChannel("exec");
            // The ssh session has neither ORACLE_HOME nor sqlplus in PATH, like on a real server.
            channel.setCommand("export ORACLE_HOME=" + env.oracleHome + " ORACLE_SID=" + env.sid + "; $ORACLE_HOME/bin/sqlplus -s -L / as sysdba");
            channel.setInputStream(new java.io.ByteArrayInputStream(
                    "set heading off feedback off pagesize 0\nselect 1 from dual;\nexit\n"
                            .getBytes(StandardCharsets.UTF_8)));
            InputStream in = channel.getInputStream();
            channel.connect(30_000);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            channel.disconnect();
            assertEquals("1", out.toString("UTF-8").trim());
        } finally {
            session.disconnect();
        }
    }
}
