#!/bin/sh
# Sends the Tuya device IDs and local keys to the app on the adb-connected device.
# Usage: tools/provision_tuya.sh [adb-serial]
# Reads tuya-keys.local.json (not in git): {"inverter":{"id","key"},"heater":{"id","key"}}
set -e
cd "$(dirname "$0")/.."
ADB="adb${1:+ -s $1}"
$ADB shell am start -n com.audun.solar/.MainActivity --es tuya_config_b64 "$(base64 -w0 tuya-keys.local.json)"
