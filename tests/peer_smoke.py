"""Exercise each EasyTier UDP underlay over loopback. No public peers or TUN."""
from contextlib import ExitStack
import json
from pathlib import Path
import re
import secrets
import socket
import subprocess
import tempfile
import time

root = Path(".build/easytier-windows-x86_64").absolute()
core = root / "easytier-core.exe"
cli = root / "easytier-cli.exe"


def ports(family, kind, address):
    # Reserve both endpoints together to prevent duplicate ephemeral ports.
    with socket.socket(family, kind) as a, socket.socket(family, kind) as b:
        a.bind((address, 0))
        b.bind((address, 0))
        return a.getsockname()[1], b.getsockname()[1]


def check_pair(tmp, text, family, address):
    udp_ports = ports(family, socket.SOCK_DGRAM, address)
    rpc_ports = ports(socket.AF_INET, socket.SOCK_STREAM, "127.0.0.1")
    host = f"[{address}]" if family == socket.AF_INET6 else address
    protocol = "udp6" if family == socket.AF_INET6 else "udp"
    urls = [f"udp://{host}:{port}" for port in udp_ports]
    with ExitStack() as cleanup:
        children = []
        for i in [0, 1]:
            conf = Path(tmp, str(i) + ".toml")
            data = text.replace("{suffix}", str(i + 1)).replace("{side}", str(i))
            # Exercise each family separately so a working IPv4 path cannot
            # conceal an IPv6 failure. Keep the release security policy intact.
            data = data.replace("udp://0.0.0.0:0", urls[i])
            data = data.replace("[flags]", "[flags]\nno_tun = true\ndisable_udp_hole_punching = true\ndisable_tcp_hole_punching = true")
            peer = f'[[peer]]\nuri = "{urls[0]}"\n\n' if i else ""
            data = re.sub(r'(\[\[peer\]\]\nuri = [^\n]+\n\n)+', peer, data)
            assert "tcp://" not in data and "0.0.0.0" not in data
            conf.write_text("stun_servers = []\nstun_servers_v6 = []\n" + data)
            p = subprocess.Popen(
                [core, "-c", conf, "-r", f"127.0.0.1:{rpc_ports[i]}"], cwd=tmp,
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                creationflags=subprocess.CREATE_NO_WINDOW,
            )
            children.append(p)
            cleanup.callback(p.wait)
            cleanup.callback(p.terminate)
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            if any(p.poll() is not None for p in children):
                raise RuntimeError(f"{host} peer stopped before connection")
            result = subprocess.run(
                [cli, "-p", f"127.0.0.1:{rpc_ports[1]}", "-o", "json", "peer"],
                capture_output=True, timeout=5,
            )
            if result.returncode == 0 and any(
                row.get("ipv4") == "10.126.126.1" and row.get("cost") == "p2p"
                and row.get("tunnel_proto") == protocol for row in json.loads(result.stdout)
            ):
                print(f"PASS UDP {host} loopback P2P to overlay 10.126.126.1")
                return
        raise RuntimeError(f"No loopback peer over {host}: {result.stderr[:120]!r}")


with tempfile.TemporaryDirectory() as tmp:
    key = secrets.token_hex(32).upper()
    text = Path("network/peer.toml").read_text().replace("{network}", key[:16]).replace("{key}", key[16:])
    assert 'listeners = ["udp://0.0.0.0:0"]' in text and "enable_ipv6 = true" in text
    assert "p2p_only = true" in text and "disable_relay_data = true" in text
    assert "enable_encryption = true" in text and 'encryption_algorithm = "aes-256-gcm"' in text
    conf = Path(tmp, "pc.toml")
    conf.write_text(text.replace("{suffix}", "1").replace("{side}", "PC"))
    subprocess.run([core, "--config-file", conf, "--rpc-portal", "127.0.0.1:0",
                    "--rpc-portal-whitelist", "::1/128", "--check-config"], check=True)
    print("PASS Windows release config")
    check_pair(tmp, text, socket.AF_INET, "127.0.0.1")
    if socket.has_dualstack_ipv6():
        check_pair(tmp, text, socket.AF_INET6, "::1")
    else:
        print("SKIP IPv6 loopback unavailable")
