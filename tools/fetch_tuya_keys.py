"""Reads the local keys of your Tuya devices from your Tuya account.

No Tuya developer account is needed: you log in by scanning a QR code with the
Tuya Smart / Smart Life app, the same way Home Assistant does.

    uv run --with tuya-device-sharing-sdk --with cryptography --with qrcode \
        python -I tools/fetch_tuya_keys.py USER_CODE [--inverter ID --heater ID]

USER_CODE: in the Tuya app, Me > Settings > Account and Security > User Code.
Without --inverter/--heater the devices are only listed. With both, their IDs
and keys are written to tuya-keys.local.json (git-ignored), ready for
tools/provision_tuya.sh. Keys are never printed.
"""
import argparse, json, os, sys, time

import qrcode
from tuya_sharing import LoginControl, Manager, SharingTokenListener

CLIENT_ID = "HA_3y9q4ak7g4ephrvke"  # the public client ID of Home Assistant's Tuya integration
SCHEMA = "haauthorize"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "tuya-keys.local.json")


class _Listener(SharingTokenListener):
    def update_token(self, token_info):
        pass


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("user_code")
    ap.add_argument("--inverter", help="device ID of the micro inverter")
    ap.add_argument("--heater", help="device ID of the water heater switch")
    args = ap.parse_args()

    login = LoginControl()
    r = login.qr_code(CLIENT_ID, SCHEMA, args.user_code)
    if not r.get("success"):
        sys.exit("Tuya rejected the user code: %s" % r.get("msg"))
    token = r["result"]["qrcode"]
    qr = qrcode.QRCode(border=2)
    qr.add_data("tuyaSmart--qrLogin?token=" + token)
    qr.print_ascii(invert=True)
    print("Scan this with the Tuya app (scan icon on its home screen) and confirm. Waiting…")

    deadline = time.time() + 240
    while True:
        ok, info = login.login_result(token, CLIENT_ID, args.user_code)
        if ok:
            break
        if time.time() > deadline:
            sys.exit("Timed out waiting for the QR code to be scanned.")
        time.sleep(3)

    tokens = {k: info[k] for k in ("access_token", "refresh_token", "expire_time", "t", "uid")}
    manager = Manager(CLIENT_ID, args.user_code, info["terminal_id"], info["endpoint"], tokens, _Listener())
    manager.update_device_cache()
    devices = manager.device_map
    for dev_id, d in devices.items():
        print("%s  %-28s category=%s online=%s key=%s" % (dev_id, d.name, d.category, d.online, "yes" if d.local_key else "no"))

    if args.inverter and args.heater:
        for dev_id in (args.inverter, args.heater):
            if dev_id not in devices:
                sys.exit("No device with ID %s in this account." % dev_id)
        cfg = {
            "inverter": {"id": args.inverter, "key": devices[args.inverter].local_key},
            "heater": {"id": args.heater, "key": devices[args.heater].local_key},
        }
        fd = os.open(OUT, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as f:
            json.dump(cfg, f, indent=2)
        print("Wrote", os.path.normpath(OUT))
    else:
        print("Run again with --inverter ID --heater ID to write tuya-keys.local.json.")


if __name__ == "__main__":
    main()
