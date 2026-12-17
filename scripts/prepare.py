#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""source/ klasöründeki uygulama dosyalarını Android projesine yerleştirir (Python kodu + arayüz).
Derlemeden önce çalıştırılır:  python scripts/prepare.py"""
import os
import shutil
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
SRC = os.path.join(ROOT, "source")
MAIN = os.path.join(ROOT, "android", "app", "src", "main")
PY = os.path.join(MAIN, "python")
ASSETS = os.path.join(MAIN, "assets")


def die(msg):
    print("HATA:", msg)
    sys.exit(1)


def replace_once(text, old, new, what):
    if text.count(old) != 1:
        die("yesilekran_server.py içinde yama noktası bulunamadı (%s) — dosya değişmiş olabilir" % what)
    return text.replace(old, new)


for f in ("YesilEkran-yFinance.html", "yesilekran_server.py", "data_bridge.py", "bist_symbols.json", "world_markets.json"):
    if not os.path.isfile(os.path.join(SRC, f)):
        die("source/%s bulunamadı" % f)

shutil.rmtree(PY, ignore_errors=True)
os.makedirs(PY)
os.makedirs(ASSETS, exist_ok=True)

# 1) Wickline veri köprüsü (değiştirilmeden; yalnızca standart kütüphane)
shutil.copy(os.path.join(SRC, "data_bridge.py"), PY)

# 2) sunucu: çalışma klasörü Android'de uygulamanın özel klasörü olsun (YESILEKRAN_HOME)
with open(os.path.join(SRC, "yesilekran_server.py"), encoding="utf-8") as f:
    s = f.read()
s = replace_once(
    s,
    "    BASE = os.path.dirname(os.path.abspath(__file__))\nos.chdir(BASE)",
    "    BASE = os.environ.get(\"YESILEKRAN_HOME\") or os.path.dirname(os.path.abspath(__file__))\nos.chdir(BASE)",
    "BASE")
with open(os.path.join(PY, "yesilekran_server.py"), "w", encoding="utf-8") as f:
    f.write(s)

# 3) Android giriş noktası
shutil.copy(os.path.join(ROOT, "scripts", "android_main.py"), PY)
shutil.copy(os.path.join(ROOT, "scripts", "alarm_watcher.py"), PY)      # arka plan fiyat alarmı izleyicisi

# 4) arayüz + sembol listesi (ilk açılış için hazır)
shutil.copy(os.path.join(SRC, "YesilEkran-yFinance.html"), os.path.join(ASSETS, "YesilEkran-yFinance.html"))
for _f in ("bist_symbols.json", "world_markets.json"):
    shutil.copy(os.path.join(SRC, _f), os.path.join(ASSETS, _f))

print("Hazır: python =", sorted(os.listdir(PY)), "| assets =", sorted(os.listdir(ASSETS)))
