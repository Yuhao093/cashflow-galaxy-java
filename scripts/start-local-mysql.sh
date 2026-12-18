#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="$HOME/.cashflow-mysql/java.env"

if [ ! -f "$ENV_FILE" ]; then
  echo "Missing local MySQL environment file: $ENV_FILE" >&2
  exit 1
fi

# shellcheck source=/dev/null
source "$ENV_FILE"
if [[ -x "${CASHFLOW_REDIS_HOME:-$HOME/.cashflow-redis}/bin/redis-server" ]]; then
  bash "$ROOT_DIR/scripts/start-demo-redis.sh"
  export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-mysql,redis}"
else
  export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-mysql}"
fi
export SPRING_FLYWAY_ENABLED="${SPRING_FLYWAY_ENABLED:-false}"
export CASHFLOW_SEED_DEMO_DATA="${CASHFLOW_SEED_DEMO_DATA:-false}"
"$HOME/.cashflow-mysql/start.sh"

cd "$ROOT_DIR"
if [ "${1:-}" = "--jar" ] && [ -f target/cashflow-galaxy-java-1.0.0.jar ]; then
  exec java -jar target/cashflow-galaxy-java-1.0.0.jar
fi

exec ./mvnw spring-boot:run
