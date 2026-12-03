#!/bin/bash
#
# The command Belayer runs for tgctl (TSURUGI_TGCTL_COMMAND). It decides how
# the TsurugiDB is started, and passes everything else on unchanged to
# BELAYER_TGCTL_DELEGATE (tgctl_w today, tgctl itself later). The TsurugiDB is
# started by "start", and by "quiesce" for an offline backup.
#
# - BELAYER_TSURUGIDB_UNIT is empty: "start" and "quiesce" run the delegate in
#   a session and process group of its own, so that a signal sent to the group
#   of Belayer (Ctrl-C on a Belayer started from a terminal, for example) does
#   not reach the TsurugiDB.
# - BELAYER_TSURUGIDB_UNIT names a systemd unit: "start" and "quiesce" start
#   that unit with "sudo -n systemctl start". The TsurugiDB then runs in the
#   cgroup of its own unit, not in the one of Belayer, and keeps running when
#   the service of Belayer stops, restarts or dies. For "quiesce", the
#   arguments the unit passes to tgctl are written to
#   <install dir>/proc/tsurugidb-start.env first (the unit removes the file
#   once read); for "start", the file is removed. The result is written to the
#   monitor file in place of tgctl. Shutting down still goes through the
#   delegate (it has the authentication token); the unit becomes inactive when
#   the TsurugiDB exits.
#
# Arguments are never passed through a shell.

DELEGATE=${BELAYER_TGCTL_DELEGATE:-${TSURUGI_HOME}/bin/tgctl_w}
UNIT=${BELAYER_TSURUGIDB_UNIT:-}
SYSTEMCTL=${BELAYER_SYSTEMCTL:-/usr/bin/systemctl}

case "$1" in
    start | quiesce) ;;
    *) exec "${DELEGATE}" "$@" ;;
esac

if [ -z "${UNIT}" ]; then
    exec setsid --wait "${DELEGATE}" "$@"
fi

# option_value <name> <args...> : prints the value of the option --<name>.
option_value() {
    local name=$1
    shift
    while [ $# -gt 0 ]; do
        case "$1" in
            --${name}) echo "$2"; return ;;
            --${name}=*) echo "${1#--${name}=}"; return ;;
        esac
        shift
    done
}

MONITOR=$(option_value monitor "$@")

# record <json fields> : appends one record to the monitor file, if any.
record() {
    [ -n "${MONITOR}" ] || return 0
    printf '{"timestamp":%s,%s}\n' "$(date +%s)" "$1" >> "${MONITOR}"
}

# finish_failure <message> : the message has no characters to escape in JSON.
finish_failure() {
    record "\"kind\":\"finish\",\"status\":\"failure\",\"message\":\"$1\""
    echo "$1" 1>&2
    exit 1
}

case "${UNIT}" in
    *[!A-Za-z0-9_.@:-]*) finish_failure "BELAYER_TSURUGIDB_UNIT is not a unit name" ;;
esac

record '"kind":"start"'
# "systemctl start" of an active unit does nothing and succeeds: refuse here,
# as tgctl refuses to start a TsurugiDB that is running.
if "${SYSTEMCTL}" is-active --quiet "${UNIT}"; then
    finish_failure "${UNIT} is already active"
fi

ENV_FILE=$(cd "$(dirname "$0")/.." && pwd)/proc/tsurugidb-start.env
if [ "$1" = "quiesce" ]; then
    LABEL=$(option_value label "$@")
    case "${LABEL}" in
        "" | *[!A-Za-z0-9_.:-]*) finish_failure "the label of quiesce has a character not supported here" ;;
    esac
    if ! printf 'TSURUGIDB_START_ARGS="quiesce --label %s"\n' "${LABEL}" > "${ENV_FILE}.tmp" \
        || ! mv -f "${ENV_FILE}.tmp" "${ENV_FILE}"; then
        finish_failure "cannot write ${ENV_FILE}"
    fi
elif ! rm -f "${ENV_FILE}"; then
    finish_failure "cannot remove ${ENV_FILE}"
fi

sudo -n "${SYSTEMCTL}" start "${UNIT}"
rc=$?
if [ ${rc} -ne 0 ]; then
    finish_failure "sudo -n ${SYSTEMCTL} start ${UNIT} failed (exit ${rc}), see journalctl -u ${UNIT}"
fi
record '"kind":"finish","status":"success"'
exit 0
