#!/bin/bash
# Checks the show of the Ring and the way it turns in the hand, without the app or a simulator.
set -e
cd "$(dirname "$0")/.."
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
swiftc -O -parse-as-library SmartSSI/Chrome/RingShow.swift Tests/check-ring.swift -o "$out/ring"
"$out/ring"
