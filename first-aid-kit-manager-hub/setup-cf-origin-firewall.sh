#!/usr/bin/env bash
#
# setup-cf-origin-firewall.sh — installs cf-origin-firewall.sh on the server and
# applies it.
#
# Run by the Deploy workflow on every deployment, next to setup-swap.sh, so a
# change to the rules or to cloudflare-v4.txt reaches the server with the next
# deploy. Safe to run again.
#
# Installs:  /usr/local/sbin/cf-origin-firewall.sh,
#            /etc/systemd/system/cf-origin-firewall.service (enabled),
#            /etc/cf-origin-firewall/cloudflare-v4.txt.
#
# Usage: sudo bash setup-cf-origin-firewall.sh <dir with the three files>

set -euo pipefail

SRC="${1:?usage: setup-cf-origin-firewall.sh <dir>}"
RANGES_DIR="/etc/cf-origin-firewall"

if [[ "${EUID}" -ne 0 ]]; then
  echo "Needs root: sudo bash setup-cf-origin-firewall.sh <dir>" >&2
  exit 1
fi

echo "==> Origin firewall: installing"

# 1. The ranges, without comments. A list too short keeps the previous file: the
#    firewall would refuse it anyway, but at the next boot it would have nothing
#    to apply.
RANGES=$(sed -nE 's/^[[:space:]]*([0-9.]+\/[0-9]+)[[:space:]]*$/\1/p' "${SRC}/cloudflare-v4.txt")
COUNT=$(grep -c . <<<"${RANGES}" || true)
if (( COUNT < 10 )); then
  echo "ERROR: only ${COUNT} Cloudflare IPv4 ranges in cloudflare-v4.txt — firewall left as it was." >&2
  exit 1
fi
mkdir -p "${RANGES_DIR}"
printf '%s\n' "${RANGES}" > "${RANGES_DIR}/cloudflare-v4.txt.new"
mv "${RANGES_DIR}/cloudflare-v4.txt.new" "${RANGES_DIR}/cloudflare-v4.txt"

# 2. The script and the unit that re-applies it at every boot.
install -m 0755 "${SRC}/cf-origin-firewall.sh" /usr/local/sbin/cf-origin-firewall.sh
install -m 0644 "${SRC}/cf-origin-firewall.service" /etc/systemd/system/cf-origin-firewall.service
systemctl daemon-reload
systemctl enable cf-origin-firewall.service >/dev/null 2>&1

# 3. Apply now. The script itself refuses a broken list and changes nothing;
#    its reason goes to the journal, so show it here, in the deploy log.
if ! systemctl restart cf-origin-firewall.service; then
  journalctl -u cf-origin-firewall.service -n 5 --no-pager -o cat || true
  exit 1
fi

# 4. The server had a hand-made firewall before this one, with rules straight in
#    DOCKER-USER. Left under the new jump, their frozen Cloudflare list would keep
#    dropping a range added later. They are removed only when every rule there is
#    one we recognise: replies let through, containers let out, ports 80/81/443 by
#    source. Anything else may be somebody's deliberate rule, so then nothing is
#    removed and the log says so (a count only — the deploy logs are public).
#    The replacement is one atomic restore: the ports are never open in between.
OTHERS=$(iptables -S DOCKER-USER | grep '^-A' | grep -vxF -- '-A DOCKER-USER -j FAK-ORIGIN' || true)
if [[ -n "${OTHERS}" ]]; then
  UNKNOWN=$(grep -vcE -- '^-A DOCKER-USER (-m conntrack --ctstate (RELATED,ESTABLISHED|ESTABLISHED,RELATED) -j RETURN|-s 172\.16\.0\.0/12 -j RETURN|(-s [0-9.]+/[0-9]+ )?-p tcp -m tcp --dport (80|81|443) -j (RETURN|DROP)|-j RETURN)$' <<<"${OTHERS}" || true)
  if (( UNKNOWN == 0 )); then
    printf '%s\n' '*filter' ':DOCKER-USER - [0:0]' '-A DOCKER-USER -j FAK-ORIGIN' 'COMMIT' \
      | iptables-restore --noflush
    echo "==> Old rules removed; DOCKER-USER now only jumps to FAK-ORIGIN."
  else
    echo "WARN: origin firewall: ${UNKNOWN} unknown rules in DOCKER-USER — old rules left in place, check by hand."
  fi
fi

echo "==> Origin firewall active: $(iptables -S FAK-ORIGIN | grep -c -- '-j RETURN') Cloudflare ranges on 443, 81 closed, 80 open."
