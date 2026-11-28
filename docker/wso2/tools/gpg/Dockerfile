FROM debian:bookworm-slim

LABEL org.opencontainers.image.title="DBOps GPG Utility" \
      org.opencontainers.image.description="Isolated artifact signature verification utility" \
      org.opencontainers.image.version="1.0.0"

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        gnupg \
        ca-certificates \
    && rm -rf /var/lib/apt/lists/*

ENV GNUPGHOME=/tmp/gnupg

RUN mkdir -p "${GNUPGHOME}" \
    && chown 10001:10001 "${GNUPGHOME}" \
    && chmod 0700 "${GNUPGHOME}"

COPY --chmod=0555 verify.sh /usr/local/bin/verify-jdbc

USER 10001:10001

WORKDIR /tmp

ENTRYPOINT ["/usr/local/bin/verify-jdbc"]
