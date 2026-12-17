# -*- coding: utf-8 -*-
"""Android arka plan FİYAT alarmı izleyicisi (Chaquopy).

Arayüz (YesilEkran-yFinance.html) aktif fiyat alarmlarını AndroidBridge.syncAlarms ile buraya iletir. Uygulama arka plandayken
kalıcı servis/bildirim YOKTUR: Kotlin tarafında AlarmManager belirli aralıklarla WakeReceiver'ı uyandırır, o da run_once()
çağırır: veri kaynağına kısa süre bağlanır, alarm sembollerinin fiyatını okur, bağlantıyı kapatır ve alarm koşulu oluşmuşsa
Notifier ile Android bildirimi gönderir. Öndeyken (set_foreground(True)) yalnız önceki fiyat durumu güncel tutulur. Uygulama öne gelince tetiklenenler
take_fired() ile arayüze verilir (alarm günlüğüne ve sayaçlara işlenir).

Kapsam: yalnızca fiyat alarmları (kesiyor / yukarı / aşağı / ≥ / ≤). Gösterge (alertcondition) alarmları Pine
yorumlayıcısı gerektirdiği için yalnızca uygulama açıkken çalışır.
"""
import json
import os
import re
import threading
import time

_lock = threading.Lock()
_alarms = {}          # id(str) -> alarm durumu
_fired = []           # arayüze iletilecek tetiklenmeler
_fg = False           # uygulama öne mi (öndeyken arayüz kendisi tetikler). Varsayılan False: süreç arayüz olmadan açılırsa izleyici tetiklesin
_tf = ""
_interval = 300     # arka planda kontrol sıklığı (sn); en az 60
_thread = None
_run_lock = threading.Lock()   # run_once aynı anda tek örnek
_wake = threading.Event()

DEF = {
    "cross": "{{ticker}} fiyatı {{level}} seviyesini kesti (şu an {{close}})",
    "up": "{{ticker}} fiyatı {{level}} seviyesini yukarı kesti (şu an {{close}})",
    "down": "{{ticker}} fiyatı {{level}} seviyesini aşağı kesti (şu an {{close}})",
    "gt": "{{ticker}} fiyatı {{level}} üzerine çıktı (şu an {{close}})",
    "lt": "{{ticker}} fiyatı {{level}} altına indi (şu an {{close}})",
}
OPT = {"cross": "kesiyor", "up": "yukarı kesiyor", "down": "aşağı kesiyor", "gt": "≥", "lt": "≤"}


def _fmt(v):
    try:
        v = float(v)
    except (TypeError, ValueError):
        return "—"
    return ("%.2f" % v) if abs(v) >= 0.1 else ("%.4f" % v)


def _text(a, p):
    t = a["msg"] or DEF.get(a["op"], DEF["cross"])
    rep = {"ticker": a["sym"], "close": _fmt(p), "price": _fmt(p), "level": _fmt(a["level"]), "interval": _tf,
           "time": time.strftime("%H:%M")}

    def sub(m):
        return rep.get(m.group(1).lower(), m.group(0))
    return re.sub(r"\{\{\s*([a-z_]+)\s*\}\}", sub, t, flags=re.I)


def _clamp_iv(v):
    try:
        v = int(v)
    except (TypeError, ValueError):
        return 300
    return v if v >= 60 else 300


def _state_path():
    home = os.environ.get("YESILEKRAN_HOME")
    return os.path.join(home, "alarm_state.json") if home else None


def _save_locked():
    """Alarm durumunu diske yazar (_lock tutulurken çağrılır). Süreç öldürülüp servis yeniden başlarsa buradan geri yüklenir."""
    path = _state_path()
    if not path:
        return
    try:
        data = {"tf": _tf, "interval": _interval, "alarms": list(_alarms.values()), "fired": list(_fired)}
        tmp = path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False)
        os.replace(tmp, path)
    except Exception as e:  # noqa: BLE001
        print("[alarm] durum kaydedilemedi:", repr(e))


def load_state():
    """Diskteki alarmları yükler (bellek boşsa). Yüklenen alarm sayısını döndürür."""
    global _tf, _interval
    path = _state_path()
    if not path or not os.path.exists(path):
        with _lock:
            return len(_alarms)
    try:
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
    except Exception as e:  # noqa: BLE001
        print("[alarm] durum okunamadı:", repr(e))
        with _lock:
            return len(_alarms)
    with _lock:
        if not _alarms:                       # arayüz zaten alarm gönderdiyse onun verisi önceliklidir
            _tf = str(data.get("tf") or "")
            try:
                _interval = _clamp_iv(data.get("interval", 300))
            except (TypeError, ValueError):
                _interval = 300
            for a in data.get("alarms", []):
                try:
                    _alarms[str(a["id"])] = a
                except Exception:  # noqa: BLE001
                    continue
            if not _fired:
                _fired.extend(data.get("fired", []))
        n = len(_alarms)
    _wake.set()
    return n


def set_alarms(js):
    """Arayüzden gelen aktif fiyat alarmları. Aynı alarmın önceki fiyat/silah durumu korunur."""
    global _tf, _thread, _interval
    try:
        data = json.loads(str(js))
    except ValueError:
        return False
    import data_bridge as dsrc
    new = {}
    with _lock:
        _tf = str(data.get("tf") or "")
        try:
            _interval = _clamp_iv(data.get("interval", 300))
        except (TypeError, ValueError):
            _interval = 300
        for x in data.get("alarms", []):
            try:
                aid = str(x["id"])
                key, _k = dsrc.split_symbol(x["sym"])
                lvl = float(x["level"])
            except Exception:  # noqa: BLE001  (kaynağa uymayan sembol: atla)
                continue
            old = _alarms.get(aid)
            keep = old is not None and old["op"] == x.get("op") and old["level"] == lvl and old["sym"] == x["sym"]
            new[aid] = {"id": aid, "sym": x["sym"], "key": key, "op": x.get("op") or "cross", "level": lvl,
                        "name": x.get("name") or "", "msg": x.get("msg") or "", "once": bool(x.get("once", True)),
                        "exp": float(x.get("exp") or 0), "prev": old["prev"] if keep else None,
                        "armed": old["armed"] if keep else bool(x.get("armed", True))}
        _alarms.clear()
        _alarms.update(new)
        _save_locked()
        if new and _fg:
            _ensure_thread()
    _wake.set()
    return True


def set_foreground(flag):
    """Uygulama öne/arkaya. Arka plana geçince (alarm olsun olmasın) veri abonelikleri alarm sembolleriyle sınırlanır."""
    global _fg
    _fg = bool(flag)
    if _fg:
        with _lock:
            if _alarms:
                _ensure_thread()
    try:
        import data_bridge as dsrc
        dsrc.BRIDGE.set_background(not _fg)
    except Exception as e:  # noqa: BLE001
        print("[alarm] arka plan modu ayarlanamadı:", repr(e))
    _wake.set()


def take_fired():
    with _lock:
        out = list(_fired)
        del _fired[:]
        _save_locked()
    return json.dumps(out, ensure_ascii=False)


def _hit(a, p, lo=None, hi=None):
    """lo/hi: önceki okumadan bu yana görülen en düşük/en yüksek tik (okumalar arasında kesişip geri dönen fiyatı da yakalar)."""
    L, op, pv = a["level"], a["op"], a["prev"]
    a["prev"] = p
    lo = p if lo is None else min(lo, p)
    hi = p if hi is None else max(hi, p)
    if op == "cross":
        return pv is not None and ((pv < L and hi >= L) or (pv > L and lo <= L))
    if op == "up":
        return pv is not None and pv < L and hi >= L
    if op == "down":
        return pv is not None and pv > L and lo <= L
    if op == "gt":
        hit = hi >= L and a["armed"]
        a["armed"] = not (p >= L)
        return hit
    if op == "lt":
        hit = lo <= L and a["armed"]
        a["armed"] = not (p <= L)
        return hit
    return False


def _notify(title, text, key):
    try:
        from com.yesilekran.app import Notifier
        Notifier.notifyAlarm(title, text, key)
    except Exception as e:  # noqa: BLE001
        print("[alarm] bildirim gönderilemedi:", repr(e))


def _evaluate(B, alarms, fire):
    """Verilen alarmları güncel kotasyonlara göre değerlendir. fire=False ise yalnız önceki fiyat/silah durumunu günceller."""
    batch = B.quote_batch(None, only=sorted(set(a["key"] for a in alarms)))
    rngs = {}
    for k in set(a["key"] for a in alarms):
        try:
            rngs[k] = B.take_range(k)
        except Exception:  # noqa: BLE001
            rngs[k] = None
    now_ms = time.time() * 1000
    done = []
    for a in alarms:
        if a["exp"] and now_ms > a["exp"]:
            done.append(a["id"])
            continue
        r = batch.get(a["key"])
        if not r or r.get("eod"):
            continue                          # canlı fiyat yok (piyasa kapalı): son kapanışla alarm tetikleme
        p = r.get("last")
        if not isinstance(p, (int, float)) or p <= 0:
            continue
        rg = rngs.get(a["key"]) if fire else None
        hit = _hit(a, p, rg[0] if rg else None, rg[1] if rg else None)
        if hit and fire:
            text = _text(a, p)
            t = int(now_ms)
            name = a["name"] or ("%s %s %s" % (a["sym"], OPT.get(a["op"], ""), _fmt(a["level"])))
            with _lock:
                _fired.append({"id": a["id"], "t": t, "p": p, "text": text})
                _save_locked()
            _notify("\U0001F514 " + name, text, "alm-%s-%d" % (a["id"], t // 60000))
            if a["once"]:
                done.append(a["id"])
    with _lock:
        for i in done:
            _alarms.pop(i, None)
        _save_locked()                        # prev/armed durumu da diske yazılır (sonraki kontrol yeni süreçte olabilir)


WINDOW_MAX = 20.0       # kontrol penceresi üst sınırı (sn): bağlan, fiyatı oku, bırak (soğuk bağlantı için pay dahil)
LOW_BATT = 15           # % altında (şarjda değilken) aralık uzatılır
SAVER_IV = 900          # pil koruması aralığı (sn)


def _pc():
    """Kotlin PowerCtl (Android dışında/test ortamında None)."""
    try:
        from com.yesilekran.app import PowerCtl
        return PowerCtl
    except Exception:  # noqa: BLE001
        return None


def _effective_interval(interval):
    """Pil koruması: şarjda değilken pil düşük (<=%15) ya da cihaz Pil Tasarrufu'ndaysa kontrol aralığı en az 15 dk olur."""
    P = _pc()
    if P is None:
        return interval
    try:
        if P.charging():
            return interval
        lv = int(P.batteryLevel())
        if P.powerSave() or (0 <= lv <= LOW_BATT):
            return max(interval, SAVER_IV)
    except Exception:  # noqa: BLE001
        pass
    return interval


def _ensure_thread():
    global _thread
    if _thread is None or not _thread.is_alive():
        _thread = threading.Thread(target=_loop, daemon=True, name="alarm-watch")
        _thread.start()


def _loop():
    """Yalnız uygulama ÖNDEYKEN çalışır: arayüz zaten alarmları kendisi tetikler; burada yalnız önceki fiyat/silah durumu
    güncel tutulur ki arka plana geçilince kesişme algısı doğru devam etsin. Arka planda iş parçacığı sonlanır."""
    import data_bridge as dsrc
    B = dsrc.BRIDGE
    while _fg:
        try:
            with _lock:
                alarms = list(_alarms.values())
            if alarms and B.has_session() and B._live():
                _evaluate(B, alarms, False)
        except Exception as e:  # noqa: BLE001
            print("[alarm] izleyici hatası:", repr(e))
        _wake.wait(2.0)
        _wake.clear()


def run_once(files_dir, port):
    """AlarmManager uyandırması (WakeReceiver): tek seferlik kontrol penceresi.
    Sonraki kontrole kadar beklenecek saniyeyi döndürür; aktif alarm kalmadıysa -1 (zincir biter)."""
    if not _run_lock.acquire(False):
        return 60                                   # başka bir kontrol sürüyor
    B = None
    try:
        import android_main
        android_main.init_env(files_dir, port)
        if load_state() == 0:
            with _lock:
                if not _alarms:
                    return -1
        with _lock:
            alarms = list(_alarms.values())
            interval = _interval
        interval = _effective_interval(interval)
        if _fg:
            return interval                         # uygulama öne gelmiş: arayüz izliyor
        import data_bridge as dsrc
        B = dsrc.BRIDGE
        if not B.has_session():
            return interval                         # oturum yok: giriş penceresini arka planda açma
        keys = sorted(set(a["key"] for a in alarms))
        t0 = time.time()
        B.set_background(True)
        if not B._live():
            B.start()
        B.set_alarm_symbols(keys, True)
        while time.time() - t0 < WINDOW_MAX and not _fg:
            if all(B.sym_t.get(k, 0) >= t0 for k in keys):
                break
            time.sleep(0.4)
        _evaluate(B, alarms, not _fg)
        return interval
    except Exception as e:  # noqa: BLE001
        print("[alarm] kontrol hatası:", repr(e))
        return 300
    finally:
        try:
            if B is not None:
                B.set_alarm_symbols([], False)
                if not _fg:
                    B.stop()                        # bağlantıyı kapat: pencereler arasında hiçbir şey çalışmaz
        except Exception as e:  # noqa: BLE001
            print("[alarm] bağlantı kapatılamadı:", repr(e))
        _run_lock.release()
