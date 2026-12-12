#!/usr/bin/env bash
# The backend container's entry point:
#   build   install the checkout's modules (no tests) into local/.m2; extra arguments go to Maven
#   run     serve the repo and workers WARs with cargo's Tomcat, as the integration tests do
#   it      run the integration tests against the running stack; extra arguments go to Maven (-Dit.test=...)
set -euo pipefail
cd /synapse
# local/.m2 holds what this build installs and downloads; the host's repository (/host-m2) is a read-only tail.
MVN=(mvn -B -ntp -Dmaven.repo.local=/synapse/local/.m2 -Dmaven.repo.local.tail=/host-m2
	-Dmaven.repo.local.tail.ignoreAvailability=true)
case "${1:-}" in
	build) shift; exec "${MVN[@]}" -q install -Dmaven.test.skip=true "$@" ;;
	run) cd integration-test && exec "${MVN[@]}" cargo:run ;;
	# failsafe's goals alone, so the tests use the running stack in place of a Tomcat of their own
	it) shift; cd integration-test && exec "${MVN[@]}" test-compile failsafe:integration-test failsafe:verify "$@" ;;
	*) echo "usage: backend.sh build|run|it" >&2; exit 2 ;;
esac
