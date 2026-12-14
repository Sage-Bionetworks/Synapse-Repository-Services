#!/usr/bin/env bash
# Starts the container's own Docker engine, which ./local/synapse runs the stack on, and waits until it answers.
set -euo pipefail

if ! docker info >/dev/null 2>&1; then
	# On cgroup v2 the engine can only start containers once this container's own processes leave the root cgroup
	# (the same step as the official docker:dind image's entrypoint)
	if [ -f /sys/fs/cgroup/cgroup.controllers ]; then
		sudo sh -c 'mkdir -p /sys/fs/cgroup/init \
			&& xargs -rn1 < /sys/fs/cgroup/cgroup.procs > /sys/fs/cgroup/init/cgroup.procs || :
			sed -e "s/ / +/g" -e "s/^/+/" < /sys/fs/cgroup/cgroup.controllers > /sys/fs/cgroup/cgroup.subtree_control'
	fi
	sudo sh -c 'nohup dockerd > /var/log/dockerd.log 2>&1 &'
	for _ in $(seq 1 60); do
		docker info >/dev/null 2>&1 && break
		sleep 1
	done
fi
docker info --format 'Docker {{.ServerVersion}}: {{.NCPU}} CPUs, {{.MemTotal}} bytes of memory' \
	|| { sudo tail -20 /var/log/dockerd.log; exit 1; }
