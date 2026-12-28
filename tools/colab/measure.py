#!/usr/bin/env python3
"""Colab で測定を回す（`measure.ipynb` から呼ぶ）。終わった組は出力先に残り、もう一度動かすと続きから始まる。

使い方: measure.py <出力先> <測定の名前> <データを , で> <種を 169-180 の形で。180-169 なら後ろから> <秒> <形を / で> [何分で新しい組を始めるのをやめるか=660]
測定の名前は tools/loop/results/ のフォルダー名（中の run.sh を使う）。
"""
import glob, os, subprocess, sys, time

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
WORK = os.environ.get('MAGI_COLAB_WORK', '/content/magi')
LIBS = os.path.expanduser('~/.cache/magi-host-libs')
KT, KX = 'org/jetbrains/kotlin', 'org/jetbrains/kotlinx'
JARS = [f'{KT}/{n}/2.3.21/{n}-2.3.21.jar' for n in (
    'kotlin-compiler-embeddable', 'kotlin-stdlib', 'kotlin-script-runtime', 'kotlin-reflect', 'kotlin-daemon-embeddable')] + [
    'org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar', 'org/jetbrains/annotations/13.0/annotations-13.0.jar',
    f'{KX}/kotlinx-coroutines-core-jvm/1.8.1/kotlinx-coroutines-core-jvm-1.8.1.jar', 'org/json/json/20240303/json-20240303.jar']
MIRRORS = ['https://maven-central.storage-download.googleapis.com/maven2/', 'https://repo1.maven.org/maven2/']


def sh(cmd, **kw):
    return subprocess.run(cmd, check=True, **kw)


def fetch(urls, path):
    if os.path.exists(path):
        return
    for u in urls:
        if subprocess.run(['curl', '-sSfL', '--retry', '5', '-o', path + '.part', u]).returncode == 0:
            os.replace(path + '.part', path)
            return
    sys.exit(f'取得できませんでした: {urls[0]}')


def ortools():
    found = glob.glob(f'{WORK}/ort/or-tools*')
    if found:
        return found[0]
    ver = dict(l.strip().split('=', 1) for l in open('/etc/os-release') if '=' in l)['VERSION_ID'].strip('"')
    os.makedirs(f'{WORK}/ort', exist_ok=True)
    fetch([f'https://github.com/google/or-tools/releases/download/v9.12/or-tools_amd64_ubuntu-{ver}_cpp_v9.12.4544.tar.gz'], f'{WORK}/ortools.tgz')
    sh(['tar', 'xzf', f'{WORK}/ortools.tgz', '-C', f'{WORK}/ort'])
    return glob.glob(f'{WORK}/ort/or-tools*')[0]


def java():
    if subprocess.run('javac -version 2>&1 | grep -qE "javac (2[1-9])"', shell=True).returncode == 0:
        return
    sh('apt-get -qq update && apt-get -qq install -y openjdk-21-jdk-headless > /dev/null', shell=True)
    # Colab には古い Java が先に入っているので、21 を選び直す。
    home = glob.glob('/usr/lib/jvm/java-21-openjdk-*')[0]
    os.environ['PATH'] = f'{home}/bin:' + os.environ['PATH']


def main():
    out, name, data, seeds, sec, arms = sys.argv[1:7]
    limit = time.time() + 60 * float(sys.argv[7] if len(sys.argv) > 7 else 660)
    run = f'{ROOT}/tools/loop/results/{name}/run.sh'
    if not os.path.exists(run):
        sys.exit(f'測定がありません: {name}')
    out = os.path.join(out, name)
    os.makedirs(out, exist_ok=True); os.makedirs(LIBS, exist_ok=True); os.makedirs(WORK, exist_ok=True)
    print(f'準備中（約 4 分）。機械のコア数 {os.cpu_count()}', flush=True)
    java()
    for j in JARS:
        fetch([m + j for m in MIRRORS], f'{LIBS}/{os.path.basename(j)}')
    o = ortools()
    env = dict(os.environ, WORK=f'{WORK}/build')
    built = subprocess.run(['bash', run, o], env=dict(env, MAGI_BUILD='1'), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    if built.returncode:
        sys.exit('ビルドに失敗しました\n' + built.stdout[-3000:])
    a, b = (seeds.split('-') * 2)[:2]
    a, b = int(a), int(b)
    pairs = [(f, s) for s in (range(a, b + 1) if a <= b else range(a, b - 1, -1)) for f in data.split(',')]
    todo = [p for p in pairs if not os.path.exists(f'{out}/{p[0]}_{p[1]}.log')]
    print(f'全部で {len(pairs)} 組、残り {len(todo)} 組。1 組は約 {(int(sec) + 25) * len(arms.split("/")) // 60 + 1} 分', flush=True)
    for n, (f, s) in enumerate(todo, 1):
        if time.time() > limit:
            print('時間の上限に近いので止めます。もう一度動かすと続きから始まります。')
            return
        t = time.time()
        r = subprocess.run(['bash', run, o, f, str(s), sec, arms], env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        if r.stdout.count('\nRUN,') + r.stdout.startswith('RUN,') != len(arms.split('/')):
            sys.exit(f'{f} の種 {s} が失敗しました\n' + r.stdout[-3000:])
        tmp = f'{out}/{f}_{s}.part'
        with open(tmp, 'w') as w:
            w.write(f'MACHINE,colab,{os.cpu_count()}\n' + r.stdout)
        os.replace(tmp, f'{out}/{f}_{s}.log')
        print(f'{n}/{len(todo)} {f} 種 {s} 完了（{(time.time() - t) / 60:.1f} 分）', flush=True)
    print('すべて終わりました。')


if __name__ == '__main__':
    main()
