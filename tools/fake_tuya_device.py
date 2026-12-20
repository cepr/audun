"""Simulated Tuya LAN device for testing the app without touching real hardware.

Framing and crypto come from tinytuya, so this is an independent check of the
app's own Kotlin implementation.

    uv run --with tinytuya python -I tools/fake_tuya_device.py --version 3.4 --port 6668 \
        --key 0123456789abcdef --dps '{"1": true}'

Options: --device22 makes a 3.3 device reject the plain query the way some real ones do.
"""
import argparse, hmac, json, os, socket, struct, time
from hashlib import sha256

from tinytuya.core import AESCipher, TuyaMessage, pack_message, unpack_message, parse_header

NEG_START, NEG_RESP, NEG_FINISH = 3, 4, 5
CONTROL, STATUS, HEART_BEAT, DP_QUERY, CONTROL_NEW, DP_QUERY_NEW = 7, 8, 9, 0x0A, 0x0D, 0x10
RET_OK = struct.pack(">I", 0)


def recv_frame(conn):
    head = b""
    while len(head) < 16:
        chunk = conn.recv(16 - len(head))
        if not chunk:
            return None
        head += chunk
    total = parse_header(head).total_length
    data = head
    while len(data) < total:
        chunk = conn.recv(total - len(data))
        if not chunk:
            return None
        data += chunk
    return data


def serve(conn, args, dps):
    real_key = args.key.encode()
    key = real_key
    v34 = args.version == "3.4"
    header = args.version.encode() + b"\x00" * 12
    seq = 100

    def send(cmd, plain, with_header=False, reply_seq=None):
        nonlocal seq
        if plain is None:
            body = b""
        elif v34:
            body = AESCipher(key).encrypt((header if with_header else b"") + plain, False)
        else:
            body = (header if with_header else b"") + AESCipher(key).encrypt(plain, False)
        seq += 1
        msg = TuyaMessage(reply_seq if reply_seq is not None else seq, cmd, 0, RET_OK + body, 0, True, 0x55AA, False)
        conn.sendall(pack_message(msg, hmac_key=key if v34 else None))

    while True:
        data = recv_frame(conn)
        if data is None:
            return
        msg = unpack_message(data, hmac_key=key if v34 else None, no_retcode=True)
        assert msg.crc_good, "client frame failed integrity check"
        if msg.cmd == NEG_START:
            local_nonce = AESCipher(real_key).decrypt(msg.payload, False, decode_text=False)
            remote_nonce = os.urandom(16)
            send(NEG_RESP, remote_nonce + hmac.new(real_key, local_nonce, sha256).digest(), reply_seq=msg.seqno)
            fin = unpack_message(recv_frame(conn), hmac_key=real_key, no_retcode=True)
            assert fin.cmd == NEG_FINISH and fin.crc_good
            proof = AESCipher(real_key).decrypt(fin.payload, False, decode_text=False)
            assert proof == hmac.new(real_key, remote_nonce, sha256).digest(), "client proof wrong"
            xored = bytes(a ^ b for a, b in zip(local_nonce, remote_nonce))
            key = AESCipher(real_key).encrypt(xored, False, pad=False)
            print("session key negotiated")
            continue

        payload = msg.payload
        if v34:
            payload = AESCipher(key).decrypt(payload, False, decode_text=False)
            if payload.startswith(args.version.encode()):
                payload = payload[15:]
        else:
            if payload.startswith(args.version.encode()):
                payload = payload[15:]
            payload = AESCipher(key).decrypt(payload, False, decode_text=False)
        req = json.loads(payload) if payload else {}
        print("cmd", hex(msg.cmd), req)

        if msg.cmd in (DP_QUERY, DP_QUERY_NEW):
            if args.device22 and msg.cmd == DP_QUERY:
                send(msg.cmd, b"json obj data unvalid", reply_seq=msg.seqno)
            else:
                send(msg.cmd, json.dumps({"dps": dps}).encode(), reply_seq=msg.seqno)
        elif msg.cmd in (CONTROL, CONTROL_NEW):
            new = req.get("dps") or req.get("data", {}).get("dps") or {}
            changed = {k: v for k, v in new.items() if v is not None}
            if changed:
                dps.update(changed)
                send(msg.cmd, None, reply_seq=msg.seqno)
                push = {"protocol": 4, "t": int(time.time()), "data": {"dps": changed}} if v34 else {"dps": changed, "t": int(time.time())}
                send(STATUS, json.dumps(push).encode(), with_header=True)
            else:  # device22-style query: CONTROL_NEW with null values
                send(msg.cmd, json.dumps({"dps": dps}).encode(), reply_seq=msg.seqno)
        elif msg.cmd == HEART_BEAT:
            send(msg.cmd, None, reply_seq=msg.seqno)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", choices=["3.3", "3.4"], required=True)
    ap.add_argument("--port", type=int, default=6668)
    ap.add_argument("--key", default="0123456789abcdef")
    ap.add_argument("--dps", default='{"1": true}')
    ap.add_argument("--device22", action="store_true")
    args = ap.parse_args()
    dps = json.loads(args.dps)
    srv = socket.socket()
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", args.port))
    srv.listen(1)
    print("fake Tuya", args.version, "device on port", args.port, flush=True)
    while True:
        conn, addr = srv.accept()
        print("connection from", addr[0], flush=True)
        try:
            serve(conn, args, dps)
        except Exception as e:  # keep serving after a bad client
            print("error:", repr(e), flush=True)
        finally:
            conn.close()


if __name__ == "__main__":
    main()
