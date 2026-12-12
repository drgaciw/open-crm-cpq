#!/usr/bin/env bash
# Resolve the Surefire JUnit Platform provider into the local Maven repository.
#
# dependency:go-offline and dependency:resolve-plugins do not download this
# artifact. Surefire resolves it only when tests run, from the plugin version
# (maven-surefire-plugin.version on the Spring Boot parent, not a literal in
# backend/pom.xml). The version is read from that parent POM chain.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/ci/common.sh
source "${SCRIPT_DIR}/common.sh"

# Prints maven-surefire-plugin.version. Exit 2 when a parent POM is not in the
# local repository. Exit 3 when the chain has no usable literal version.
ci_resolve_surefire_plugin_version() {
  local project_pom="$1"
  local local_repo="$2"
  python3 - "$project_pom" "$local_repo" <<'PY'
import os
import sys
import xml.etree.ElementTree as ET

PROP = "maven-surefire-plugin.version"


def local_name(tag):
    return tag.rsplit("}", 1)[-1]


def child(element, name):
    if element is None:
        return None
    for item in list(element):
        if local_name(item.tag) == name:
            return item
    return None


def text_of(element, *names):
    node = element
    for name in names:
        node = child(node, name)
        if node is None:
            return ""
    return (node.text or "").strip()


def property_value(root):
    node = child(child(root, "properties"), PROP)
    if node is None:
        return ""
    return (node.text or "").strip()


def usable(value):
    return bool(value) and not value.startswith("${")


def pom_path(repo, group_id, artifact_id, version):
    return os.path.join(
        repo,
        *group_id.split("."),
        artifact_id,
        version,
        f"{artifact_id}-{version}.pom",
    )


def load(path):
    try:
        return ET.parse(path).getroot()
    except (ET.ParseError, OSError) as exc:
        print(f"warm-surefire-provider: cannot read {path}: {exc}", file=sys.stderr)
        sys.exit(1)


project_pom, local_repo = sys.argv[1], sys.argv[2]
root = load(project_pom)
seen = set()
for _ in range(8):
    value = property_value(root)
    if usable(value):
        print(value)
        sys.exit(0)
    group_id = text_of(root, "parent", "groupId")
    artifact_id = text_of(root, "parent", "artifactId")
    version = text_of(root, "parent", "version")
    if not group_id or not artifact_id or not version or version.startswith("${"):
        sys.exit(3)
    key = (group_id, artifact_id, version)
    if key in seen:
        sys.exit(3)
    seen.add(key)
    path = pom_path(local_repo, group_id, artifact_id, version)
    if not os.path.isfile(path):
        print(f"warm-surefire-provider: parent POM not in local repository: {path}", file=sys.stderr)
        sys.exit(2)
    root = load(path)
sys.exit(3)
PY
}

ci_assert_surefire_version() {
  local version="$1"
  [[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+([.-][A-Za-z0-9]+)*$ ]]
}

# Prints the version. The exit status is the resolver's (0, 2, or 3), not inverted.
ci_read_surefire_plugin_version() {
  local project_pom="$1"
  local local_repo="$2"
  local version status
  set +e
  version="$(ci_resolve_surefire_plugin_version "$project_pom" "$local_repo")"
  status=$?
  set -e
  printf '%s\n' "$version"
  return "$status"
}

ci_warm_surefire_provider_main() {
  local repo="${HOME}/.m2/repository"
  if [[ "${MAVEN_OPTS:-}" == *maven.repo.local=* ]]; then
    echo "warm-surefire-provider: MAVEN_OPTS sets maven.repo.local; this script fills ${repo}" >&2
    exit 1
  fi

  local project_pom version status
  project_pom="$(ci_backend_dir)/pom.xml"
  set +e
  version="$(ci_read_surefire_plugin_version "$project_pom" "$repo")"
  status=$?
  set -e
  if [[ "$status" -eq 2 || "$status" -eq 3 ]]; then
    echo "warm-surefire-provider: reading maven-surefire-plugin.version with help:evaluate" >&2
    version="$(
      ci_mvn -N -B -q help:evaluate -Dexpression=maven-surefire-plugin.version -DforceStdout |
        tr -d '\r' |
        awk 'NF { line = $0 } END { print line }'
    )"
  elif [[ "$status" -ne 0 ]]; then
    exit "$status"
  fi
  if ! ci_assert_surefire_version "$version"; then
    echo "warm-surefire-provider: refusing version '${version}'" >&2
    exit 1
  fi

  local coordinate="org.apache.maven.surefire:surefire-junit-platform:${version}"
  echo "warm-surefire-provider: dependency:get ${coordinate}"
  ci_mvn -N -B dependency:get -Dartifact="${coordinate}" -Dtransitive=true

  local artifact_dir="${repo}/org/apache/maven/surefire/surefire-junit-platform/${version}"
  local pom_file="${artifact_dir}/surefire-junit-platform-${version}.pom"
  local jar_file="${artifact_dir}/surefire-junit-platform-${version}.jar"
  if [[ ! -f "$pom_file" || ! -f "$jar_file" ]]; then
    echo "warm-surefire-provider: ${coordinate} was not written to ${artifact_dir}" >&2
    exit 1
  fi
  echo "warm-surefire-provider: cached ${pom_file}"
}

if [[ "${BASH_SOURCE[0]}" == "${0}" ]]; then
  ci_warm_surefire_provider_main
fi
