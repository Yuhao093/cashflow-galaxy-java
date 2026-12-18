#!/usr/bin/env bash
set -e

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DIST_DIR="$ROOT_DIR/dist"
OUT_DIR="$ROOT_DIR/release"
STAMP="$(date +%Y%m%d-%H%M%S)"
PKG_NAME="cashflow-galaxy-frontend-$STAMP.tar.gz"

cd "$ROOT_DIR"
npm run build

mkdir -p "$OUT_DIR"
tar -czf "$OUT_DIR/$PKG_NAME" -C "$DIST_DIR" .

echo "Frontend package created: $OUT_DIR/$PKG_NAME"
