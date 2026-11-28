
#!/bin/sh

set -eu

VERSION="42.7.15"
FINGERPRINT="86C0144909739E0EE3D1B545305F296EAC47556B"

DRIVER="/artifacts/drivers/postgresql-${VERSION}.jar"
SIGNATURE="${DRIVER}.asc"
PUBLIC_KEY="/artifacts/keys/pgjdbc-release-key.asc"

info() {
    printf '[INFO] %s\n' "$1" >&2
}

success() {
    printf '[OK] %s\n' "$1" >&2
}

fail() {
    printf '[ERROR] %s\n' "$1" >&2
    exit 1
}

run_gpg() {
    gpg \
        --no-options \
        --homedir "${GNUPGHOME}" \
        --batch \
        --no-tty \
        --no-auto-key-retrieve \
        "$@"
}

# Validate required artifacts

for artifact in "$DRIVER" "$SIGNATURE" "$PUBLIC_KEY"; do
    [ -f "$artifact" ] || fail "Artifact not found: $artifact"
    [ -s "$artifact" ] || fail "Artifact is empty: $artifact"
done

success "Required artifacts validated"

# Inspect publisher public key

info "Inspecting publisher public key"

KEY_RECORDS="$(run_gpg \
    --with-colons \
    --fingerprint \
    --show-keys "$PUBLIC_KEY")" \
    || fail "Unable to inspect publisher public key"

PRIMARY_KEY_COUNT="$(printf '%s\n' "$KEY_RECORDS" |
    awk -F: '$1 == "pub" { count++ } END { print count+0 }')"

[ "$PRIMARY_KEY_COUNT" -eq 1 ] \
    || fail "Expected exactly one primary public key"

ACTUAL_FINGERPRINT="$(printf '%s\n' "$KEY_RECORDS" |
    awk -F: '$1 == "fpr" { print $10; exit }')"

[ "$ACTUAL_FINGERPRINT" = "$FINGERPRINT" ] \
    || fail "Publisher fingerprint mismatch"

success "Publisher fingerprint verified"
info "Fingerprint: $ACTUAL_FINGERPRINT"

# Import verified public key

info "Importing publisher public key"

run_gpg --import "$PUBLIC_KEY" \
    || fail "Unable to import publisher public key"

success "Publisher public key imported"

# Verify PGP signature

info "Verifying PostgreSQL JDBC signature"

SIGNATURE_STATUS="$(run_gpg \
    --status-fd 1 \
    --verify "$SIGNATURE" "$DRIVER")" \
    || fail "PGP signature verification failed"

if printf '%s\n' "$SIGNATURE_STATUS" |
    grep -Eq '^\[GNUPG:\] (BADSIG|ERRSIG|EXPSIG|EXPKEYSIG|REVKEYSIG|KEYREVOKED|KEYEXPIRED|SIGEXPIRED|NO_PUBKEY)( |$)'
then
    fail "Invalid, expired or revoked signature"
fi

VALID_SIGNATURE_COUNT="$(printf '%s\n' "$SIGNATURE_STATUS" |
    awk '$1 == "[GNUPG:]" && $2 == "VALIDSIG" {
        count++
    } END {
        print count+0
    }')"

[ "$VALID_SIGNATURE_COUNT" -eq 1 ] \
    || fail "Expected exactly one valid signature"

if ! printf '%s\n' "$SIGNATURE_STATUS" |
    awk -v expected="$FINGERPRINT" '
        $1 == "[GNUPG:]" && $2 == "VALIDSIG" {
            if ($3 == expected || $NF == expected) {
                matched = 1
            }
        }
        END {
            exit matched ? 0 : 1
        }
    '
then
    fail "Unexpected signature signer"
fi

success "PGP signature verified"

# Calculate SHA-256 checksum

HASH="$(sha256sum "$DRIVER" | awk '{print $1}')"

printf '%s\n' "$HASH" |
    grep -Eq '^[a-f0-9]{64}$' \
    || fail "Invalid SHA-256 checksum"

success "SHA-256 calculated"

# Machine-readable result for PowerShell

printf 'VERIFIED_SHA256=%s\n' "$HASH"
