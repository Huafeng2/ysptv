# -*- coding: utf-8 -*-
"""探测小米电视遥控协议（UDP 54321）：先看有没有回包"""
import socket

IP = "192.168.1.24"
HELLO = bytes.fromhex("21310020" + "ffffffff" * 7)

def udp_probe(port, payload, wait=2.0):
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.settimeout(wait)
    try:
        s.sendto(payload, (IP, port))
        data, addr = s.recvfrom(1024)
        return ("REPLY from %s: %s" % (addr, data.hex()))
    except socket.timeout:
        return "timeout (无响应)"
    except Exception as e:
        return "err %s: %s" % (type(e).__name__, e)
    finally:
        s.close()

print("hello(20B) ->", udp_probe(54321, HELLO))
print("empty    ->", udp_probe(54321, b"\x00"))
print("port 8888->", udp_probe(8888, HELLO))
