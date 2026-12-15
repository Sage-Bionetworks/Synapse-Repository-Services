#!/usr/bin/env bash
# The backend container's entry point:
#   build   install integration-test and the modules it needs (no tests), and the Mockito agent the unit tests load,
#           into local/.m2; extra arguments go to Maven
#   run     serve the repo and workers WARs with cargo's Tomcat, as the integration tests do
#   it      run the integration tests against the running stack; extra arguments go to Maven (-Dit.test=...)
set -euo pipefail
cd /synapse
# local/.m2 holds what this build installs and downloads; the host's repository (/host-m2) is a read-only tail.
MVN=(mvn -B -ntp -Dmaven.repo.local=/synapse/local/.m2 -Dmaven.repo.local.tail=/host-m2
	-Dmaven.repo.local.tail.ignoreAvailability=true)
case "${1:-}" in
	build)
		shift
		# What cargo deploys and the integration tests need, without the REST docs and OpenAPI spec (javadoc), which
		# nothing here reads. With no tests run, JaCoCo would judge the jacoco.exec an earlier mvn test left in a
		# module's target/ against the module's coverage minimums, and fail the build.
		"${MVN[@]}" -q install -Dmaven.test.skip=true -Dmaven.javadoc.skip=true -Djacoco.skip=true \
			-pl integration-test -am "$@"
		# surefire's argLine (the root pom) loads Mockito's agent from local/.m2 by its path, so it must be there and not
		# only in the tail: resolved without the tail, Maven downloads it there. From /, Maven reads no project.
		mockito=$(sed -n 's:.*<mockito.version>\(.*\)</mockito.version>.*:\1:p' pom.xml)
		cd / && exec mvn -B -ntp -q -Dmaven.repo.local=/synapse/local/.m2 dependency:get -Dtransitive=false \
			-Dartifact="org.mockito:mockito-core:$mockito" ;;
	run)
		# The stack's own basic-auth secrets, which ./local/synapse writes; without them it would take the public defaults
		grep -q '<org.sagebionetworks.admin.auth.secret>' /home/synapse/.m2/settings.xml \
			|| { echo "Start the stack with ./local/synapse up, which gives it its own secrets." >&2; exit 1; }
		# The debugger's agent (compose.debug.yml) and the OpenTelemetry agent (compose.otel.yml), for Tomcat's JVM alone
		jvmargs="${SYNAPSE_LOCAL_DEBUG_JVMARGS:-} ${SYNAPSE_LOCAL_OTEL_JVMARGS:-}"
		jvmargs=${jvmargs# } && jvmargs=${jvmargs% }
		cd integration-test && exec "${MVN[@]}" cargo:run ${jvmargs:+"-Dorg.sagebionetworks.integration.jvmargs=$jvmargs"} ;;
	# failsafe's goals alone, so the tests use the running stack in place of a Tomcat of their own
	it) shift; cd integration-test && exec "${MVN[@]}" test-compile failsafe:integration-test failsafe:verify "$@" ;;
	*) echo "usage: backend.sh build|run|it" >&2; exit 2 ;;
esac
