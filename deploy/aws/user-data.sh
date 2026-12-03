#!/bin/bash
# EC2 bootstrap for the Audit Checks Simulator demo (Amazon Linux 2023, x86_64).
# Runs once at first boot. Progress lines prefixed AUDITSIM are written to the serial console
# (readable with: aws ec2 get-console-output --instance-id <id> --latest).
set -euxo pipefail
log() { echo "AUDITSIM $*" | tee /dev/console; }

# Public domain for HTTPS (empty = plain HTTP on port 80). Its A record must point to this instance's IP.
DOMAIN=""
# Optional older name kept working over plain HTTP (e.g. the sslip.io name already shared with reviewers).
ALT_HOST=""

log "1/6 installing docker + git"
dnf install -y docker git
systemctl enable --now docker

log "2/6 installing docker compose + buildx plugins"
mkdir -p /usr/local/lib/docker/cli-plugins
curl -fsSL https://github.com/docker/compose/releases/download/v2.29.7/docker-compose-linux-x86_64 \
  -o /usr/local/lib/docker/cli-plugins/docker-compose
curl -fsSL https://github.com/docker/buildx/releases/download/v0.17.1/buildx-v0.17.1.linux-amd64 \
  -o /usr/local/lib/docker/cli-plugins/docker-buildx
chmod +x /usr/local/lib/docker/cli-plugins/docker-compose /usr/local/lib/docker/cli-plugins/docker-buildx

log "3/6 cloning repository"
git clone https://github.com/michabun123/audit-simulator.git /opt/audit-simulator
cd /opt/audit-simulator

log "4/6 starting postgres, mongo (Atlas Local) and ollama"
docker compose --profile ollama up -d postgres mongo ollama
until docker exec audit-sim-ollama ollama list >/dev/null 2>&1; do sleep 5; done

log "5/6 pulling local models (no model downloads at app runtime)"
docker exec audit-sim-ollama ollama pull qwen2.5:3b
docker exec audit-sim-ollama ollama pull nomic-embed-text

log "6/6 building and starting backend + frontend (public demo mode)"
# Backend talks to the in-compose Ollama; public mode disables the data generator and caps the AI budget per run.
export OLLAMA_BASE_URL=http://audit-sim-ollama:11434 PUBLIC_DEMO=true
if [ -n "$DOMAIN" ]; then
  # HTTPS: Caddy owns 80/443 and gets a Let's Encrypt certificate; the nginx UI port stays internal (not in the SG).
  export DOMAIN ALT_HOST FRONTEND_PORT=8099
  docker compose --profile https up -d --build backend frontend caddy
else
  export FRONTEND_PORT=80
  docker compose up -d --build backend frontend
fi
# Persist the settings so a manual "docker compose up" later keeps the same mode.
printf 'OLLAMA_BASE_URL=%s\nPUBLIC_DEMO=true\nFRONTEND_PORT=%s\nDOMAIN=%s\nALT_HOST=%s\n' "$OLLAMA_BASE_URL" "$FRONTEND_PORT" "$DOMAIN" "$ALT_HOST" \
  > /opt/audit-simulator/.env

until curl -sf http://localhost:8098/actuator/health/readiness >/dev/null; do sleep 10; done
log "READY — ${DOMAIN:+https://$DOMAIN}${DOMAIN:-UI on port 80}"
