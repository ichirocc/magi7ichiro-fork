#!/usr/bin/env python3
"""仮想のスマホ（エミュレータ）でアプリを動かし、画面と文字の並びを残す。使い方: drive.py <シナリオ> <出力先> <fixture の場所>"""
import os, re, subprocess, sys, time, traceback
import xml.etree.ElementTree as ET

PKG = "com.magi.app"
OUT = sys.argv[2]; FIX = sys.argv[3]
os.makedirs(OUT, exist_ok=True)
n = 0; fails = []


def adb(*a, inp=None, t=60, raw=False):
    r = subprocess.run(["adb", *a], input=inp, capture_output=True, timeout=t)
    return r.stdout if raw else (r.stdout + r.stderr).decode("utf8", "replace")


def sh(c, **k): return adb("shell", c, **k)


class Node:
    def __init__(s, e):
        s.text = e.get("text") or ""; s.desc = e.get("content-desc") or ""; s.cls = e.get("class", "").split(".")[-1]
        s.click = e.get("clickable") == "true"; s.on = e.get("enabled") == "true"; s.checked = e.get("checked") == "true"; s.sel = e.get("selected") == "true"; s.scroll = e.get("scrollable") == "true"
        s.b = tuple(map(int, re.findall(r"-?\d+", e.get("bounds", "[0,0][0,0]"))))
    @property
    def mid(s): return (s.b[0] + s.b[2]) // 2, (s.b[1] + s.b[3]) // 2


def nodes():
    for _ in range(6):
        sh("rm -f /sdcard/d.xml"); sh("uiautomator dump /sdcard/d.xml", t=90)
        x = adb("exec-out", "cat /sdcard/d.xml", raw=True).decode("utf8", "replace")
        if "<hierarchy" in x:
            try: return [Node(e) for e in ET.fromstring(x[x.index("<?xml"):]).iter("node")]
            except ET.ParseError: pass
        time.sleep(1.5)
    return []


def shot(name, dump=True):
    global n
    n += 1; p = f"{OUT}/{n:02d}-{name}"
    open(p + ".png", "wb").write(adb("exec-out", "screencap -p", raw=True))
    ns = nodes() if dump else []
    if dump:
        with open(p + ".txt", "w") as f:
            for q in ns:
                if q.text or q.desc or q.click:
                    f.write(f"{q.b} {q.cls}{' 押' if q.click else ''}{'' if q.on else ' 無効'}{' 選' if q.sel or q.checked else ''} | {q.text} | {q.desc}\n")
    print("SHOT", p, len(ns), flush=True)
    emit(p, dump)
    return ns


def emit(p, dump):
    """画像を小さくしてログへも書く（成果物を開けない所から見るため）。"""
    import base64, io
    from PIL import Image
    try:
        im = Image.open(p + ".png").convert("RGB"); im.thumbnail((540, 1200)); b = io.BytesIO(); im.save(b, "JPEG", quality=55)
        e = base64.b64encode(b.getvalue()).decode()
        for k in range(0, len(e), 6000): print("IMG|%s|%s" % (os.path.basename(p), e[k:k + 6000]), flush=True)
    except Exception as x: print("IMGERR", x)
    if dump:
        for l in open(p + ".txt"): print("UI|%s|%s" % (os.path.basename(p), l.rstrip()))


def find(pat, ns=None, click=False):
    ns = ns if ns is not None else nodes()
    return [q for q in ns if (re.search(pat, q.text) or re.search(pat, q.desc)) and (q.click or not click)]


def tap(pat, i=0, wait=1.5, scroll=0, must=True):
    for k in range(scroll + 1):
        ns = nodes(); h = find(pat, ns)
        if h and (i < 0 or len(h) > i):
            sh("input tap %d %d" % h[i].mid); time.sleep(wait); print("TAP", pat, h[i].b, flush=True); return True
        if k < scroll: swipe()
    print("NOTFOUND", pat, flush=True)
    if must: fails.append("見つからない: " + pat); shot("notfound")
    return False


W, H = 1080, 2400
Y0 = 0.75
def swipe(frac=0.45, y0=None):
    y0 = y0 or Y0; sh(f"input swipe {W//2} {int(H*y0)} {W//2} {int(H*(y0-frac))} 400"); time.sleep(1.2)
def top():
    for _ in range(8): sh(f"input swipe {W//2} {int(H*.35)} {W//2} {int(H*.85)} 300")
    time.sleep(1)
def back(): sh("input keyevent 4"); time.sleep(1.2)


def alive(tag):
    if not sh(f"pidof {PKG}").strip(): fails.append(f"アプリが落ちている: {tag}"); print("DEAD", tag, flush=True)


def load(fixture, edit=None):
    sh(f"settings put global hide_error_dialogs 1; pm grant {PKG} android.permission.POST_NOTIFICATIONS")
    sh(f"am force-stop {PKG}"); d = __import__("json").load(open(f"{FIX}/{fixture}.json"))
    for i, q in enumerate(d["staff"]): q["name"] = "職員%02d" % (i + 1)   # 氏名はログへ出さない
    d["logs"] = []
    for q in d["shifts"]: q["name"] = q["kigou"]
    if edit: edit(d)
    __import__("json").dump(d, open("/tmp/s.json", "w"), ensure_ascii=False); adb("push", "/tmp/s.json", "/data/local/tmp/s.json"); sh("chmod 644 /data/local/tmp/s.json")
    print(sh(f"run-as {PKG} sh -c 'mkdir -p files; rm -f files/*; cp /data/local/tmp/s.json files/magi_autosave.json; ls -l files'"), flush=True)


def start(wait=8):
    print(sh(f"am start -W -n {PKG}/.MainActivity"), flush=True); time.sleep(wait)
    if find("isn't responding"): tap('^Wait$', must=False)


def goto(t):
    """縮んだタブの帯を広げてから移る。"""
    q = [x for x in nodes() if x.b[1] > H * .85 and re.search("^(今月|勤務表|条件|設定)$", x.text)]
    if len(q) == 1: sh("input tap %d %d" % q[0].mid); time.sleep(1.5)
    return tap(f"^{t}$", i=-1)


def page(name, k=6):
    """上から下まで送りながら撮る。"""
    top(); last = None
    for i in range(k):
        ns = shot(f"{name}-{i}"); sig = [(q.text, q.b) for q in ns if q.text]
        if sig == last: break
        last = sig; swipe(0.5)


def tour():
    start(); shot("初回")
    for f in ("oct2026_grid_state",):
        load(f); start(10); alive("起動 " + f); shot("起動")
        for t in ("勤務表", "条件", "設定", "今月"):
            goto(t); alive(t); page(t)


def narrow():
    """幅 360dp・文字 200%。"""
    sh("wm size 1080x2340"); sh("wm density 480"); sh("settings put system font_scale 2.0")
    globals().update(H=2340); load("oct2026_grid_state"); start(10); shot("起動")
    for t in ("勤務表", "条件", "今月", "設定"): goto(t); alive(t); page(t, 5)


def cell():
    load("oct2026_grid_state"); start(10); goto("勤務表"); ns = shot("勤務表")
    for k in range(10): sh(f"input swipe {W//2} {int(H*.35)} {W//2} {int(H*.7)} 250"); time.sleep(1); print("SWIPE", k, bool(find("このセル|変えると必須違反")))
    top()
    for k in range(8):   # 指の動きを 1 つずつ送る＝速く続けて払ってもマスが開かないか
        sh(f"input motionevent DOWN 540 840; input motionevent MOVE 540 960; input motionevent MOVE 540 1200; input motionevent UP 540 1500"); print("SWIPE2", k, bool(find("このセル|変えると必須違反")))
    top(); tap("要確認 .*か所", must=False); shot("絞り込み"); tap("^凡例$", must=False); shot("凡例"); back() if find("閉じる") else None; start(3); goto("勤務表")
    c = [q for q in nodes() if re.search(r"職員\d+さん? .*[0-9]+日|職員\d+ 10/", q.desc + q.text)]
    print("CELLS", len(c), [q.desc for q in c[:12]])
    for q in c[:2]:
        sh("input tap %d %d" % q.mid); time.sleep(5); shot("マス"); tap("詳しく", must=False); shot("マス詳しく")
    start(3); top(); tap("必須.*順に見る|必須違反", must=False); time.sleep(3); shot("順に見る"); tap("次の違反", must=False); time.sleep(3); shot("次の違反")
    start(3); tap("週▶", must=False); shot("次の週"); alive("cell")


def make():
    load("oct2026_grid_state"); start(10); goto("勤務表"); tap("再作成|勤務表をつくる", i=-1); time.sleep(3)
    for k in range(4): shot(f"つくる前{k}"); swipe(0.5)
    if not tap("^(この設定で)?(再作成|勤務表をつくる)$", i=-1): return
    time.sleep(6); shot("作成中")
    for k in range(40):
        time.sleep(15); ns = nodes(); line = " / ".join(q.text for q in ns if re.search(r"経過|回目|残り|必須|やめる|秒", q.text))[:300]; print("RUN", (k + 1) * 15, line, flush=True)
        if k == 3: shot("作成中60秒")
        if k == 6: sh("input keyevent 223"); time.sleep(40); sh("input keyevent 224"); sh("wm dismiss-keyguard"); time.sleep(3); shot("画面を消したあと")
        if k > 3 and not find("やめる", ns): break
    alive("作成後"); shot("作成後"); goto("今月"); page("作成後の今月", 6)


def noti():
    d = sh("dumpsys notification --noredact", t=90); out = []
    for b in d.split("NotificationRecord(")[1:]:
        if PKG not in b[:200]: continue
        g = lambda k: (re.search(k + r"=(?:String |SpannableString )?\(?([^\n]*)", b) or [0, ""])[1].strip()
        out.append(g("android.title") + " | " + g("android.text"))
    return out


def begin_bg():
    load("oct2026_grid_state"); start(10); goto("勤務表"); tap("再作成|勤務表をつくる", i=-1); time.sleep(3)
    ok = tap("閉じてもつくり続ける", i=-1, scroll=4); time.sleep(5); shot("始めた直後"); return ok


def bg():
    """アプリを閉じて最後まで。通知の時間が進むか。画面は消したまま。"""
    if not begin_bg(): return
    sh("input keyevent 3"); time.sleep(2); sh("input keyevent 223")
    for k in range(32):
        time.sleep(20); nn = noti(); print("RUN", (k + 1) * 20, nn, "wake=" + (re.search(r"mWakefulness=(\w+)", sh("dumpsys power")) or [0, "?"])[1], flush=True)
        if any(re.search("できました|つくれません|終わりました|結果", x) for x in nn): break
    sh("input keyevent 224"); sh("wm dismiss-keyguard"); time.sleep(2); sh("cmd statusbar expand-notifications"); time.sleep(2); shot("通知"); sh("cmd statusbar collapse")
    start(12); shot("開き直し"); page("開き直した今月", 6); print("RUN 後の通知", noti())
    goto("設定"); tap("操作ログ|^ログ", must=False, scroll=5); shot("ログ")


def bgkill():
    """途中でアプリが止められたあと、入力と途中の表が戻るか。"""
    if not begin_bg(): return
    time.sleep(100); print("RUN 止める前", noti()); print(sh(f"run-as {PKG} ls -l files"))
    pid = sh(f"pidof {PKG}").strip(); print("kill", pid, sh(f"run-as {PKG} kill -9 {pid}")); time.sleep(4)
    print("RUN 止めた直後 pid=", sh(f"pidof {PKG}").strip(), noti()); start(10); shot("開き直し"); print("RUN", noti()); page("今月", 4)
    time.sleep(20); shot("しばらくあと"); print("RUN", noti())


def bgstop():
    """［やめる］で通知が消えるか・始める前の表に戻るか。"""
    if not begin_bg(): return
    time.sleep(40); print("RUN 止める前", noti()); ok = tap("^■? ?やめる$", i=-1); time.sleep(3); shot("やめた直後")
    for k in range(6): print("RUN やめたあと", k * 10, noti(), flush=True); time.sleep(10)
    shot("やめて1分"); sh("input keyevent 3"); time.sleep(3); start(8); shot("開き直し"); print("RUN", noti())


def files():
    """機内モードで保存・開き直し・取り消し・CSV。"""
    sh("cmd connectivity airplane-mode enable"); load("oct2026_grid_state"); start(10); goto("設定"); page("設定", 5); top()
    tap("^データを保存する$", scroll=4); time.sleep(4); shot("保存先"); tap("^(SAVE|Save|保存)$", i=-1); time.sleep(4); shot("保存後")
    print(sh("ls -l /sdcard/Download /sdcard/Documents")); f = sh("ls /sdcard/Download/*.json").split()
    if f and f[0].startswith("/"):
        a = adb("exec-out", "cat " + f[0], raw=True); print("RUN 保存", f[0], len(a)); open(OUT + "/saved.json", "wb").write(a)
    tap("^データを開く$", scroll=4); time.sleep(4); shot("開く"); back(); back() if not find("^データを開く$") else None; time.sleep(2); shot("開くをやめた")
    tap("^データを開く$", scroll=4); time.sleep(4)
    if tap("^magi_state.*", i=-1, must=False): time.sleep(6); shot("開いた")
    goto("設定"); top(); tap("^CSVを書き出す$", scroll=4); shot("CSVの種類"); tap("^\u3000勤務表$"); time.sleep(3); shot("CSV保存先"); tap("^(SAVE|Save|保存)$", i=-1, must=False); time.sleep(4); shot("CSV保存後")
    c = [x for x in sh("ls /sdcard/Download/*.csv").split() if x.startswith("/")]; print("RUN CSV", c)
    if not c: return
    t = adb("exec-out", f"cat '{c[0]}'", raw=True); print("RUN CSVの頭", t[:300]); L = t.split(b"\r\n" if b"\r\n" in t else b"\n")
    x = L[3].split(b","); x[2] = b'"' + x[2]; L[3] = b",".join(x); open("/tmp/broken.csv", "wb").write(b"\r\n".join(L)); adb("push", "/tmp/broken.csv", "/sdcard/Download/broken.csv")
    sh("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/broken.csv"); goto("設定"); top()
    tap("^CSVを取り込む$", scroll=4); time.sleep(2); shot("取り込み"); tap("^\u3000勤務表$", must=False); time.sleep(4); shot("CSVを選ぶ"); tap("^broken", i=-1, must=False); time.sleep(4); tap("^勤務表（重ね合わせ）$"); time.sleep(5); shot("壊れたCSV"); swipe(0.3); shot("壊れたCSVの続き"); tap("キャンセル|やめる|閉じる", i=-1, must=False); time.sleep(2); shot("やめたあと")


def cause():
    """違反の原因から直す所へ移り、戻る。カレンダーの行き来で選んだ日が残る。"""
    load("oct2026_grid_state"); start(10)
    for k in range(3):
        ns = nodes(); h = [q for q in find("勤務を見る|禁止の並び \\d+件|希望の前日の禁止 \\d+件", ns) if q.b[1] < H * .8]
        if h: break
        swipe(0.3)
    print("RUN 札", [(q.text, q.b) for q in h])
    if tap("禁止の並び \\d+件", scroll=2): time.sleep(2); shot("禁止の並びを押した"); tap("元の確認へ戻る", must=False); time.sleep(2); shot("戻った")
    if tap("^勤務を見る$", scroll=3, must=False): time.sleep(3); shot("勤務を見る")
    ns = nodes(); print("RUN 移った先", [q.text for q in ns if q.text][:12]); start(3); goto("条件"); top(); swipe(0.3); tap("^6$", i=0, must=False); time.sleep(2); shot("希望の日を選んだ"); tap("必要人数 例外", must=False); time.sleep(2); shot("必要人数"); tap("^希望 \\d+人", must=False); time.sleep(2); shot("希望へ戻った")
    for t in ("職員管理", "年間マスター"): top(); tap(t, must=False); time.sleep(2); page(t, 5)


def long():
    """とても長い氏名・多いシフト（20 種）。"""
    def e(d):
        d["staff"][0]["name"] = "とてもながい名前の職員フランチェスカ・アレクサンドラ"; d["staff"][1]["name"] = "五文字職員"
        n0 = len(d["shifts"])
        for i in range(10):
            d["shifts"].append({"name": "追加%d" % i, "kigou": "Z%d" % i, "need1": "", "need2": ""})
            for r in d["groupShift"]: r.append(1 if isinstance(r[0], int) else r[0])
            for r in d["groupShiftApt"]: r.append(r[0].__class__())
        for i in range(10): d["schedule"][2][10 + i] = n0 + i
    load("oct2026_grid_state", e); start(10); alive("長い名前"); shot("今月"); goto("勤務表"); shot("勤務表"); tap("週▶", must=False); tap("週▶", must=False); shot("多いシフト"); alive("多いシフト")
    top(); page("勤務表の下", 5)
    goto("今月"); goto("勤務表"); q = find("職員フランチェスカ"); print("RUN 長い名前", len(q))
    q = [z for z in nodes() if re.search("アレクサンドラ 10/", z.desc)]
    if q: sh("input tap %d %d" % q[0].mid); time.sleep(3); shot("長い名前のマス"); tap("詳しく", must=False); shot("長い名前のマスの詳しく")
    sh("wm density 540"); start(6); goto("勤務表"); shot("幅320"); sh("settings put system font_scale 1.3"); start(6); shot("幅320文字130"); goto("条件"); shot("幅320条件"); goto("今月"); shot("幅320今月")


def golden():
    """必須 0 件になるデータで作り、仕上げの試し・他の案・配る前まで。"""
    load("golden_state"); start(10); shot("今月"); goto("勤務表"); tap("再作成|勤務表をつくる", i=-1); time.sleep(3)
    if not tap("^(この設定で)?(再作成|勤務表をつくる)$", i=-1, scroll=5): return
    for k in range(36):
        time.sleep(15); ns = nodes()
        if k > 3 and not find("やめる", ns): break
    print("RUN 秒", (k + 1) * 15); shot("作成後"); goto("今月"); page("作成後の今月", 7)
    top()
    if tap("^開く$|^他の案", i=-1, scroll=6, must=False): time.sleep(3); shot("他の案"); swipe(0.3); shot("他の案の続き")
    if tap("この案|選ぶ|使う|置き換え", i=0, must=False): time.sleep(3); shot("案を選んだ"); tap("キャンセル|やめる", must=False); time.sleep(2)
    top()
    if tap("要調整を減らせるか試す", scroll=9, must=False):
        t = time.time(); time.sleep(5); shot("試している")
        while time.time() - t < 240 and find("やめる", nodes()): time.sleep(8)
        print("RUN 試しにかかった秒", int(time.time() - t)); shot("試したあと")


def notidbg():
    """進み具合の通知（会話バブル）が出ない理由を見る。"""
    print(sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS; dumpsys package {PKG} | grep -i -A0 POST_NOTIF; cmd appops get {PKG} POST_NOTIFICATION"))
    adb("logcat", "-c")
    if not begin_bg(): return
    time.sleep(25); print("RUN", noti()); d = sh("dumpsys notification --noredact", t=90); k = d.find("AppSettings: " + PKG)
    print("\n".join("DBG " + l[:260] for l in d.split("\n") if PKG in l or "magi_optimize" in l)[:9000]); print("DBG2", d[k:k + 1500])
    log = adb("logcat", "-d", t=120); print("\n".join("DBG3 " + l[:300] for l in log.split("\n") if re.search("otification|ubble|hortcut", l) and re.search("magi|4103|4102", l, re.I))[:8000])
    shot("いま"); sh("cmd statusbar expand-notifications"); time.sleep(2); shot("通知")


def rotrun():
    """作成中に横向き・ほかのアプリへ移る。終わったあと、原因から直す所へ移って戻る。"""
    load("oct2026_grid_state"); sh("settings put system accelerometer_rotation 0"); start(10); goto("勤務表"); tap("再作成|勤務表をつくる", i=-1); time.sleep(3)
    if not tap("^(この設定で)?(再作成|勤務表をつくる)$", i=-1, scroll=4): return
    time.sleep(30); sh("settings put system user_rotation 1"); time.sleep(6); globals().update(W=2400, H=1080); shot("作成中の横向き"); print("RUN 横向き", bool(find("やめる|組んでいます")))
    sh("settings put system user_rotation 0"); time.sleep(4); globals().update(W=1080, H=2400); print("RUN 縦", bool(find("やめる|組んでいます")))
    sh("input keyevent 3"); time.sleep(60); start(4); shot("ほかのアプリから戻った"); goto("今月"); shot("作成中の今月")
    for k in range(30):
        ns = nodes()
        if not find("やめる|組んでいます", ns): break
        time.sleep(12)
    print("RUN 終わり", [q.text for q in find("作成が終わ|秒で終え|必須", ns)][:4]); alive("作成後"); top()
    time.sleep(25)
    for k in range(20):
        h = [q for q in find("必須違反の原因") if q.b[1] < H * .6]
        if h: break
        swipe(0.35)
    ns = shot("必須違反の原因"); c = [q for q in ns if q.text and h and q.b[1] > h[0].b[3] and q.b[3] < H * .86 and re.search("希望|必要人数|上限|並び|担当|\\d+/\\d+", q.text)]
    print("RUN 原因の行", [q.text[:60] for q in c])
    for q in c[:6]:
        sh("input tap %d %d" % q.mid); time.sleep(3); ns = nodes(); r = find("元の確認へ戻る", ns); print("RUN 押した", q.text[:60], "→", [z.text for z in ns if z.text][:10], "戻る帯", bool(r))
        if r: shot("直す所"); tap("元の確認へ戻る"); time.sleep(3); shot("戻った"); break
    top(); tap("^他の案", scroll=6, must=False); time.sleep(3); shot("他の案"); swipe(0.3); shot("他の案の続き")


def misc():
    """横向き・右から左・低電力。"""
    load("oct2026_grid_state"); sh("settings put system accelerometer_rotation 0"); start(10); goto("勤務表"); sh("settings put system user_rotation 1"); time.sleep(4); alive("横向き")
    globals().update(W=2400, H=1080)
    for t in ("勤務表", "今月", "条件"): goto(t); shot("横向き" + t, True)
    sh("settings put system user_rotation 0"); time.sleep(3); globals().update(W=1080, H=2400); shot("縦に戻した")
    sh("settings put global debug.force_rtl 1"); sh("setprop debug.force_rtl 1"); sh(f"am force-stop {PKG}"); start(8)
    for t in ("今月", "勤務表", "条件", "設定"): goto(t); shot("右から左" + t)


def rtl():
    """アプリの言語だけを右から左の言語にする。"""
    load("oct2026_grid_state"); print("RUN", sh(f"cmd locale set-app-locales {PKG} --user 0 --locales ar; cmd locale get-app-locales {PKG} --user 0")); start(10); alive("右から左")
    for t in ("今月", "勤務表", "条件", "設定"): goto(t); shot("右から左" + t)
    goto("勤務表"); tap("週▶", must=False); shot("右から左の次の週")


def mid():
    """よくある大きめの文字（130%）と幅 320dp。"""
    load("oct2026_grid_state")
    for n, d, f in (("411文字130", 420, 1.3), ("360文字130", 480, 1.3), ("320", 540, 1.0), ("320文字130", 540, 1.3)):
        sh(f"wm density {d}; settings put system font_scale {f}"); start(9)
        for t in ("今月", "勤務表", "条件"): goto(t); shot(n + t)
        goto("勤務表"); q = [z for z in nodes() if re.search("職員02.*10/2", z.desc)]
        if q: sh("input tap %d %d" % q[0].mid); time.sleep(3); shot(n + "マス"); back()


def rest():
    """ルールの期間と数、集計が週送りに合わせて動くこと、作成の途中の件数。"""
    load("oct2026_grid_state"); start(10); goto("条件"); top(); tap("年間マスター"); time.sleep(2)
    tap("^⑤", scroll=6); time.sleep(2); page("並びと期間", 4)
    ns = nodes(); print("RUN 欄", [q.text for q in ns if q.text][:60])
    if tap("^休：7日で|^休：", scroll=4, must=False): time.sleep(2); shot("ルールを開いた"); swipe(0.3); shot("ルールの続き"); tap("^[+＋]$", i=0, must=False); time.sleep(1); shot("数を増やした")
    if False and tap("^(期間|\\d+日|7日).*", i=0, scroll=4, must=False): time.sleep(2); shot("期間を押した")
    start(8); goto("勤務表"); last = ""
    last = ""
    for k in range(0):
        time.sleep(6); ns = nodes(); t = [q.text for q in ns if "組んでいます" in q.text and "残り" in q.text]
        if t and t[0] != last: last = t[0]; print("RUN 途中", k, t[0])
        if k > 5 and not find("やめる", ns): break
    shot("作成後"); goto("勤務表"); top()
    for k in range(8):
        if find("^日別$|日別"): break
        swipe(0.3)
    shot("集計"); tap("日別", must=False); time.sleep(2); swipe(0.25); shot("日別"); tap("週▶", must=False); time.sleep(2); shot("日別の次の週")


def rule():
    """期間の制約の行を開き、期間を選び、数を ＋ で増やす。"""
    load("oct2026_grid_state"); start(10); goto("条件"); top(); tap("年間マスター"); time.sleep(2); tap("^⑤", scroll=6); time.sleep(2)
    tap("7日で", scroll=6); time.sleep(3); ns = shot("ルールを開いた"); print("RUN", [(q.text or q.desc, q.b) for q in ns if q.text or q.desc][-40:])
    for t in ("^[+＋]$|増やす", "^14日|^10日|^5日|日間", "^14日|^10日"): tap(t, i=-1, must=False); time.sleep(2); shot("押した")
    ns = nodes(); print("RUN", [(q.text or q.desc) for q in ns if q.text or q.desc][-40:])


def period():
    """指定シフト以外の日の期間を押して選ぶ。"""
    load("oct2026_grid_state"); start(10); goto("条件"); top(); tap("年間マスター"); time.sleep(2); tap("^④", scroll=6); time.sleep(2)
    for k in range(8):
        h = [q for q in find("^指定シフト以外の日") if q.b[1] < H * .55]
        if h: break
        swipe(0.2)
    shot("節"); a = [q for q in find("追加する") if h and q.b[1] > h[0].b[1]]
    if a: sh("input tap %d %d" % a[0].mid); time.sleep(3)
    shot("追加"); tap("期間|^毎週", i=-1, must=False); time.sleep(2); shot("期間を押した"); print("RUN", [(q.text or q.desc) for q in nodes() if q.text or q.desc])
    for t in ("^第2週", "^第3週", "^14$", "^16$"): tap(t, i=-1, must=False, scroll=1); time.sleep(1); shot("選んだ")
    print("RUN", [(q.text or q.desc) for q in nodes() if q.text or q.desc])


def cells(): return sorted(q.desc for q in nodes() if re.search("職員\\d+ 10/", q.desc))
def texts(): return [q.text for q in nodes() if q.text.strip()]


def stop2():
    """［やめる］のあと、始める前の表に戻り、理由が出るか。"""
    load("oct2026_grid_state"); start(10); goto("勤務表"); a = cells(); goto("今月"); goto("勤務表"); tap("再作成|勤務表をつくる", i=-1); time.sleep(3)
    tap("閉じてもつくり続ける", i=-1, scroll=4); time.sleep(75); tap("^■? ?やめる$", i=-1, wait=.3); print("RUN 直後", texts()[-25:]); shot("直後"); time.sleep(6); b = cells(); print("RUN 前と同じ", a == b, len(a), len(b), sum(x != y for x, y in zip(a, b)))
    goto("今月"); print("RUN 今月", texts()[:40]); shot("今月"); sh(f"input keyevent 3; am force-stop {PKG}"); start(10); goto("勤務表"); c = cells(); print("RUN 開き直しも同じ", a == c); goto("今月"); print("RUN 今月2", texts()[:40]); shot("開き直した今月")


def bg2():
    """閉じて作った回の、根拠と原因の表示・所要時間。"""
    if not begin_bg(): return
    sh("input keyevent 3"); time.sleep(300)
    for k in range(12):
        if any(re.search("できました|つくれません", x) for x in noti()): break
        time.sleep(10)
    start(45); goto("今月"); page("今月", 9); print("RUN", [t for n in sorted(os.listdir(OUT)) if n.endswith(".txt") and "今月" in n for t in open(OUT + "/" + n).read().split("\n") if re.search("根拠|必須違反の原因|代行で|作成が終わ|秒で", t)])
    goto("設定"); tap("詳細設定", scroll=6, must=False); time.sleep(1); tap("操作ログ|ログを見る|ログ", scroll=5, must=False); time.sleep(2); shot("ログ"); print("RUN ログ", [t for t in texts() if re.search("所要|経過|秒|ms", t)][:10])


def causes2():
    """幅 360dp。原因の札を種類ごとに押す・下のバーのボタン・マスからの変更案。"""
    sh("wm density 480"); load("oct2026_grid_state"); start(10); goto("勤務表"); tap("再作成|勤務表をつくる", i=-1); time.sleep(3); tap("^(この設定で)?(再作成|勤務表をつくる)$", i=-1, scroll=5)
    for k in range(40):
        time.sleep(12)
        if k > 5 and not find("やめる"): break
    time.sleep(30); shot("勤務表の下のバー"); print("RUN 下のバー", [(q.text, q.b) for q in nodes() if q.b[1] > H * .78 and q.text])
    q = [z for z in nodes() if re.search("職員03.*10/1[^0-9]", z.desc)]
    if q: sh("input tap %d %d" % q[0].mid); time.sleep(3); tap("変更案を探す", must=False); time.sleep(12); shot("変更案"); print("RUN 変更案", texts()[-30:]); back()
    seen = set()
    for r in range(7):
        start(3); goto("今月"); top(); hit = None
        for k in range(16):
            ns = nodes(); h = find("^必須違反の原因", ns)
            if h or k > 3:
                for q in ns:
                    m = re.search("Cｵ|Dﾃ|並び|必要人数|人数|上限|担当|→", q.text)
                    if m and q.b[1] < H * .72 and q.b[1] > H * .1 and re.search("必要|上限|→|並び", q.text) and q.text not in seen and (not h or q.b[1] > h[0].b[3]) and k and len(q.text) < 30: hit = q; break
            if hit: break
            swipe(0.3)
        if not hit: break
        seen.add(hit.text); sh("input tap %d %d" % hit.mid); time.sleep(3); t = texts(); print("RUN 押した", hit.text, "→", t[:9], "帯", "元の確認へ戻る" in t); shot("札%d" % r)


def _allhands(fixture, group):
    """作成 → 今月タブの札で試す → やめる → この表にする → 元に戻す。"""
    bs = dict(l.split() for l in open("tools/device/boards.txt"))
    def e(d):
        d["schedule"] = [[int(x) for x in r.split(".")] for r in bs[fixture].split("/")]
        d["consAllHands"] = [dict(groupKigou=group, shifts=["休", "有"], period="毎週", days="1")]
    load(fixture, e); start(12); goto("勤務表"); tap("再作成|勤務表をつくる", i=-1); time.sleep(3)
    if not tap("^(この設定で)?(再作成|勤務表をつくる)$", i=-1, scroll=8): return
    for k in range(50):
        time.sleep(12)
        if k > 4 and not find("やめる"): break
    time.sleep(20); print("RUN 作成の秒", (k + 1) * 12); goto("今月"); top(); shot("作成後")
    for k in range(20):
        if find("^全員がそろう日を増やすと$"): break
        swipe(0.3)
    else: fails.append("札が無い"); page("今月全体", 9); return
    swipe(0.25); ns = shot("試す前"); h = find("^全員がそろう日を増やすと$", ns); y = h[0].b[1] if h else 0
    t = [q for q in find("^試す$", ns) if q.b[1] > y]
    for k in range(4):   # 大きな文字では札の説明が 1 画面に入らない
        if t: break
        swipe(0.25); ns = shot("試す前の続き"); h = find("^全員がそろう日を増やすと$|そろわない期間が", ns); y = h[-1].b[1] if h else 0
        t = [q for q in find("^試す$", ns) if q.b[1] > y]
    if not t: fails.append("試すボタンが見えない"); return
    sh("input tap %d %d" % t[0].mid); t0 = time.time(); time.sleep(6); shot("試している")
    while time.time() - t0 < 300 and find("^試しています", nodes()): time.sleep(2)
    print("RUN 秒", int(time.time() - t0)); shot("試したあと"); alive("試したあと"); swipe(0.3); shot("試したあとの下")
    if not tap("^この表にする$", scroll=3): return
    shot("確認の札"); tap("^やめる$"); shot("やめたあと")
    tap("^この表にする$", scroll=1); tap("^この表にする$", i=-1, wait=6); shot("替えたあと"); alive("替えたあと")
    goto("勤務表"); shot("勤務表"); tap("元に戻す", wait=3); shot("元に戻したあと")
    goto("今月"); time.sleep(2)
    for k in range(20):
        if find("^全員がそろう日を増やすと$"): break
        swipe(0.3)
    swipe(0.25); shot("元に戻したあとの札"); alive("最後")


def ah_a(): _allhands("sept2026_state", "G0")
def ah_b(): _allhands("blocked_covu_state", "べ")
def ah_a_big():
    """幅 360dp・文字 200%。"""
    sh("wm size 1080x2340"); sh("wm density 480"); sh("settings put system font_scale 2.0"); globals().update(H=2340, Y0=0.6); _allhands("sept2026_state", "G0")


def _range(fixture, make):
    """（作成 →）今月タブの札で試す → やめる → この表にする → 元に戻す。"""
    T = "^上限超過・下限割れを減らすと$"
    bs = dict(l.split() for l in open("tools/device/boards.txt"))
    def e(d): d["schedule"] = [[int(x) for x in r.split(".")] for r in bs[fixture].split("/")]
    load(fixture, e); start(12)
    if make:
        goto("勤務表"); tap("再作成|勤務表をつくる", i=-1); time.sleep(3)
        if not tap("^(この設定で)?(再作成|勤務表をつくる)$", i=-1, scroll=8): return
        for k in range(50):
            time.sleep(12)
            if k > 4 and not find("やめる"): break
        time.sleep(20); print("RUN 作成の秒", (k + 1) * 12)
    goto("今月"); top(); shot("今月")
    def seek():
        for k in range(24):
            if find(T): return True
            swipe(0.3)
    if not seek(): fails.append("札が無い"); page("今月全体", 9); return
    t = []
    for k in range(6):   # 大きな文字では札の説明が 1 画面に入らない
        ns = shot("試す前"); h = find("回数が個人の上限・下限から|" + T, ns); y = h[-1].b[1] if h else 0
        t = [q for q in find("^試す$", ns) if q.b[1] > y and q.b[3] < H * .86]
        if t: break
        swipe(0.2)
    if not t: fails.append("試すボタンが見えない"); return
    sh("input tap %d %d" % t[0].mid); t0 = time.time(); time.sleep(6); shot("試している"); last = ""
    while time.time() - t0 < 420:
        p = find("^試しています", nodes())
        if not p: break
        if p[0].text != last: last = p[0].text; print("RUN", int(time.time() - t0), last, flush=True)
        time.sleep(1)
    print("RUN 秒", int(time.time() - t0)); alive("試したあと")
    if not find(T): sh(f"input swipe {W//2} {int(H*.4)} {W//2} {int(H*.75)} 400"); time.sleep(1)
    for k in range(5): shot("試したあと"); swipe(0.25)
    if tap("^ほかの \\d+か所も見る$", must=False): shot("残りも見る")
    top(); seek()
    if not tap("^この表にする$", scroll=5): return
    shot("確認の札"); tap("^やめる$", i=-1); shot("やめたあと")
    tap("^この表にする$", scroll=2); tap("^この表にする$", i=-1, wait=6); shot("替えたあと"); alive("替えたあと")
    goto("勤務表"); shot("勤務表"); tap("元に戻す", wait=3); shot("元に戻したあと")
    goto("今月"); time.sleep(2); top(); seek(); swipe(0.2); shot("元に戻したあとの札"); alive("最後")


def rf_oct(): _range("oct2026_grid_state", False)
def rf_sept(): _range("sept2026_state", True)
def rf_big():
    """幅 360dp・文字 200%。"""
    sh("wm size 1080x2340"); sh("wm density 480"); sh("settings put system font_scale 2.0"); globals().update(H=2340, Y0=0.6); _range("oct2026_grid_state", False)


SC = {k: v for k, v in globals().items() if callable(v) and v.__module__ == "__main__"}
try:
    m = re.search(r"(\d+)x(\d+)", sh("wm size")); W, H = map(int, m.groups())
    print("画面", W, H, sh("wm density").strip(), sh("getprop ro.product.cpu.abilist").strip(), flush=True)
    SC[sys.argv[1]]()
except Exception:
    traceback.print_exc(); fails.append("道具の例外"); shot("exception", dump=False)
log = adb("logcat", "-d", t=120)
open(f"{OUT}/logcat.txt", "w").write("\n".join(l for l in log.split("\n") if re.search(r"magi|AndroidRuntime|FATAL|ANR|Choreographer|DEBUG  ", l, re.I)))
print("FAILS", len(fails)); [print("  -", f) for f in fails]
for l in log.split("\n"):
    if "FATAL EXCEPTION" in l or "ANR in com.magi" in l or "Fatal signal" in l: print("CRASH", l)
