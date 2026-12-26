# Local fixture only. Its final filesystem does not include the asset source image's layers.
ARG NODE_SOURCE=loomai-platform-backend:handover-buildcheck
ARG WORKER_SOURCE=loomai-host-lab-worker:latest
FROM ${NODE_SOURCE} AS node
FROM ${WORKER_SOURCE}
COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY infra/self-hosted/ /opt/loomai/
COPY infra/self-hosted/lab/server-entrypoint.sh /usr/local/sbin/worker-entrypoint
RUN chmod 755 /usr/local/sbin/worker-entrypoint
ENV LOOMAI_ISOLATED_LAB=true DOCKER_DRIVER=overlay2
