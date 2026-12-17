# -*- coding: utf-8 -*-
"""Android giriş noktası (Chaquopy). MainActivity.kt -> android_main.start(files_dir, port).

PC'deki yesilekran_server.py + data_bridge.py (Wickline veri kaynakları: Yahoo, Binance, Coinbase, Bybit, OKX) aynen çalışır;
hesap/giriş yoktur."""
import os
import sys
import threading

_HERE = os.path.dirname(os.path.abspath(__file__))
if _HERE not in sys.path:
    sys.path.insert(0, _HERE)

_lock = threading.Lock()
_started = False
_env_done = False
_srv = None
_thr = None
_port = 0


def init_env(files_dir, port):
    """Hafif başlangıç (HTTP sunucusu YOK): ortam değişkenleri. Arka plan alarm kontrolü (AlarmManager)
    arayüz açılmadan yeni bir süreçte çalıştığında data_bridge'in sembol dosyalarını bulabilmesi için yeterlidir."""
    global _env_done
    with _lock:
        if _env_done or _started:
            return True
        home = os.path.join(str(files_dir), "app")
        os.makedirs(home, exist_ok=True)
        os.environ["YESILEKRAN_HOME"] = home
        os.environ["YESILEKRAN_PORT"] = str(int(port))
        _env_done = True
        return True


def start(files_dir, port):
    """Yerel sunucuyu 127.0.0.1:<port> üzerinde başlatır (bir kez); dinlemeye başlayınca döner."""
    global _started, _srv, _thr, _port
    with _lock:
        if _started:
            return ensure_server(files_dir, port, _locked=True)
        home = os.path.join(str(files_dir), "app")
        os.makedirs(home, exist_ok=True)
        os.environ["YESILEKRAN_HOME"] = home
        os.environ["YESILEKRAN_PORT"] = str(int(port))

        import yesilekran_server as srvmod

        srv = srvmod.Server(("127.0.0.1", int(port)), srvmod.Handler)
        t = threading.Thread(target=srv.serve_forever, daemon=True, name="yesilekran-http")
        t.start()
        _srv, _thr, _port = srv, t, int(port)
        print("YeşilEkran-yFinance yerel sunucusu: http://127.0.0.1:%d" % int(port))
        _started = True
        return True


def _answers(port, timeout=2.0):
    """Yerel sunucu gerçekten yanıt veriyor mu (yalnızca bağlanıp kısa bir istek atar)."""
    import socket
    try:
        with socket.create_connection(("127.0.0.1", int(port)), timeout=timeout) as c:
            c.settimeout(timeout)
            c.sendall(b"GET /YesilEkran-yFinance.html HTTP/1.0\r\nHost: 127.0.0.1:%d\r\n\r\n" % int(port))
            return c.recv(16).startswith(b"HTTP/")
    except Exception:  # noqa: BLE001
        return False


def ensure_server(files_dir, port, _locked=False):
    """Sunucu iş parçacığı öldüyse ya da yanıt vermiyorsa yenisini başlatır (arka planda uzun süre kalan süreç için)."""
    global _srv, _thr
    def _do():
        global _srv, _thr
        if _thr is not None and _thr.is_alive() and _answers(port):
            return True
        import yesilekran_server as srvmod
        old = _srv
        if old is not None:
            try:
                old.server_close()
            except Exception:  # noqa: BLE001
                pass
        srv = srvmod.Server(("127.0.0.1", int(port)), srvmod.Handler)
        t = threading.Thread(target=srv.serve_forever, daemon=True, name="yesilekran-http")
        t.start()
        _srv, _thr = srv, t
        print("YeşilEkran-yFinance yerel sunucusu yeniden başlatıldı")
        return True
    if _locked:
        return _do()
    with _lock:
        return _do()
