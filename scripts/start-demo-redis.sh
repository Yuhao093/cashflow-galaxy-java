#!/usr/bin/env bash
# Loopback, cache-only Redis. No system service, no persistence, no sudo.
set -euo pipefail
home="${CASHFLOW_REDIS_HOME:-$HOME/.cashflow-redis}"
port="${CASHFLOW_DEMO_REDIS_PORT:-36379}"
server="$home/bin/redis-server"
cli="$home/bin/redis-cli"
[[ -x "$server" && -x "$cli" ]] || { printf '%s\n' 'Install Redis server and CLI under CASHFLOW_REDIS_HOME/bin, or use docker compose up -d redis.' >&2; exit 1; }
mkdir -p "$home/run"
if [[ -r "$home/run/redis.pid" ]] && kill -0 "$(<"$home/run/redis.pid")" 2>/dev/null && [[ "$("$cli" -h 127.0.0.1 -p "$port" ping 2>/dev/null)" == PONG ]]; then exit 0; fi
if "$cli" -h 127.0.0.1 -p "$port" ping >/dev/null 2>&1; then printf '%s\n' 'Redis port already in use by another instance.' >&2; exit 1; fi
"$server" --bind 127.0.0.1 --protected-mode yes --port "$port" --daemonize yes --save '' --appendonly no --dir "$home/run" --pidfile "$home/run/redis.pid" --logfile "$home/run/redis.log"
for i in {1..25}; do if [[ "$("$cli" -h 127.0.0.1 -p "$port" ping 2>/dev/null)" == PONG ]]; then exit 0; fi; sleep .2; done
printf '%s\n' 'Redis did not become ready.' >&2; exit 1
