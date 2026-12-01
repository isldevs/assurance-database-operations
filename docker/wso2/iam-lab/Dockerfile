FROM dbops-wso2:7.3.0-config-v2

LABEL org.opencontainers.image.title="DBOPS IAM Lifecycle Lab" \
      org.opencontainers.image.description="Isolated WSO2 account lifecycle verification" \
      org.opencontainers.image.version="7.3.0-lab-v1"

USER root

COPY config/merge-deployment.awk /tmp/iam-lab/merge-deployment.awk
COPY iam-lab/config/deployment.toml /tmp/iam-lab/deployment.toml

RUN set -eu; \
    config="${WSO2_HOME}/repository/conf/deployment.toml"; \
    awk -f /tmp/iam-lab/merge-deployment.awk \
        /tmp/iam-lab/deployment.toml \
        "$config" > /tmp/iam-lab/merged.toml; \
    install -o 802 -g 802 -m 0644 \
        /tmp/iam-lab/merged.toml "$config"; \
    rm -rf /tmp/iam-lab

USER 802:802

EXPOSE 9444
