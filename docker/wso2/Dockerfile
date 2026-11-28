
# syntax=docker/dockerfile:1

FROM wso2/wso2is:7.3.0@sha256:d9ffe26f8a87d479b0987e9e22df8f8214407fd0138d78ba6f2dd8c0f75fbfc6

LABEL org.opencontainers.image.title="Assurance Identity Server" \
      org.opencontainers.image.description="Identity Server for Assurance Database Operations" \
      org.opencontainers.image.vendor="Assurance" \
      org.opencontainers.image.version="7.3.0"

ENV WSO2_HOME=/home/wso2carbon/wso2is-7.3.0

USER root

# Verify and install PostgreSQL JDBC driver.
# Build artifacts are mounted temporarily and are not copied
# into intermediate image layers.

RUN --mount=type=bind,source=drivers,target=/tmp/jdbc,readonly \
    set -eu; \
    cd /tmp/jdbc; \
    sha256sum -c postgresql-42.7.15.jar.sha256; \
    printf '%s  %s\n' \
        '9776fca62dfc84f312d5c1aff9791f6f3cf56d518a8eca4a3a8dca7a95ef8881' \
        'postgresql-42.7.15.jar' | sha256sum -c -; \
    test -d "${WSO2_HOME}/repository/components/lib"; \
    existing_drivers="$(find "${WSO2_HOME}" -type f -iname '*postgresql*.jar')"; \
    if [ -n "${existing_drivers}" ]; then \
        printf '[ERROR] Existing PostgreSQL JDBC driver detected:\n%s\n' "${existing_drivers}" >&2; \
        exit 1; \
    fi; \
    install -o 0 -g 0 -m 0444 \
        postgresql-42.7.15.jar \
        "${WSO2_HOME}/repository/components/lib/postgresql-42.7.15.jar"; \
    printf '[OK] PostgreSQL JDBC driver installed successfully\n'

# Merge the overlay into the original vendor configuration at build time.
# Environment references remain literal; no credentials enter image layers.
COPY config/deployment.toml config/merge-deployment.awk /tmp/dbops-config/
RUN set -eu; \
    config="${WSO2_HOME}/repository/conf/deployment.toml"; \
    awk -f /tmp/dbops-config/merge-deployment.awk /tmp/dbops-config/deployment.toml "$config" > /tmp/dbops-config/merged.toml; \
    install -o 802 -g 802 -m 0644 /tmp/dbops-config/merged.toml "$config"; \
    rm -rf /tmp/dbops-config

# Restore the official WSO2 runtime identity.

USER 802:802

EXPOSE 9443
