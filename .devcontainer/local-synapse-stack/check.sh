#!/usr/bin/env bash
# Checks, inside the local-synapse-stack devcontainer, what its README says it holds and keeps out: the tools, no
# credentials of its own, Synapse's production and staging hosts refused, and instance metadata refused.
set -uo pipefail
fail() { echo "FAIL: $*" >&2; exit 1; }

COREPACK_ENABLE_DOWNLOAD_PROMPT=0 pnpm --version >/dev/null || fail "pnpm does not run"
claude --version >/dev/null || fail "Claude Code does not run"
gh --version >/dev/null || fail "the GitHub CLI does not run"
python -c 'import synapseclient, boto3' || fail "synapseclient or boto3 is missing"
pip install --dry-run --quiet requests >/dev/null 2>&1 || fail "pip cannot install into the tools' venv"

[ -z "$(env | grep '^AWS_' | grep -v '^AWS_EC2_METADATA_DISABLED=true$')" ] || fail "AWS variables are set"
[ ! -e ~/.aws/config ] && [ ! -e ~/.aws/credentials ] || fail "an AWS configuration is present"
[ ! -e ~/.synapseConfig ] || fail "a Synapse configuration is present"

for host in repo-prod.prod.sagebase.org auth-prod.prod.sagebase.org file-prod.prod.sagebase.org \
	repo-staging.prod.sagebase.org auth-staging.prod.sagebase.org file-staging.prod.sagebase.org \
	www.synapse.org synapse.org accounts.synapse.org; do
	curl -s -o /dev/null -m 5 "https://$host/"
	[ $? -eq 7 ] || fail "$host was not refused"
done
curl -s -o /dev/null -m 5 http://169.254.169.254/latest/meta-data/
[ $? -eq 7 ] || fail "instance metadata was not refused"
sudo iptables -C DOCKER-USER -d 169.254.169.254 -j REJECT 2>/dev/null || fail "the engine's containers can reach instance metadata"
echo "OK: the tools run, no credentials, Synapse's production and staging hosts and instance metadata refused"
