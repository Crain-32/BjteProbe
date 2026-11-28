#!/usr/bin/env bash
# Compares two worktrees' performance: runs the harness on each, alternating (before, after, before, after, ...) so
# machine drift can't pass for a difference, then prints the cell-by-cell deltas (PerfDelta).
#
#   spring/src/perfAudit/compare-trees.sh BEFORE_TREE AFTER_TREE [options] [-- harness args]
#
#   --rounds=N      runs per tree (default 3)
#   --out=DIR       where the runs and deltas go (default /tmp/perf-compare-<time>)
#   --main=CLASS    the harness entry point (default dev.crain.bjteprobe.perfaudit.PerfAudit; FeatureShapes,
#                   QueryFiles and ColdStart print tables PerfDelta reads too)
#   --delta=ARGS    extra PerfDelta options, comma-free and space-separated in one word, e.g. --delta=--all
#   --fixtures-from=TREE  both trees read TREE's fixtures (its built manifests: run the harness there once first), so
#                   a change to the fixtures can be compared engine against engine on the same input
#   --corpus=DIR    both trees also measure an external corpus (-PperfAudit.corpus: a directory of .classpath files)
#   after --, the harness's own arguments (default for PerfAudit: every section but the profiles,
#                   --sections=env,cold,scan,queries,synthetic,memo; for any other --main, none, so its own defaults apply)
#
# Both trees need the harness (spring/src/perfAudit) and the same entry point; PerfDelta runs from AFTER_TREE.
# Linux only: it reads /proc for the machine's load and memory. A full PerfAudit run takes several minutes per round.
set -euo pipefail
if [[ $# -lt 2 ]]; then
    sed -n '2,19p' "$0" | sed 's/^# \{0,1\}//'
    exit 2
fi
before=$(cd "$1" && pwd)
after=$(cd "$2" && pwd)
shift 2
rounds=3
out=/tmp/perf-compare-$(date -u +%Y%m%d-%H%M%S)
main=dev.crain.bjteprobe.perfaudit.PerfAudit
delta=""
fixtures=()
args=""
explicit=false
while [[ $# -gt 0 ]]; do
    case "$1" in
        --rounds=*) rounds=${1#*=} ;;
        --out=*) out=${1#*=} ;;
        --main=*) main=${1#*=} ;;
        --delta=*) delta=${1#*=} ;;
        --fixtures-from=*) fixtures+=("-PperfAudit.fixtures=$(cd "${1#*=}" && pwd)") ;;
        --corpus=*) fixtures+=("-PperfAudit.corpus=$(cd "${1#*=}" && pwd)") ;;
        --) shift; args="$*"; explicit=true; break ;;
        *) echo "unknown option $1" >&2; exit 2 ;;
    esac
    shift
done
if [[ $explicit == false && $main == dev.crain.bjteprobe.perfaudit.PerfAudit ]]; then
    # PerfAudit's sections; another entry point would read them as its own options.
    args="--sections=env,cold,scan,queries,synthetic,memo"
fi
mkdir -p "$out"
log() { echo "$(date -u +%FT%TZ) $*" | tee -a "$out/runs.log"; }
machine() { echo "load $(cut -d' ' -f1-3 /proc/loadavg), mem available $(awk '/MemAvailable/ {print int($2/1024)}' /proc/meminfo) MiB"; }

log "before $before ($(git -C "$before" rev-parse --short HEAD)), after $after ($(git -C "$after" rev-parse --short HEAD))"
log "main $main, args: $args, rounds $rounds, ${fixtures[*]:-own fixtures}; nproc $(nproc), $(machine)"
# Compile both first, so no run pays for a build, and stop daemons a previous run left.
for tree in "$before" "$after"; do
    (cd "$tree" && ./gradlew -q --stop >/dev/null 2>&1 || true; ./gradlew -q :spring:perfAuditClasses)
done
befores=()
afters=()
for round in $(seq 1 "$rounds"); do
    for side in before after; do
        tree=$before
        [[ $side == after ]] && tree=$after
        file="$out/$side-$round.md"
        log "round $round, $side: start ($(machine))"
        start=$(date +%s)
        (cd "$tree" && ./gradlew -q :spring:perfAudit "-PperfAudit.main=$main" "-PperfAudit.args=$args" ${fixtures[@]+"${fixtures[@]}"}) > "$file"
        log "round $round, $side: done in $(( $(date +%s) - start )) s -> $file"
        if [[ $side == before ]]; then befores+=("$file"); else afters+=("$file"); fi
    done
done
b=$(IFS=,; echo "${befores[*]}")
a=$(IFS=,; echo "${afters[*]}")
(cd "$after" && ./gradlew -q :spring:perfAudit -PperfAudit.main=dev.crain.bjteprobe.perfaudit.PerfDelta \
    "-PperfAudit.args=--before=$b --after=$a $delta") | tee "$out/deltas.md"
log "deltas: $out/deltas.md"
