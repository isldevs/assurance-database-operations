#!/bin/sh

(
    set -eu

    INIT_DIRECTORY="/opt/wso2/database/init"

    printf '\n[INFO] Starting WSO2 database initialization\n'

    for script in \
        01-create-databases.sh \
        02-initialize-schemas.sh \
        03-configure-permissions.sh \
        04-verify-initialization.sh
    do
        if [ ! -f "$INIT_DIRECTORY/$script" ]; then
            printf '[ERROR] Missing initialization script: %s\n' \
                "$script" >&2
            exit 1
        fi

        printf '\n[INFO] Executing %s\n' "$script"

        /bin/sh "$INIT_DIRECTORY/$script"

        printf '[OK] Completed %s\n' "$script"
    done

    printf '\n[OK] WSO2 database initialization completed\n'
)
