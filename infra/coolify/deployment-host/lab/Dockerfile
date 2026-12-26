FROM docker:27.5.1-dind@sha256:aa3df78ecf320f5fafdce71c659f1629e96e9de0968305fe1de670e0ca9176ce AS engine
FROM ubuntu:24.04@sha256:562111b88caa79c71391c0c4d3c2114a7d5c35915c20561fd893cb1e07929e6b

ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends \
    acl bash ca-certificates curl git iproute2 iptables jq openssh-server \
    openssl procps python3 sudo tini util-linux xz-utils \
    && rm -rf /var/lib/apt/lists/* \
    && rm -f /etc/ssh/ssh_host_* \
    && groupadd -f docker \
    && useradd -m -s /bin/bash -G sudo,docker loomops \
    && passwd -d loomops \
    && install -d -m 755 /run/sshd /data/coolify /var/lib/loomai-host
COPY --from=engine /usr/local/bin/ /usr/local/bin/
COPY --from=engine /usr/local/libexec/docker/cli-plugins/ /usr/local/libexec/docker/cli-plugins/
COPY lab/worker-entrypoint.sh /usr/local/sbin/worker-entrypoint
COPY host_baseline.py /usr/local/lib/loomai/host_baseline.py
RUN chmod 755 /usr/local/sbin/worker-entrypoint
ENTRYPOINT ["/usr/bin/tini", "--", "/usr/local/sbin/worker-entrypoint"]
