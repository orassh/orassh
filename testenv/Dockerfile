FROM gvenzl/oracle-free:23-slim-faststart
USER root
RUN microdnf -y install openssh-server \
 && microdnf clean all \
 && ssh-keygen -A \
 && mkdir -p /run/sshd /opt/oracle/.ssh
# Non-interactive ssh sessions do not inherit the container environment.
RUN printf 'export ORACLE_HOME=%s\nexport ORACLE_SID=FREE\nexport NLS_LANG=.AL32UTF8\nexport PATH=$ORACLE_HOME/bin:$PATH\n' "$ORACLE_HOME" >> /opt/oracle/.bashrc \
 && cp /opt/oracle/.bashrc /opt/oracle/.bash_profile \
 && chown -R oracle: /opt/oracle/.bashrc /opt/oracle/.bash_profile /opt/oracle/.ssh \
 && chmod 700 /opt/oracle/.ssh \
 && sed -i '/^UsePAM/d;/^PasswordAuthentication/d' /etc/ssh/sshd_config \
 && printf '\nPasswordAuthentication no\nPubkeyAuthentication yes\nUsePAM no\n' >> /etc/ssh/sshd_config
COPY entrypoint.sh /entrypoint.sh
RUN chmod +x /entrypoint.sh
EXPOSE 22
ENTRYPOINT ["/entrypoint.sh"]
