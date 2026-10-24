import socket

HOST = "192.168.1.24"
PORTS = [5001, 6087, 6088, 6091, 6093, 6095, 8899, 9093, 9095, 47000]

for p in PORTS:
    # 1) 被动抓 banner
    line = None
    try:
        s = socket.socket(); s.settimeout(1.5)
        s.connect((HOST, p))
        try:
            data = s.recv(200)
            if data:
                line = repr(data[:120])
        except Exception:
            pass
        s.close()
    except Exception as e:
        line = "connect-err %s" % e
    # 2) 主动发 HTTP GET
    http = None
    try:
        s = socket.socket(); s.settimeout(1.5)
        s.connect((HOST, p))
        s.sendall(b"GET / HTTP/1.0\r\nHost: %s\r\n\r\n" % HOST.encode())
        data = s.recv(300)
        http = repr(data[:180]) if data else "(empty)"
        s.close()
    except Exception as e:
        http = "err %s" % e
    print("--- %5d ---" % p)
    print("  banner:", line)
    print("  http  :", http)
