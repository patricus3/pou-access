#!/usr/bin/env python3
"""
Builds Pou Access without Gradle.

  python build.py            everything
  python build.py runtime    build/pou-access.dex  (the accessibility layer added to the game)
  python build.py pc         build/pc/             (PC patcher, for testing)
  python build.py app        build/pou-access.apk  (the phone app: downloads, patches and installs Pou)
  python build.py patch GAME.apk   patch an APK on the PC into build/patched/ (signed with work/pc-key)

Needs: JDK (javac, java, keytool) and the Android SDK (platforms/android-36, build-tools with aapt2, d8,
zipalign and apksigner). ARSCLib is in libs/. The phone app is signed with work/pou-access-app.jks
(created on first build): keep it, or the app can no longer be updated on people's phones.
"""
import json
import os
import secrets
import shutil
import subprocess
import sys
import zipfile

APP_VERSION = '0.1.2'
VERSION_CODE = 3  # raise with every release
MIN_SDK, TARGET_SDK = 29, 34

HERE = os.path.dirname(os.path.abspath(__file__))
B = os.path.join(HERE, 'build')
SDK = next(p for p in [os.environ.get('ANDROID_HOME'), os.environ.get('ANDROID_SDK_ROOT'),
                       os.path.join(os.environ.get('LOCALAPPDATA', ''), 'Android', 'Sdk')]
           if p and os.path.isfile(os.path.join(p, 'platforms', 'android-36', 'android.jar'))
           and os.path.isdir(os.path.join(p, 'build-tools')))
BT = os.path.join(SDK, 'build-tools', sorted(os.listdir(os.path.join(SDK, 'build-tools')))[-1])
ANDROID_JAR = os.path.join(SDK, 'platforms', 'android-36', 'android.jar')
EXE = '.exe' if os.name == 'nt' else ''
BAT = '.bat' if os.name == 'nt' else ''
ARSCLIB = os.path.join(HERE, 'libs', 'ARSCLib-1.3.5.jar')
KEY = os.path.join(HERE, 'work', 'pou-access-app.jks')
KEYCONF = os.path.join(HERE, 'work', 'pou-access-app.json')
DEX = os.path.join(B, 'pou-access.dex')


def run(cmd):
    p = subprocess.run(cmd, capture_output=True, text=True)
    if p.returncode != 0:
        sys.exit('FAILED: ' + ' '.join(cmd) + '\n' + p.stdout + p.stderr)
    return p.stdout


def java_files(*dirs):
    return [os.path.join(r, f) for d in dirs for r, _, fs in os.walk(d) for f in fs if f.endswith('.java')]


def class_files(d):
    return [os.path.join(r, f) for r, _, fs in os.walk(d) for f in fs if f.endswith('.class')]


def fresh(d):
    shutil.rmtree(d, ignore_errors=True)
    os.makedirs(d)
    return d


def arsclib():
    """ARSCLib (Apache 2.0, edits the game's manifest and resources): downloaded once from Maven Central."""
    if not os.path.isfile(ARSCLIB):
        import urllib.request
        os.makedirs(os.path.dirname(ARSCLIB), exist_ok=True)
        print('downloading ARSCLib 1.3.5')
        urllib.request.urlretrieve('https://repo1.maven.org/maven2/io/github/reandroid/ARSCLib/1.3.5/ARSCLib-1.3.5.jar', ARSCLIB)
    return ARSCLIB


def apksig_jar():
    """The apksig library (APK signing/verifying) ships inside the SDK's apksigner.jar."""
    out = os.path.join(B, 'apksig.jar')
    if not os.path.isfile(out):
        os.makedirs(B, exist_ok=True)
        with zipfile.ZipFile(os.path.join(BT, 'lib', 'apksigner.jar')) as z, zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as o:
            for i in z.infolist():
                if i.filename.startswith('com/android/apksig/') and i.filename.endswith('.class'):
                    o.writestr(i.filename, z.read(i))
    return out


def gen_build_info():
    gen = fresh(os.path.join(B, 'gen'))
    os.makedirs(os.path.join(gen, 'pouaccess'))
    os.makedirs(os.path.join(gen, 'live', 'posix', 'pouaccess'))
    with open(os.path.join(gen, 'pouaccess', 'Version.java'), 'w') as f:
        f.write('package pouaccess;\nfinal class Version { static final String NAME = "%s"; }\n' % APP_VERSION)
    with open(os.path.join(gen, 'live', 'posix', 'pouaccess', 'BuildInfo.java'), 'w') as f:
        f.write('package live.posix.pouaccess;\npublic final class BuildInfo { public static final String VERSION = "%s"; }\n' % APP_VERSION)
    gen_i18n(gen)
    return gen


def gen_i18n(gen):
    """runtime/i18n/LANG.tsv ("English TAB translation" lines) -> pouaccess/I18nData.java."""
    d = os.path.join(HERE, 'runtime', 'i18n')
    langs = {}
    if os.path.isdir(d):
        for f in sorted(os.listdir(d)):
            if f.endswith('.tsv'):
                with open(os.path.join(d, f), encoding='utf-8') as fh:
                    lines = [l.rstrip('\r\n') for l in fh if '\t' in l and not l.startswith('#')]
                langs[f[:-4]] = '\n'.join(lines)
    out = ['package pouaccess;', 'final class I18nData {', '    private I18nData() {}', '    static String get(String lang) {', '        switch (lang) {']
    for i, lang in enumerate(langs):
        out.append('            case %s: return l%d();' % (json.dumps(lang), i))
    out += ['            default: return null;', '        }', '    }']
    for i, (lang, text) in enumerate(langs.items()):
        # string constants must stay under 64 KB each: join chunks at run time
        chunks = [text[j:j + 8000] for j in range(0, len(text), 8000)] or ['']
        out.append('    private static String l%d() {' % i)
        out.append('        return String.join("", new String[]{%s});' % ', '.join(json.dumps(c) for c in chunks))
        out.append('    }')
    out.append('}')
    with open(os.path.join(gen, 'pouaccess', 'I18nData.java'), 'w', encoding='utf-8') as f:
        f.write('\n'.join(out) + '\n')


def runtime():
    gen = gen_build_info()
    classes = fresh(os.path.join(B, 'runtime-classes'))
    srcs = java_files(os.path.join(HERE, 'runtime', 'src')) + [os.path.join(gen, 'pouaccess', f) for f in ('Version.java', 'I18nData.java')]
    print('runtime: javac', len(srcs), 'files')
    run(['javac', '-nowarn', '-encoding', 'UTF-8', '--release', '11', '-d', classes, '-cp', ANDROID_JAR] + srcs)
    out = fresh(os.path.join(B, 'runtime-dex'))
    print('runtime: d8')
    run([os.path.join(BT, 'd8' + BAT), '--release', '--min-api', '24', '--lib', ANDROID_JAR, '--output', out] + class_files(classes))
    shutil.copyfile(os.path.join(out, 'classes.dex'), DEX)
    print('runtime: built', DEX, '(%d KB)' % (os.path.getsize(DEX) // 1024))


def pc():
    gen = gen_build_info()
    classes = fresh(os.path.join(B, 'pc'))
    srcs = [os.path.join(HERE, 'patcher', 'src', 'live', 'posix', 'pouaccess', f) for f in ('Patcher.java', 'Keys.java')]
    srcs += java_files(os.path.join(HERE, 'patcher', 'pc')) + [os.path.join(gen, 'live', 'posix', 'pouaccess', 'BuildInfo.java')]
    print('pc: javac', len(srcs), 'files')
    run(['javac', '-nowarn', '--release', '11', '-d', classes, '-cp', os.pathsep.join([apksig_jar(), arsclib()])] + srcs)
    print('pc: built', classes)


def patch(game_apk):
    if not os.path.isfile(DEX):
        runtime()
    pc()
    cp = os.pathsep.join([os.path.join(B, 'pc'), apksig_jar(), arsclib()])
    out = os.path.join(B, 'patched')
    shutil.rmtree(out, ignore_errors=True)
    p = subprocess.run(['java', '-cp', cp, 'live.posix.pouaccess.PcPatch', game_apk, DEX, out, os.path.join(HERE, 'work', 'pc-key')])
    if p.returncode != 0:
        sys.exit('patch failed')


def app():
    if not os.path.isfile(DEX):
        runtime()
    gen = gen_build_info()
    classes = fresh(os.path.join(B, 'app-classes'))
    srcs = java_files(os.path.join(HERE, 'patcher', 'src')) + [os.path.join(gen, 'live', 'posix', 'pouaccess', 'BuildInfo.java')]
    print('app: javac', len(srcs), 'files')
    run(['javac', '-nowarn', '--release', '11', '-d', classes, '-cp', os.pathsep.join([ANDROID_JAR, apksig_jar(), arsclib()])] + srcs)
    dex = fresh(os.path.join(B, 'app-dex'))
    print('app: d8')
    run([os.path.join(BT, 'd8' + BAT), '--release', '--min-api', str(MIN_SDK), '--lib', ANDROID_JAR,
         '--output', dex] + class_files(classes) + [apksig_jar(), arsclib()])

    print('app: aapt2 link')
    unsigned = os.path.join(B, 'app-unsigned.apk')
    run([os.path.join(BT, 'aapt2' + EXE), 'link', '-I', ANDROID_JAR, '--manifest', os.path.join(HERE, 'patcher', 'AndroidManifest.xml'),
         '--min-sdk-version', str(MIN_SDK), '--target-sdk-version', str(TARGET_SDK),
         '--version-code', str(VERSION_CODE), '--version-name', APP_VERSION, '-o', unsigned])
    with zipfile.ZipFile(unsigned, 'a', zipfile.ZIP_DEFLATED) as z:
        for f in sorted(os.listdir(dex)):
            if f.endswith('.dex'):
                z.write(os.path.join(dex, f), f)
        z.write(DEX, 'assets/pou-access.dex')

    aligned = os.path.join(B, 'app-aligned.apk')
    run([os.path.join(BT, 'zipalign' + EXE), '-f', '-p', '4', unsigned, aligned])
    if not os.path.isfile(KEY):
        os.makedirs(os.path.dirname(KEY), exist_ok=True)
        pw = secrets.token_urlsafe(18)
        run(['keytool', '-genkeypair', '-keystore', KEY, '-alias', 'app', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '15000',
             '-storepass', pw, '-keypass', pw, '-dname', 'CN=Pou Access'])
        json.dump({'password': pw}, open(KEYCONF, 'w'))
        print('Created the app signing key', KEY, '- BACK IT UP.')
    pw = json.load(open(KEYCONF))['password']
    out = os.path.join(B, 'pou-access.apk')
    run(['java', '-jar', os.path.join(BT, 'lib', 'apksigner.jar'), 'sign', '--ks', KEY, '--ks-key-alias', 'app',
         '--ks-pass', 'pass:' + pw, '--key-pass', 'pass:' + pw, '--out', out, aligned])
    run(['java', '-jar', os.path.join(BT, 'lib', 'apksigner.jar'), 'verify', out])
    for f in [unsigned, aligned, out + '.idsig']:
        if os.path.exists(f):
            os.remove(f)
    print('app: built', out, '(%d KB), version %s' % (os.path.getsize(out) // 1024, APP_VERSION))


if __name__ == '__main__':
    what = sys.argv[1] if len(sys.argv) > 1 else 'all'
    if what == 'runtime':
        runtime()
    elif what == 'pc':
        pc()
    elif what == 'patch':
        patch(sys.argv[2])
    elif what == 'app':
        app()
    else:
        runtime()
        pc()
        app()
