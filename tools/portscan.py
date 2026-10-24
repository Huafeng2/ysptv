import socket, sys, concurrent.futures

HOST = sys.argv[1] if len(sys.argv) > 1 else "192.168.1.24"
PORTS = list(range(1, 65536))

def probe(p):
    s = socket.socket()
    s.settimeout(0.6)
    try:
        s.connect((HOST, p))
        s.close()
        return p
    except Exception:
        return None

open_ports = []
with concurrent.futures.ThreadPoolExecutor(max_workers=400) as ex:
    for r in ex.map(probe, PORTS, chunksize=64):
        if r:
            open_ports.append(r)
            print("OPEN %d" % r, flush=True)
print("=== 汇总 ===", sorted(open_ports))
