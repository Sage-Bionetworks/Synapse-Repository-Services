#!/bin/sh
# Runs on the host before the container is created. The folder that holds this checkout is mounted into the container
# at its own path, so it must be a folder of checkouts: the home directory would expose its credentials, and a system
# folder would hide the image's own files.
parent=$(cd .. && pwd -P)
home=$(cd "$HOME" 2>/dev/null && pwd -P)
case "$parent" in
	"$home" | / | /home | /root | /opt | /usr | /usr/local | /tmp | /var)
		echo "The local-synapse-stack devcontainer mounts the folder that holds this checkout, $parent, into the container." >&2
		echo "Move the checkout into a folder of its own, such as ~/src, and open it from there." >&2
		exit 1
		;;
esac
