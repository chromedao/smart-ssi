#!/bin/bash
# Checks the Chrome's balance and feelings, without the app or a simulator.
set -e
cd "$(dirname "$0")/.."
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
swiftc -O -parse-as-library SmartSSI/Chrome/Nerves.swift SmartSSI/Chrome/Voice.swift Tests/check-nerves.swift -o "$out/nerves"
"$out/nerves"
