# Build with infra/platform-database as the context, never a backup directory.
FROM node:22-bookworm-slim@sha256:bb1bfa8eeb0ecbb463fc52f1b689d147b73f53cc57ab6cf0d22eb27504e27070 AS node
FROM postgres:18.6@sha256:e3d24f6906d0760bf4da0dae872415391ededefad23fd471c47dc53b0ddf3c42
COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY catalog/ /control/catalog/
COPY tools/transfer.mjs tools/staging-roles.sql tools/inspect-staging.mjs tools/check-staging-tls.sh /control/tools/
RUN node --version && pg_dump --version && pg_restore --version
WORKDIR /control
USER postgres
ENTRYPOINT ["node", "tools/transfer.mjs"]
CMD ["inspect","/run/transfer/service.json"]
