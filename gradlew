#!/bin/sh
set -eu
root=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd -P)
exec "$root/fabric-port/gradlew" -p "$root/fabric-port" "$@"
