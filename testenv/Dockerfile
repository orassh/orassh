FROM gvenzl/oracle-free:23-slim-faststart
USER root
RUN microdnf -y install openssh-server \
 && microdnf clean all \
 && ssh-keygen -A \
 && mkdir -p /run/sshd /opt/oracle/.ssh
# Like a real server: ssh sessions get no ORACLE_HOME and no sqlplus in PATH, so sqlplus is only
# found through oraenv (/usr/local/bin/oraenv, SID FREE in /etc/oratab, both from the base image).
# NLS_LANG is set so that the output is UTF-8.
RUN printf 'export NLS_LANG=.AL32UTF8\n' >> /opt/oracle/.bashrc \
 && cp /opt/oracle/.bashrc /opt/oracle/.bash_profile \
 && grep -q '^FREE:' /etc/oratab \
 && test -x /usr/local/bin/oraenv \
 && chown -R oracle: /opt/oracle/.bashrc /opt/oracle/.bash_profile /opt/oracle/.ssh \
 && chmod 700 /opt/oracle/.ssh \
 && sed -i '/^UsePAM/d;/^PasswordAuthentication/d' /etc/ssh/sshd_config \
 && printf '\nPasswordAuthentication no\nPubkeyAuthentication yes\nUsePAM no\n' >> /etc/ssh/sshd_config
# Accounts for the sudo tests: ordinary users that are not in dba. orassh_sudo may become oracle with a
# password, orassh_nopw without one, orassh_nosudo not at all. The tests set their passwords (which also
# unlocks the accounts for sshd) and authorize their keys.
RUN for u in orassh_sudo orassh_nopw orassh_nosudo; do useradd -m "$u"; done \
 && printf 'orassh_sudo ALL=(oracle) ALL\norassh_nopw ALL=(oracle) NOPASSWD: ALL\n' > /etc/sudoers.d/orassh \
 && chmod 440 /etc/sudoers.d/orassh \
 && visudo -c
COPY entrypoint.sh /entrypoint.sh
RUN chmod +x /entrypoint.sh
EXPOSE 22
ENTRYPOINT ["/entrypoint.sh"]
