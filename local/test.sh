#!/usr/bin/env bash
# Checks ./local/synapse's own logic without Docker, against throwaway git repositories: up's skip of a frontend build
# made of the same files, the cause up names when the backend fails to start, and the OpenTelemetry agent's download.
# The stand-ins below are called by the functions this takes from local/synapse
# shellcheck disable=SC2329,SC2034
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
cp -R "$here/compose.web.yml" "$here/compose.monorepo.yml" "$here/compose.react-client.yml" "$here/monorepo" "$work/"
cd "$work" && mkdir .state
for f in build_id build_record build_outputs up_to_date build_part die_if_startup_failed sha256 otel_agent; do
	awk "/^$f\(\) \{/,/^}/" "$here/synapse"
done > functions.sh
say() { :; }
die() { echo "$*"; exit 1; }
react_client() { [ "${react:-0}" = 1 ]; }
builds=0
run_build() {
	builds=$((builds + 1))
	[ "${FAIL:-0}" = 0 ] || return 3
	mkdir -p "$SYNAPSE_LOCAL_WEB/target" && touch "$SYNAPSE_LOCAL_WEB/target/portal-develop-SNAPSHOT.war"
}
# shellcheck disable=SC1091
. ./functions.sh
failed=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: got $2, expected $3"; failed=1; fi; }
repo() {
	git init -q "$1" && echo target/ > "$1/.gitignore" && echo a > "$1/A.java" && git -C "$1" add -A
	git -C "$1" -c user.name=test -c user.email=test@example.com -c commit.gpgsign=false -c core.hooksPath=/dev/null \
		commit -qm first
}

export SYNAPSE_LOCAL_WEB=$work/web SYNAPSE_LOCAL_MONOREPO=$work/monorepo
repo web
skip_unchanged=1
build_part web; check "up builds a frontend the first time" $builds 1
build_part web; check "up keeps a build made of the same files" $builds 1
skip_unchanged=0 build_part web; check "without the skip, as restart builds, it builds again" $builds 2
echo b > web/A.java; build_part web; check "an uncommitted change makes up build" $builds 3
echo new > web/B.java; build_part web; check "a new file makes up build" $builds 4
echo newer > web/B.java; build_part web; check "so does a change to a new file" $builds 5
mv web/B.java web/C.java; build_part web; check "so does renaming a new file" $builds 6
echo "# changed" >> compose.web.yml; build_part web; check "so does a change to how it is built" $builds 7
rm web/target/portal-develop-SNAPSHOT.war; build_part web; check "so does a missing build" $builds 8
touch -t 203001010000 web/target/portal-develop-SNAPSHOT.war; build_part web
check "so does a build that something else made since" $builds 9
echo c > web/A.java; FAIL=1 build_part web || true
check "a failed build leaves no record" "$(ls web/target/.local-synapse-build 2>/dev/null || true)" ""
build_part web; check "so up builds again" $builds 11
repo monorepo; react=1
build_part web; build_part web; check "with the React client, the web client is kept when nothing changed" $builds 12
echo b > monorepo/A.java; build_part web; check "and built again when the monorepo changes" $builds 13
react=0
mkdir -p plain/target && touch plain/target/portal-develop-SNAPSHOT.war
SYNAPSE_LOCAL_WEB=$work/plain; build_part web; build_part web; check "a checkout outside git is always built" $builds 15

startup() { (die_if_startup_failed) || true; }
echo 'INFO started' > .state/backend.log
check "a started backend passes" "$(startup)" ""
printf 'INFO started\nUnknown column x\n' > .state/backend.log
check "a started backend that logs a column error passes" "$(startup)" ""
printf 'startup failed due to previous errors\nCaused by: java.sql.SQLSyntaxErrorException: Unknown column\n' > .state/backend.log
check "a missing column says down, then up" "$(startup | tail -1)" "The stack's database has a table without a column this checkout uses: ./local/synapse down, then up."
printf 'startup failed due to previous errors\nCaused by: java.lang.IllegalStateException: boom\n' > .state/backend.log
check "another failure shows its cause" "$(startup | head -1)" "Caused by: java.lang.IllegalStateException: boom"
check "and does not say down, then up" "$(startup | tail -1)" "A web application failed to start; see ./local/synapse logs."

downloads=0
curl() { downloads=$((downloads + 1)); echo "$agent" > "$3"; }
printf 'good\n' > good && OTEL_AGENT_SHA256=$(sha256 good) OTEL_AGENT_VERSION=1
agent=bad; (otel_agent) >/dev/null || true
check "an agent whose download fails its checksum is not kept" "$(ls .cache/otel)" ""
agent=good; otel_agent; otel_agent; check "the agent is downloaded once" $downloads 1
echo changed > .cache/otel/opentelemetry-javaagent.jar; otel_agent
check "a kept agent that no longer matches its checksum is downloaded again" $downloads 2
exit $failed
