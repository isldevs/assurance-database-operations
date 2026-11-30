# Merge scalar overlay keys into the pinned vendor TOML.
# Preserve vendor configuration unless explicitly overridden.
# Allow only explicitly approved additional sections.

BEGIN {
    allowed_sections["keystore.tls"] = 1

    allowed_tls_keys["file_name"] = 1
    allowed_tls_keys["type"] = 1
    allowed_tls_keys["alias"] = 1
    allowed_tls_keys["password"] = 1
    allowed_tls_keys["key_password"] = 1
}

function fail(msg) {
    print "[ERROR] " msg > "/dev/stderr"
    failed = 1
    exit 1
}

function section(line, s) {
    s = line
    sub(/^[ \t]*\[/, "", s)
    sub(/\][ \t]*$/, "", s)
    return s
}

function key(line, k) {
    k = line
    sub(/^[ \t]*/, "", k)
    sub(/[ \t]*=.*/, "", k)
    return k
}

function flush(s, i, k) {
    for (i = 1; i <= count; i++) {
        k = order[i]

        if (owner[k] == s && !written[k]) {
            print replacement[k]
            written[k] = 1
        }
    }
}

# Normalize Windows CRLF line endings.
{
    sub(/\r$/, "", $0)
}

# Read overlay configuration.
FNR == NR {
    if ($0 ~ /^[ \t]*\[[^][]+\][ \t]*$/) {
        overlay = section($0)

        if (overlay_seen[overlay]++) {
            fail("Duplicate overlay section: " overlay)
        }

        overlay_sections[++section_count] = overlay
        next
    }

    if ($0 ~ /^[ \t]*[A-Za-z0-9_]+[ \t]*=/) {
        if (overlay == "") {
            fail("Overlay key outside section")
        }

        name = key($0)
        k = overlay SUBSEP name

        if (k in replacement) {
            fail("Duplicate overlay key: " overlay "." name)
        }

        if (overlay == "keystore.tls" &&
            !(name in allowed_tls_keys)) {
            fail("Unsupported TLS configuration key: " name)
        }

        replacement[k] = $0
        owner[k] = overlay
        order[++count] = k

    } else if ($0 !~ /^[ \t]*(#.*)?$/) {
        fail("Unsupported overlay syntax at line " FNR)
    }

    next
}

# Merge into the vendor configuration.
{
    if ($0 ~ /^[ \t]*\[[^][]+\][ \t]*$/) {
        flush(current)
        current = section($0)

        if (seen[current]++) {
            fail("Duplicate vendor section: " current)
        }

    } else if ($0 ~ /^[ \t]*\[\[/) {
        flush(current)
        current = ""
    }

    if ($0 ~ /^[ \t]*[A-Za-z0-9_]+[ \t]*=/) {
        name = key($0)
        k = current SUBSEP name

        if (current != "" && vendor_keys[k]++) {
            fail("Duplicate vendor key: " current "." name)
        }

        if (current == "server" && name == "node_ip") {
            node = 1
        }

        if (current == "datasource.AgentIdentity" &&
            name == "id") {
            agent = 1
        }

        if (k in replacement) {
            print replacement[k]
            written[k] = 1
            next
        }
    }

    print
}

END {
    if (failed) {
        exit 1
    }

    flush(current)

    # Preserve required vendor settings.
    if (!node || !agent) {
        fail("Required vendor settings missing")
    }

    # Append explicitly approved additional sections.
    for (i = 1; i <= section_count; i++) {
        s = overlay_sections[i]

        if (s in seen) {
            continue
        }

        if (!(s in allowed_sections)) {
            fail("Missing vendor section: " s)
        }

        # Require a complete TLS configuration.
        if (s == "keystore.tls") {
            for (name in allowed_tls_keys) {
                k = s SUBSEP name

                if (!(k in replacement)) {
                    fail("Required TLS configuration missing: " name)
                }
            }
        }

        print ""
        print "[" s "]"
        flush(s)
    }

    # Ensure all overlay keys were merged.
    for (i = 1; i <= count; i++) {
        if (!written[order[i]]) {
            fail("Unmerged overlay key: " order[i])
        }
    }

    print "[OK] WSO2 configuration merged successfully" > "/dev/stderr"
}
