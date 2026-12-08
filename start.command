#!/bin/bash
cd "$(dirname "$0")"
if [ -x "./coloros-globalizer" ]; then
  exec ./coloros-globalizer "$@"
elif [ -x "./rust/target/release/coloros-globalizer" ]; then
  exec ./rust/target/release/coloros-globalizer "$@"
else
  exec python3 server.py "$@"
fi
