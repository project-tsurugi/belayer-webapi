#!/bin/bash
TSURUGI_TGCTL_COMMAND=$1
TSURUGI_TGHA_COMMAND=$2
OUTFILE=$3
CONFFILE=$4
# The authentication token is not an argument: tgctl and tgha take it from the
# environment variable TSURUGI_AUTH_TOKEN, which DbStatusExec sets and this
# script passes on.
#
# The standard output carries only the JSON of the status, printed last. The
# output of the commands goes to the standard error, which DbStatusExec logs.

# Debug log. Written only when Belayer logs at DEBUG, in which case
# DbStatusExec sets BELAYER_SCRIPT_DEBUG=true. The auth token is never
# written, and a new log file is readable by its owner only.
DEBUG_LOG=/tmp/show_db_status_out.log
debug_log() {
  if [ "${BELAYER_SCRIPT_DEBUG}" = "true" ]; then
    (umask 077; echo "$*" >> "${DEBUG_LOG}")
  fi
}

debug_log "${TSURUGI_TGCTL_COMMAND} ${TSURUGI_TGHA_COMMAND} ${OUTFILE} ${CONFFILE}"

"${TSURUGI_TGCTL_COMMAND}" status --conf "${CONFFILE}" --monitor "${OUTFILE}" >&2
# kind=data status=<value>  key=status
OUT_JSON=$(cat "${OUTFILE}" | jq -s '.[]|select(.format == "status")|{status: .status}')
STATUS=$(echo $OUT_JSON | jq -r ".status")

"${TSURUGI_TGCTL_COMMAND}" config -q --conf "${CONFFILE}" --monitor "${OUTFILE}" >& /dev/null 
# section=system key=instance_id value=<value> item_name=instance_id
# section=grpc_server key=enabled value=<value>  item_name=grpc_server_enabled
# section=grpc_server key=endpoint value=<value>  item_name=grpc_server_endpoint
ITEM_JSON=$(cat "${OUTFILE}" | jq -s '.|map(select(.section == "system" and .key == "instance_id"))|map({key:.key, value:.value})|from_entries')
OUT_JSON=$(echo $OUT_JSON | jq ".|= .+$ITEM_JSON")
ITEM_JSON=$(cat "${OUTFILE}" | jq -s '.|map(select(.section == "grpc_server" and .key == "enabled"))|map({key:"grpc_server_enabled", value:.value})|from_entries')
OUT_JSON=$(echo $OUT_JSON | jq ".|= .+$ITEM_JSON")
ITEM_JSON=$(cat "${OUTFILE}" | jq -s '.|map(select(.section == "grpc_server" and .key == "endpoint"))|map({key:"grpc_server_endpoint", value:.value})|from_entries')
OUT_JSON=$(echo $OUT_JSON | jq ".|= .+$ITEM_JSON")

if [ "$STATUS" != "running" ]; then
  echo $OUT_JSON
  exit
fi

"${TSURUGI_TGHA_COMMAND}" mode show --conf "${CONFFILE}" --monitor "${OUTFILE}" >&2
# key=mode
# key=master.replication_status
# key=replica.replication_status
# key=replica.upstream
# key=standby.replication_status

MODE=$(cat "${OUTFILE}" | jq -s -r '.[]|select(.key == "mode")|.value')
OUT_JSON=$(echo $OUT_JSON | jq ".|= .+{mode: \"$MODE\"}")

if [ "${MODE}" = "" ]; then
   :
elif [ "${MODE}" = "replica" ]; then
    ITEM_JSON=$(cat "${OUTFILE}" | jq -s '.|map(select(.key | IN("replica.replication_status", "replica.upstream")))|from_entries|{mode_status: ."replica.replication_status", upstream: ."replica.upstream"}')
    OUT_JSON=$(echo $OUT_JSON | jq ".|= .+$ITEM_JSON")
else
    QUERY=".|map(select(.key | IN(\"${MODE}.replication_status\")))|map({key:.key, value:.value})|from_entries|{mode_status: .\"${MODE}.replication_status\"}"
    ITEM_JSON=$(cat "${OUTFILE}" | jq -s "${QUERY}")
    OUT_JSON=$(echo $OUT_JSON | jq ".|= .+$ITEM_JSON")
fi

"${TSURUGI_TGHA_COMMAND}" database version --conf "${CONFFILE}" --monitor "${OUTFILE}" >&2
ITEM_JSON=$(cat "${OUTFILE}" | jq -s '.|map(select(.key == "version"))|map({key:.key, value:.value})|from_entries|{wal_version: .version}')
OUT_JSON=$(echo $OUT_JSON | jq ".|= .+$ITEM_JSON")

debug_log "${OUT_JSON}"
echo $OUT_JSON

exit

# sample
echo "{ \
       \"instance_id\": \"tsurugidb_t3\", \
       \"mode\": \"replica\", \
       \"status\": \"running\", \
       \"mode_status\": \"ok\", \
       \"wal_version\": \"XXXXXXXX\", \
       \"upstream\": \"dns:///master:50051\", \
       \"grpc_server_enabled\": true, \
       \"grpc_server_endpoint\": \"dns:///tsurugidb:50051\" \
     }"

# instance_name and tags are not supplied from this script.