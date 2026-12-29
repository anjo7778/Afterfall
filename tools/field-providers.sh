#!/usr/bin/env bash
# Install both isolated profiles from the shared verified index.
set -euo pipefail
python3 tools/performance.py install
