# Merge simple scalar overlay keys into the pinned vendor TOML.
# Preserve vendor sections, comments and settings not explicitly overridden.
function fail(msg) { print msg > "/dev/stderr"; failed=1; exit 1 }
function section(line, s) { s=line; sub(/^[ \t]*\[/,"",s); sub(/\][ \t]*$/,"",s); return s }
function key(line, k) { k=line; sub(/^[ \t]*/,"",k); sub(/[ \t]*=.*/,"",k); return k }
function flush( i,k) {
    for(i=1;i<=count;i++) {
        k=order[i]
        if(owner[k]==current && !written[k]) { print replacement[k]; written[k]=1 }
    }
}
{ sub(/\r$/, "", $0) }
FNR==NR {
    if ($0 ~ /^[ \t]*\[[^]]+\][ \t]*$/) { overlay=section($0); next }
    if ($0 ~ /^[ \t]*[A-Za-z0-9_]+[ \t]*=/) {
        if(overlay=="") fail("Overlay key outside section")
        k=overlay SUBSEP key($0)
        if(k in replacement) fail("Duplicate overlay key")
        replacement[k]=$0; owner[k]=overlay; order[++count]=k
    } else if ($0 !~ /^[ \t]*(#.*)?$/) fail("Unsupported overlay syntax at line " FNR)
    next
}
{
    if ($0 ~ /^[ \t]*\[[^]]+\][ \t]*$/) {
        flush(); current=section($0)
        if(seen[current]++) fail("Duplicate vendor section: " current)
    } else if ($0 ~ /^[ \t]*\[\[/) { flush(); current="" }
    if ($0 ~ /^[ \t]*[A-Za-z0-9_]+[ \t]*=/) {
        k=current SUBSEP key($0)
        if(k in replacement) {
            if(written[k]++) fail("Duplicate vendor key")
            print replacement[k]; next
        }
        if(current=="server" && key($0)=="node_ip") node=1
        if(current=="datasource.AgentIdentity" && key($0)=="id") agent=1
    }
    print
}
END {
    if(failed) exit 1
    flush()
    for(i=1;i<=count;i++) if(!written[order[i]]) fail("Missing vendor section: " owner[order[i]])
    if(!node || !agent) fail("Required vendor settings missing")
}
